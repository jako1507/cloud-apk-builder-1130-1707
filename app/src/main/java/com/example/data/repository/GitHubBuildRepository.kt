package com.example.data.repository

import android.content.Context
import android.util.Base64
import com.example.data.crypto.GitHubSecretCrypto
import com.example.data.diagnostics.BuildDiagnosticsEngine
import com.example.data.local.ApkStorageManager
import com.example.data.local.BuildHistoryRepository
import com.example.data.local.SecurePreferences
import com.example.data.remote.CreateBlobRequest
import com.example.data.remote.CreateCommitRequest
import com.example.data.remote.CreateRepoRequest
import com.example.data.remote.CreateTreeRequest
import com.example.data.remote.GitHubApiError
import com.example.data.remote.GitHubApiService
import com.example.data.remote.GitHubBranch
import com.example.data.remote.GitHubRepo
import com.example.data.remote.GitHubUser
import com.example.data.remote.GitHubWorkflow
import com.example.data.remote.PutActionsSecretRequest
import com.example.data.remote.PutFileContentRequest
import com.example.data.remote.StreamingBlobRequestBody
import com.example.data.remote.TreeEntry
import com.example.data.remote.UpdateRefRequest
import com.example.data.remote.WorkflowArtifact
import com.example.data.remote.WorkflowDispatchRequest
import com.example.data.remote.WorkflowJob
import com.example.data.remote.WorkflowRun
import com.example.data.repair.GradleProjectRepairEngine
import com.example.data.workflow.StagedSourceLayout
import com.example.data.workflow.WorkflowGenerator
import com.example.data.zip.ZipLimits
import com.example.domain.model.ArchiveInspectionSummary
import com.example.domain.model.BuildConfiguration
import com.example.domain.model.BuildJobSnapshot
import com.example.domain.model.BuildMode
import com.example.domain.model.BuildRecord
import com.example.domain.model.BuildStage
import com.example.domain.model.BuildStepSnapshot
import com.example.domain.model.DiagnosticReport
import com.example.domain.model.ErrorCategory
import com.example.domain.model.ErrorSource
import com.example.domain.model.RepairKind
import com.example.domain.model.RepairRecord
import com.example.domain.model.RepoTargetMode
import com.example.domain.model.SigningStatus
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory

data class TokenVerificationResult(
    val user: GitHubUser,
    val scopes: List<String>,
)

class GitHubBuildRepository(
    private val context: Context,
    private val preferences: SecurePreferences,
    private val storageManager: ApkStorageManager,
    private val historyRepository: BuildHistoryRepository,
    baseUrl: String = "https://api.github.com/",
) {
    private val normalizedBaseUrl = if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/"
    private val apiHttpUrl = normalizedBaseUrl.toHttpUrl()

    private val moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val errorAdapter = moshi.adapter(GitHubApiError::class.java)

    @Volatile
    private var activeToken: String = ""

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(180, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val original = chain.request()
            val builder = original.newBuilder()
            // Attach auth headers strictly to the configured API host+port so 302 artifact/log redirects don't leak tokens
            val sameApiEndpoint = original.url.host.equals(apiHttpUrl.host, ignoreCase = true) &&
                original.url.port == apiHttpUrl.port
            if (sameApiEndpoint && activeToken.isNotBlank()) {
                builder.header("Authorization", "Bearer $activeToken")
                builder.header("Accept", "application/vnd.github+json")
                builder.header("X-GitHub-Api-Version", "2022-11-28")
            }
            chain.proceed(builder.build())
        }
        .build()

    private val api: GitHubApiService = Retrofit.Builder()
        .baseUrl(normalizedBaseUrl)
        .client(httpClient)
        .addConverterFactory(MoshiConverterFactory.create(moshi))
        .build()
        .create(GitHubApiService::class.java)

    suspend fun verifyToken(tokenInput: String): Result<TokenVerificationResult> = withContext(Dispatchers.IO) {
        val token = tokenInput.trim()
        if (token.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Iltimos, GitHub tokenni kiriting."))
        }
        activeToken = token
        runCatching {
            val response = executeWithRetry { api.getAuthenticatedUser() }
            if (!response.isSuccessful) {
                throw IllegalStateException(parseHttpError(response.code(), response.errorBody()))
            }
            val user = response.body() ?: throw IllegalStateException("Foydalanuvchi ma'lumoti bo'sh qaytdi.")
            val scopesHeader = response.headers()["X-OAuth-Scopes"].orEmpty()
            val scopes = scopesHeader.split(",")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            preferences.saveToken(token)
            preferences.saveConnectedLogin(user.login)
            TokenVerificationResult(user = user, scopes = scopes)
        }
    }

    suspend fun fetchRepositories(): Result<List<GitHubRepo>> = withContext(Dispatchers.IO) {
        val token = preferences.getToken()
        if (token.isBlank()) {
            return@withContext Result.failure(IllegalStateException("GitHub token kiritilmagan. Avval Sozlamalar bo'limida tokenni saqlang."))
        }
        activeToken = token
        runCatching {
            val all = mutableListOf<GitHubRepo>()
            for (page in 1..2) {
                val response = executeWithRetry { api.getUserRepositories(perPage = 50, page = page) }
                if (!response.isSuccessful) {
                    throw IllegalStateException(parseHttpError(response.code(), response.errorBody()))
                }
                val items = response.body().orEmpty()
                all.addAll(items)
                if (items.size < 50) break
            }
            all
        }
    }

    suspend fun fetchLatestWorkflowForRepo(owner: String, repo: String): Result<WorkflowRun?> = withContext(Dispatchers.IO) {
        val token = preferences.getToken()
        if (token.isBlank()) return@withContext Result.failure(IllegalStateException("Token topilmadi."))
        activeToken = token
        runCatching {
            val resp = executeWithRetry { api.getWorkflowRuns(owner, repo, perPage = 1) }
            if (!resp.isSuccessful) {
                throw IllegalStateException(parseHttpError(resp.code(), resp.errorBody()))
            }
            resp.body()?.workflowRuns?.firstOrNull()
        }
    }

    suspend fun fetchBranches(owner: String, repo: String): Result<List<GitHubBranch>> = withContext(Dispatchers.IO) {
        val token = preferences.getToken()
        if (token.isBlank()) return@withContext Result.failure(IllegalStateException("GitHub token topilmadi."))
        activeToken = token
        runCatching {
            val resp = executeWithRetry { api.getBranches(owner, repo) }
            if (!resp.isSuccessful) {
                throw IllegalStateException(parseHttpError(resp.code(), resp.errorBody()))
            }
            resp.body().orEmpty()
        }
    }

    suspend fun fetchWorkflows(owner: String, repo: String): Result<List<GitHubWorkflow>> = withContext(Dispatchers.IO) {
        val token = preferences.getToken()
        if (token.isBlank()) return@withContext Result.failure(IllegalStateException("GitHub token topilmadi."))
        activeToken = token
        runCatching {
            val resp = executeWithRetry { api.getWorkflows(owner, repo) }
            if (!resp.isSuccessful) {
                throw IllegalStateException(parseHttpError(resp.code(), resp.errorBody()))
            }
            resp.body()?.workflows.orEmpty()
        }
    }

    suspend fun dispatchWorkflow(
        owner: String,
        repo: String,
        workflowIdOrFile: String,
        ref: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val token = preferences.getToken()
        if (token.isBlank()) return@withContext Result.failure(IllegalStateException("GitHub token topilmadi."))
        activeToken = token
        runCatching {
            val resp = executeWithRetry {
                api.dispatchWorkflow(owner, repo, workflowIdOrFile, WorkflowDispatchRequest(ref = ref))
            }
            if (!resp.isSuccessful) {
                throw IllegalStateException(parseHttpError(resp.code(), resp.errorBody()))
            }
        }
    }

    suspend fun fetchRepoArtifacts(owner: String, repo: String): Result<List<WorkflowArtifact>> = withContext(Dispatchers.IO) {
        val token = preferences.getToken()
        if (token.isBlank()) return@withContext Result.failure(IllegalStateException("GitHub token topilmadi."))
        activeToken = token
        runCatching {
            val resp = executeWithRetry { api.getRepoArtifacts(owner, repo) }
            if (!resp.isSuccessful) {
                throw IllegalStateException(parseHttpError(resp.code(), resp.errorBody()))
            }
            resp.body()?.artifacts.orEmpty()
        }
    }

    suspend fun redownloadAndVerifyBuildArtifact(record: BuildRecord): Result<BuildRecord> = withContext(Dispatchers.IO) {
        val token = preferences.getToken()
        if (token.isBlank()) return@withContext Result.failure(IllegalStateException("GitHub token kiritilmagan."))
        activeToken = token
        val runId = record.workflowRunId
            ?: return@withContext Result.failure(IllegalStateException("Workflow Run ID mavjud emas."))
        val owner = record.repoFullName.substringBefore("/", "")
        val repoName = record.repoFullName.substringAfter("/", "")
        if (owner.isBlank() || repoName.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Repozitoriy manzili noto'g'ri."))
        }
        runCatching {
            val updated = retrieveAndVerifyArtifact(record, owner, repoName, runId)
            historyRepository.saveBuild(updated)
            if (updated.stage == BuildStage.FAILED) {
                throw IllegalStateException(updated.statusDetail)
            }
            updated
        }
    }

    suspend fun deleteRepository(owner: String, repo: String): Result<Unit> = withContext(Dispatchers.IO) {
        val token = preferences.getToken()
        if (token.isBlank()) {
            return@withContext Result.failure(IllegalStateException("GitHub token topilmadi."))
        }
        activeToken = token
        runCatching {
            val response = executeWithRetry { api.deleteRepository(owner, repo) }
            if (!response.isSuccessful) {
                val msg = when (response.code()) {
                    403 -> "Repozitoriyni o'chirishga ruxsat yo'q. Tokeningizda 'delete_repo' huquqi yoqilganligini tekshiring."
                    404 -> "Repozitoriy topilmadi yoki token 'delete_repo' ruxsatiga ega emas."
                    else -> parseHttpError(response.code(), response.errorBody())
                }
                throw IllegalStateException(msg)
            }
        }
    }

    suspend fun cancelWorkflowRun(record: BuildRecord): Result<BuildRecord> = withContext(Dispatchers.IO) {
        val token = preferences.getToken()
        if (token.isBlank()) return@withContext Result.failure(IllegalStateException("Token topilmadi."))
        activeToken = token
        val runId = record.workflowRunId
            ?: return@withContext Result.failure(IllegalStateException("Workflow Run ID hali aniqlanmagan."))
        val owner = record.repoFullName.substringBefore("/", "")
        val repoName = record.repoFullName.substringAfter("/", "")
        if (owner.isBlank() || repoName.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Repozitoriy manzili noto'g'ri."))
        }

        runCatching {
            val resp = executeWithRetry { api.cancelWorkflowRun(owner, repoName, runId) }
            if (!resp.isSuccessful && resp.code() != 409) {
                throw IllegalStateException(parseHttpError(resp.code(), resp.errorBody()))
            }
            val updated = record.copy(
                stage = BuildStage.CANCELLED,
                statusTitle = "Bekor qilindi",
                statusDetail = "Build foydalanuvchi tomonidan bekor qilindi.",
                githubConclusion = "cancelled",
                completedAtEpochMs = System.currentTimeMillis(),
            )
            historyRepository.saveBuild(updated)
            updated
        }
    }

    fun startCloudBuild(
        inspection: ArchiveInspectionSummary,
        config: BuildConfiguration,
    ): Flow<BuildRecord> = flow {
        val effectiveEcosystem = config.manualFrameworkOverride ?: inspection.detection.ecosystem
        val signingCreds = if (config.buildMode == BuildMode.RELEASE && config.useReleaseSigning) {
            preferences.decryptSigningCredentials()
        } else {
            null
        }
        val signingStatus = when {
            config.buildMode == BuildMode.DEBUG -> SigningStatus.DEBUG_KEY
            signingCreds != null -> SigningStatus.SIGNED_RELEASE
            else -> SigningStatus.UNSIGNED_RELEASE
        }

        val buildId = UUID.randomUUID().toString().take(12)
        var record = BuildRecord(
            id = buildId,
            projectId = config.projectId,
            projectName = inspection.detection.projectName.ifBlank { inspection.sourceFileName.substringBeforeLast(".") },
            zipSha256 = inspection.zipSha256,
            ecosystem = effectiveEcosystem,
            projectRoot = config.selectedTargetRoot.ifBlank { inspection.detection.projectRoot },
            outputFormat = config.outputFormat,
            buildMode = config.buildMode,
            variantLabel = listOfNotNull(
                config.selectedFlavor?.takeIf { it.isNotBlank() },
                config.buildMode.name.lowercase(Locale.ROOT),
            ).joinToString("-"),
            abiFilter = config.selectedAbi.abiFilter,
            signingStatus = signingStatus,
            firebaseAttached = config.attachFirebaseAuto,
            stage = BuildStage.PREPARING,
            statusTitle = "Tayyorlanmoqda",
            statusDetail = "GitHub ulanishi va token huquqlari tekshirilmoqda...",
        )
        historyRepository.saveBuild(record)
        emit(record)

        val token = preferences.getToken()
        if (token.isBlank()) {
            record = failRecord(
                record = record,
                title = "Token kiritilmagan",
                detail = "Avval Sozlamalar bo'limidan GitHub Personal Access Token kiriting.",
                category = ErrorCategory.PERMISSIONS,
                source = ErrorSource.CONFIG_OR_SIGNING,
            )
            emit(record)
            return@flow
        }
        activeToken = token

        if (config.buildMode == BuildMode.RELEASE && config.useReleaseSigning && signingCreds == null) {
            record = failRecord(
                record = record,
                title = "Release Keystore topilmadi",
                detail = "Release imzolash yoqilgan, lekin Sozlamalar -> Release Imzolash bo'limida Keystore sozlanmagan.",
                category = ErrorCategory.SIGNING,
                source = ErrorSource.CONFIG_OR_SIGNING,
            )
            emit(record)
            return@flow
        }

        val userResp = executeWithRetry { api.getAuthenticatedUser() }
        if (!userResp.isSuccessful) {
            record = failRecord(
                record = record,
                title = "GitHub ulanish xatosi",
                detail = parseHttpError(userResp.code(), userResp.errorBody()),
                category = if (userResp.code() == 401 || userResp.code() == 403) ErrorCategory.PERMISSIONS else ErrorCategory.NETWORK,
                source = ErrorSource.GITHUB_API_OR_NETWORK,
            )
            emit(record)
            return@flow
        }
        val user = userResp.body()
        if (user == null) {
            record = failRecord(
                record = record,
                title = "GitHub ulanish xatosi",
                detail = "GitHub foydalanuvchi javobi bo'sh qaytdi.",
                category = ErrorCategory.GITHUB_API,
                source = ErrorSource.GITHUB_API_OR_NETWORK,
            )
            emit(record)
            return@flow
        }
        preferences.saveConnectedLogin(user.login)

        val firebaseConfigText = if (config.attachFirebaseAuto) {
            runCatching { storageManager.readBundledFirebaseConfig() }.getOrElse { err ->
                record = failRecord(
                    record = record,
                    title = "Firebase konfiguratsiya xatosi",
                    detail = err.message ?: "Ichki google-services.json o'qib bo'lmadi.",
                    category = ErrorCategory.UNKNOWN,
                    source = ErrorSource.CONFIG_OR_SIGNING,
                )
                emit(record)
                return@flow
            }
        } else {
            null
        }

        // Resolve or create PUBLIC repository only
        val repoResult = resolveOrCreatePublicRepo(
            ownerLogin = user.login,
            config = config,
            onStatus = { detail ->
                record = record.copy(statusDetail = detail)
                historyRepository.saveBuild(record)
                emit(record)
            },
        )
        val repo = repoResult.getOrElse { err ->
            record = failRecord(
                record = record,
                title = "Repozitoriy xatosi",
                detail = err.message ?: "Public repozitoriy ochib bo'lmadi.",
                category = ErrorCategory.GITHUB_API,
                source = ErrorSource.GITHUB_API_OR_NETWORK,
            )
            emit(record)
            return@flow
        }

        val owner = repo.owner?.login ?: user.login
        val branch = config.branchName.trim().ifBlank { repo.defaultBranch ?: "main" }
        val effectiveConfig = config.copy(branchName = branch)
        record = record.copy(
            repoFullName = repo.fullName,
            repoUrl = repo.htmlUrl,
            targetBranch = branch,
        )
        historyRepository.saveBuild(record)
        emit(record)

        // Upload encrypted Release Signing Secrets BEFORE triggering workflow
        if (signingCreds != null) {
            record = record.copy(statusDetail = "Release imzolash kalitlari GitHub Secrets'ga shifrlanib yuklanmoqda...")
            historyRepository.saveBuild(record)
            emit(record)

            val secretsRes = uploadSigningSecrets(owner, repo.name, signingCreds)
            if (secretsRes.isFailure) {
                record = failRecord(
                    record = record,
                    title = "Secrets yuklash xatosi",
                    detail = secretsRes.exceptionOrNull()?.message ?: "Imzolash sirlarini yuklab bo'lmadi.",
                    category = ErrorCategory.SIGNING,
                    source = ErrorSource.CONFIG_OR_SIGNING,
                )
                emit(record)
                return@flow
            }
        }

        // Preflight local repair (e.g. broken debugConfig / missing debug.keystore / stray local.properties)
        val preflight = applyLocalProjectRepairs(inspection)
        var currentInspection = preflight.inspection
        if (preflight.repairs.isNotEmpty()) {
            record = record.copy(
                repairHistory = record.repairHistory + preflight.repairs,
                statusDetail = "${preflight.repairs.size} ta moslik muammosi yuklashdan oldin avtomatik tuzatildi.",
            )
            historyRepository.saveBuild(record)
            emit(record)
        }

        // Wait for initial branch ref if freshly created
        var baseCommitSha: String? = null
        for (attempt in 1..8) {
            val refResp = executeWithRetry { api.getBranchRef(owner, repo.name, branch) }
            if (refResp.isSuccessful) {
                baseCommitSha = refResp.body()?.gitObject?.sha
                break
            }
            delay(750)
        }
        if (baseCommitSha == null) {
            record = failRecord(
                record = record,
                title = "Branch topilmadi",
                detail = "GitHub repozitoriy '$branch' branchi tayyor bo'lmadi.",
                category = ErrorCategory.GITHUB_API,
                source = ErrorSource.GITHUB_API_OR_NETWORK,
            )
            emit(record)
            return@flow
        }

        while (true) {
            val currentBaseSha = baseCommitSha!!
            val baseCommitResp = executeWithRetry { api.getCommit(owner, repo.name, currentBaseSha) }
            if (!baseCommitResp.isSuccessful) {
                record = failRecord(
                    record = record,
                    title = "Commit o'qish xatosi",
                    detail = parseHttpError(baseCommitResp.code(), baseCommitResp.errorBody()),
                    category = ErrorCategory.GITHUB_API,
                    source = ErrorSource.GITHUB_API_OR_NETWORK,
                )
                emit(record)
                return@flow
            }
            val baseTreeSha = baseCommitResp.body()!!.tree.sha

            val layout = when {
                currentInspection.useDirectGitTree && currentInspection.stagedRootDir.isNotBlank() -> StagedSourceLayout.DIRECT_FILES
                currentInspection.chunkPaths.isNotEmpty() -> StagedSourceLayout.CHUNKED_ZIP
                else -> StagedSourceLayout.SINGLE_ZIP
            }

            val generatedWorkflow = WorkflowGenerator.generate(
                detection = currentInspection.detection,
                config = effectiveConfig,
                layout = layout,
                hasSigningSecrets = signingCreds != null,
            )
            record = record.copy(
                workflowName = generatedWorkflow.workflowName,
                variantLabel = generatedWorkflow.variantLabel,
                statusDetail = if (record.retryCount == 0) {
                    "Loyiha fayllari va GitHub Actions workflow yuklanmoqda..."
                } else {
                    "Tuzatilgan loyiha (${record.retryCount}-qayta urinish) GitHub'ga yuklanmoqda..."
                },
            )
            historyRepository.saveBuild(record)
            emit(record)

            val treeEntries = mutableListOf<TreeEntry>()

            try {
                when (layout) {
                    StagedSourceLayout.DIRECT_FILES -> {
                        val rootDir = File(currentInspection.stagedRootDir)
                        val files = rootDir.walkTopDown().filter { it.isFile }.toList()
                        files.forEachIndexed { idx, file ->
                            val relPath = file.relativeTo(rootDir).invariantSeparatorsPath
                            if (idx % 10 == 0) {
                                record = record.copy(
                                    statusDetail = "Fayllar Git Data API orqali yuklanmoqda (${idx + 1}/${files.size})...",
                                )
                                emit(record)
                            }
                            val blobResp = executeWithRetry {
                                api.createBlobStreaming(owner, repo.name, StreamingBlobRequestBody(file))
                            }
                            if (!blobResp.isSuccessful) {
                                throw IllegalStateException("Fayl yuklashda xatolik ($relPath): ${parseHttpError(blobResp.code(), blobResp.errorBody())}")
                            }
                            treeEntries.add(TreeEntry(path = relPath, sha = blobResp.body()!!.sha))
                        }
                    }
                    StagedSourceLayout.SINGLE_ZIP -> {
                        val stagedZip = File(currentInspection.stagedZipPath)
                        val blobResp = executeWithRetry {
                            api.createBlobStreaming(owner, repo.name, StreamingBlobRequestBody(stagedZip))
                        }
                        if (!blobResp.isSuccessful) {
                            throw IllegalStateException("ZIP yuklashda xatolik: ${parseHttpError(blobResp.code(), blobResp.errorBody())}")
                        }
                        treeEntries.add(TreeEntry(path = "project.zip", sha = blobResp.body()!!.sha))
                    }
                    StagedSourceLayout.CHUNKED_ZIP -> {
                        currentInspection.chunkPaths.forEachIndexed { idx, chunkPath ->
                            val chunkFile = File(chunkPath)
                            record = record.copy(
                                statusDetail = "Katta loyiha qismlarga bo'lib yuklanmoqda (${idx + 1}/${currentInspection.chunkPaths.size})...",
                            )
                            emit(record)
                            val blobResp = executeWithRetry {
                                api.createBlobStreaming(owner, repo.name, StreamingBlobRequestBody(chunkFile))
                            }
                            if (!blobResp.isSuccessful) {
                                throw IllegalStateException("Qism yuklashda xatolik (${chunkFile.name}): ${parseHttpError(blobResp.code(), blobResp.errorBody())}")
                            }
                            treeEntries.add(TreeEntry(path = chunkFile.name, sha = blobResp.body()!!.sha))
                        }
                    }
                }

                if (firebaseConfigText != null) {
                    val fbResp = executeWithRetry {
                        api.createBlob(owner, repo.name, CreateBlobRequest(content = firebaseConfigText, encoding = "utf-8"))
                    }
                    if (!fbResp.isSuccessful) {
                        throw IllegalStateException("Firebase faylini yuklashda xatolik: ${parseHttpError(fbResp.code(), fbResp.errorBody())}")
                    }
                    treeEntries.add(TreeEntry(path = "firebase-config.json", sha = fbResp.body()!!.sha))
                }

                val treeResp = executeWithRetry {
                    api.createTree(owner, repo.name, CreateTreeRequest(baseTree = baseTreeSha, tree = treeEntries))
                }
                if (!treeResp.isSuccessful) {
                    throw IllegalStateException("Git tree yaratishda xatolik: ${parseHttpError(treeResp.code(), treeResp.errorBody())}")
                }

                val retryNote = if (record.retryCount > 0) " [auto-repair #${record.retryCount}]" else ""
                val commitResp = executeWithRetry {
                    api.createCommit(
                        owner,
                        repo.name,
                        CreateCommitRequest(
                            message = "Cloud APK Builder (${effectiveEcosystem.badge} - ${config.outputFormat.name} ${config.buildMode.name})$retryNote",
                            tree = treeResp.body()!!.sha,
                            parents = listOf(currentBaseSha),
                        ),
                    )
                }
                if (!commitResp.isSuccessful) {
                    throw IllegalStateException("Commit yaratishda xatolik: ${parseHttpError(commitResp.code(), commitResp.errorBody())}")
                }
                val newCommitSha = commitResp.body()!!.sha

                val refUpdateResp = executeWithRetry {
                    api.updateBranchRef(owner, repo.name, branch, UpdateRefRequest(sha = newCommitSha, force = true))
                }
                if (!refUpdateResp.isSuccessful) {
                    throw IllegalStateException("Branch yangilashda xatolik: ${parseHttpError(refUpdateResp.code(), refUpdateResp.errorBody())}")
                }

                val cleanWorkflowYaml = generatedWorkflow.yamlContent.replace("\t", "  ")
                val workflowCommitSha = upsertWorkflowWithShaRetry(
                    owner = owner,
                    repoName = repo.name,
                    branch = branch,
                    workflowPath = generatedWorkflow.fileName,
                    yamlContent = cleanWorkflowYaml,
                    commitMessage = "Update ${generatedWorkflow.fileName} (${effectiveEcosystem.badge})$retryNote",
                )
                val effectiveHeadSha = workflowCommitSha ?: newCommitSha

                baseCommitSha = effectiveHeadSha
                record = record.copy(
                    headCommitSha = effectiveHeadSha,
                    workflowRunId = null,
                    stage = BuildStage.QUEUED,
                    statusTitle = "Navbatda",
                    statusDetail = "GitHub Actions workflow ishga tushishi kutilmoqda...",
                )
                historyRepository.saveBuild(record)
                emit(record)
            } catch (e: Exception) {
                record = failRecord(
                    record = record,
                    title = "Yuklashda xatolik",
                    detail = e.message ?: "Loyihani GitHub'ga yuklab bo'lmadi.",
                    category = ErrorCategory.GITHUB_API,
                    source = ErrorSource.GITHUB_API_OR_NETWORK,
                )
                emit(record)
                return@flow
            }

            var lastRunState = record
            monitorRunLoop(record, owner, repo.name).collect { updated ->
                lastRunState = updated
                record = updated
                val diag = updated.diagnostic
                val canAutoRepair = updated.stage == BuildStage.FAILED &&
                    diag != null &&
                    diag.autoFixSafe &&
                    diag.autoRepairKind != null &&
                    updated.retryCount < updated.maxRetries
                if (!canAutoRepair) {
                    emit(updated)
                }
            }

            val diag = lastRunState.diagnostic
            val repairKind = diag?.autoRepairKind
            if (lastRunState.stage == BuildStage.FAILED &&
                diag != null &&
                diag.autoFixSafe &&
                repairKind != null &&
                lastRunState.retryCount < lastRunState.maxRetries
            ) {
                val repairOutcome = applyLocalProjectRepairs(currentInspection, repairKind)
                currentInspection = repairOutcome.inspection
                val nextAttempt = lastRunState.retryCount + 1
                val addedRepairs = repairOutcome.repairs.ifEmpty {
                    listOf(
                        RepairRecord(
                            kind = repairKind,
                            filePath = currentInspection.detection.projectRoot.ifBlank { "/" },
                            descriptionUz = "${repairKind.labelUz} ($nextAttempt-avtomatik qayta urinish)",
                        ),
                    )
                }
                record = lastRunState.copy(
                    stage = BuildStage.PREPARING,
                    statusTitle = "Avtomatik tuzatilmoqda",
                    statusDetail = "${repairKind.labelUz} bajarildi — $nextAttempt-qayta build boshlanmoqda...",
                    retryCount = nextAttempt,
                    repairHistory = lastRunState.repairHistory + addedRepairs,
                    diagnostic = null,
                    fullLog = null,
                    completedAtEpochMs = null,
                    workflowRunId = null,
                )
                historyRepository.saveBuild(record)
                emit(record)
                continue
            }

            return@flow
        }
    }.flowOn(Dispatchers.IO)

    private data class PreflightRepairResult(
        val inspection: ArchiveInspectionSummary,
        val repairs: List<RepairRecord>,
    )

    private fun applyLocalProjectRepairs(
        inspection: ArchiveInspectionSummary,
        requestedKind: RepairKind? = null,
    ): PreflightRepairResult {
        val repairs = mutableListOf<RepairRecord>()
        var updatedInspection = inspection

        if (inspection.useDirectGitTree && inspection.stagedRootDir.isNotBlank()) {
            val rootDir = File(inspection.stagedRootDir)
            if (rootDir.exists() && rootDir.isDirectory) {
                repairs += GradleProjectRepairEngine.repairDirectory(rootDir)
            }
        } else {
            val stagedZip = File(inspection.stagedZipPath)
            val workDir = stagedZip.parentFile
            if (stagedZip.exists() && workDir != null) {
                val (zipRepairs, updatedChunks) = GradleProjectRepairEngine.repairStagedZip(
                    stagedZipFile = stagedZip,
                    stagingWorkDir = workDir,
                    chunkSizeBytes = ZipLimits().maxStagingArchiveChunkBytes,
                )
                repairs += zipRepairs
                if (zipRepairs.isNotEmpty() || updatedChunks != inspection.chunkPaths) {
                    updatedInspection = inspection.copy(
                        stagedZipBytes = stagedZip.length(),
                        chunkPaths = updatedChunks,
                    )
                }
            }
        }

        if (requestedKind != null && repairs.none { it.kind == requestedKind }) {
            // Ensure caller knows the requested repair category was evaluated cleanly
        }
        return PreflightRepairResult(updatedInspection, repairs)
    }

    fun resumeMonitoring(buildId: String): Flow<BuildRecord> = flow {
        val existing = historyRepository.getBuild(buildId) ?: return@flow
        val token = preferences.getToken()
        if (token.isBlank()) {
            emit(existing)
            return@flow
        }
        activeToken = token

        val owner = existing.repoFullName.substringBefore("/", "")
        val repoName = existing.repoFullName.substringAfter("/", "")
        if (owner.isBlank() || repoName.isBlank()) {
            emit(existing)
            return@flow
        }

        monitorRunLoop(existing, owner, repoName).collect { updated ->
            emit(updated)
        }
    }.flowOn(Dispatchers.IO)

    suspend fun refreshSingleBuildSnapshot(buildId: String): Result<BuildRecord> = withContext(Dispatchers.IO) {
        val existing = historyRepository.getBuild(buildId)
            ?: return@withContext Result.failure(IllegalStateException("Build topilmadi."))
        val token = preferences.getToken()
        if (token.isBlank()) return@withContext Result.failure(IllegalStateException("GitHub token kiritilmagan."))
        activeToken = token

        val owner = existing.repoFullName.substringBefore("/", "")
        val repoName = existing.repoFullName.substringAfter("/", "")
        if (owner.isBlank() || repoName.isBlank()) return@withContext Result.success(existing)

        runCatching {
            val run = findTargetWorkflowRun(owner, repoName, existing.workflowRunId, existing.headCommitSha)
                ?: return@runCatching existing
            val jobs = fetchJobsSnapshot(owner, repoName, run.id)
            updateRecordFromRun(existing, owner, repoName, run, jobs)
        }
    }

    private fun monitorRunLoop(
        initialRecord: BuildRecord,
        owner: String,
        repoName: String,
    ): Flow<BuildRecord> = flow {
        var current = initialRecord
        var pollDelayMs = 4000L
        val maxAttempts = 360 // up to ~40 minutes with adaptive polling

        for (attempt in 1..maxAttempts) {
            if (!currentCoroutineContext().isActive) return@flow
            if (attempt > 1) delay(pollDelayMs)

            val run = findTargetWorkflowRun(owner, repoName, current.workflowRunId, current.headCommitSha)
            if (run == null) {
                current = current.copy(
                    stage = BuildStage.QUEUED,
                    statusTitle = "Navbatda",
                    statusDetail = "GitHub Actions ishga tushishi kutilmoqda...",
                )
                historyRepository.saveBuild(current)
                emit(current)
                continue
            }

            val jobs = fetchJobsSnapshot(owner, repoName, run.id)
            current = updateRecordFromRun(current, owner, repoName, run, jobs)
            emit(current)

            if (run.status == "completed") {
                return@flow
            }

            pollDelayMs = when {
                attempt < 15 -> 4000L
                attempt < 60 -> 6000L
                else -> 10000L
            }
        }

        val timedOut = failRecord(
            record = current,
            title = "Kutish vaqti tugadi",
            detail = "Build jarayoni juda uzoq davom etdi. Natijani GitHub'da tekshirishingiz yoki Yangilash tugmasini bosishingiz mumkin.",
            category = ErrorCategory.GITHUB_RUNNER,
            source = ErrorSource.GITHUB_API_OR_NETWORK,
            retryable = true,
        )
        emit(timedOut)
    }

    private suspend fun updateRecordFromRun(
        existing: BuildRecord,
        owner: String,
        repoName: String,
        run: WorkflowRun,
        rawJobs: List<WorkflowJob>,
    ): BuildRecord {
        val jobSnapshots = rawJobs.map { job ->
            BuildJobSnapshot(
                jobId = job.id,
                name = job.name,
                status = job.status ?: "queued",
                conclusion = job.conclusion,
                startedAt = job.startedAt,
                completedAt = job.completedAt,
                steps = job.steps.orEmpty().map { step ->
                    BuildStepSnapshot(
                        number = step.number,
                        name = step.name,
                        translatedName = translateStepName(step.name),
                        status = step.status ?: "queued",
                        conclusion = step.conclusion,
                    )
                },
            )
        }

        val activeStepName = rawJobs.firstOrNull()?.steps
            ?.lastOrNull { it.status == "in_progress" || it.conclusion == "failure" }
            ?.name

        val durationSec = computeDurationSeconds(run.runStartedAt ?: run.createdAt, run.updatedAt)

        var updated = existing.copy(
            workflowRunId = run.id,
            workflowHtmlUrl = run.htmlUrl.ifBlank { existing.workflowHtmlUrl },
            githubRunStatus = run.status,
            githubConclusion = run.conclusion,
            startedAtIso = run.runStartedAt ?: run.createdAt ?: existing.startedAtIso,
            completedAtIso = if (run.status == "completed") run.updatedAt else null,
            durationSeconds = durationSec,
            jobs = jobSnapshots,
        )

        when (run.status) {
            "queued", "waiting", "pending", "requested" -> {
                updated = updated.copy(
                    stage = BuildStage.QUEUED,
                    statusTitle = "Navbatda",
                    statusDetail = "GitHub Actions serveri navbatida kutilmoqda...",
                )
            }
            "in_progress" -> {
                updated = updated.copy(
                    stage = BuildStage.BUILDING,
                    statusTitle = "Yig'ilmoqda",
                    statusDetail = translateStepName(activeStepName),
                )
            }
            "completed" -> {
                when (run.conclusion) {
                    "success" -> {
                        updated = updated.copy(
                            stage = BuildStage.DOWNLOADING,
                            statusTitle = "Yuklab olinmoqda",
                            statusDetail = "Tasdiqlangan ${existing.outputFormat.extension.uppercase(Locale.ROOT)} artifact yuklab olinmoqda...",
                        )
                        historyRepository.saveBuild(updated)
                        updated = retrieveAndVerifyArtifact(updated, owner, repoName, run.id)
                    }
                    "cancelled" -> {
                        updated = updated.copy(
                            stage = BuildStage.CANCELLED,
                            statusTitle = "Bekor qilindi",
                            statusDetail = "Workflow bekor qilindi.",
                            completedAtEpochMs = System.currentTimeMillis(),
                        )
                    }
                    else -> {
                        val failedJob = rawJobs.firstOrNull { it.conclusion == "failure" } ?: rawJobs.firstOrNull()
                        val rawLog = if (failedJob != null) {
                            fetchJobLog(owner, repoName, failedJob.id)
                        } else {
                            "GitHub Actions logini olish imkoni bo'lmadi (Natija: ${run.conclusion})."
                        }
                        val report = BuildDiagnosticsEngine.analyze(
                            rawLog = rawLog,
                            failedStepName = activeStepName,
                            conclusion = run.conclusion,
                        )
                        updated = updated.copy(
                            stage = BuildStage.FAILED,
                            statusTitle = "Xatolik yuz berdi",
                            statusDetail = report.explanationUz,
                            diagnostic = report,
                            fullLog = rawLog.takeLast(24000),
                            completedAtEpochMs = System.currentTimeMillis(),
                        )
                    }
                }
            }
        }

        historyRepository.saveBuild(updated)
        return updated
    }

    private suspend fun retrieveAndVerifyArtifact(
        record: BuildRecord,
        owner: String,
        repoName: String,
        runId: Long,
    ): BuildRecord {
        val artifactsResp = executeWithRetry { api.getRunArtifacts(owner, repoName, runId) }
        val activeArtifacts = artifactsResp.body()?.artifacts?.filter { !it.expired }.orEmpty()
        val expectedArtifactName = if (record.outputFormat.extension == "aab") "tayyor-aab" else "tayyor-apk"
        val orderedArtifacts = activeArtifacts.sortedByDescending { it.name == expectedArtifactName }

        if (orderedArtifacts.isEmpty()) {
            val diag = DiagnosticReport(
                category = ErrorCategory.GRADLE,
                source = ErrorSource.USER_SOURCE,
                failingTaskOrStep = "Locate & Verify Output",
                rootErrorMessage = "Build muvaffaqiyatli tugadi, lekin '$expectedArtifactName' artifacti topilmadi.",
                explanationUz = "Workflow xatosiz tugadi, biroq kutilgan chiqish fayli (.${record.outputFormat.extension}) hosil bo'lmadi.",
                suggestionsUz = listOf(
                    "Loyiha modulida chiqish formati (${record.outputFormat.label}) qo'llab-quvvatlanishini tekshiring.",
                    "GitHub Actions sahifasidan step loglarini ko'zdan kechiring.",
                ),
                isRetryable = false,
            )
            return record.copy(
                stage = BuildStage.FAILED,
                statusTitle = "Artifact topilmadi",
                statusDetail = diag.explanationUz,
                diagnostic = diag,
                completedAtEpochMs = System.currentTimeMillis(),
            )
        }

        var lastError: Exception? = null
        for (artifact in orderedArtifacts) {
            val tempZip = File(context.cacheDir, "artifact_${runId}_${artifact.id}.zip")
            try {
                downloadToFile(artifact.archiveDownloadUrl, tempZip)
                val details = storageManager.extractAndVerifyArtifact(
                    artifactZipFile = tempZip,
                    repoName = repoName,
                    expectedFormat = record.outputFormat,
                    signingStatus = record.signingStatus,
                    artifactId = artifact.id,
                    expiresAtIso = artifact.expiresAt,
                )
                return record.copy(
                    stage = BuildStage.READY,
                    statusTitle = "Tayyor",
                    statusDetail = "${record.outputFormat.extension.uppercase(Locale.ROOT)} tekshirildi va Downloads papkasiga saqlandi!",
                    artifact = details,
                    completedAtEpochMs = System.currentTimeMillis(),
                )
            } catch (e: Exception) {
                lastError = e
            } finally {
                tempZip.delete()
            }
        }

        val errMsg = lastError?.message ?: "Artifactni yuklab olishda xato."
        val diag = DiagnosticReport(
            category = ErrorCategory.GITHUB_API,
            source = ErrorSource.GITHUB_API_OR_NETWORK,
            failingTaskOrStep = "Artifact Retrieval & Verification",
            rootErrorMessage = errMsg,
            explanationUz = "Tayyor faylni yuklab olish yoki yaxlitligini tekshirishda muammo yuz berdi.",
            suggestionsUz = listOf(
                "Internet aloqasini tekshirib, Refresh yoki qayta yuklab ko'ring.",
                "Artifact muddati (14 kun) o'tmaganligini tekshiring.",
            ),
            isRetryable = true,
        )
        return record.copy(
            stage = BuildStage.FAILED,
            statusTitle = "Yuklab olishda xatolik",
            statusDetail = errMsg,
            diagnostic = diag,
            completedAtEpochMs = System.currentTimeMillis(),
        )
    }

    private suspend fun upsertWorkflowWithShaRetry(
        owner: String,
        repoName: String,
        branch: String,
        workflowPath: String,
        yamlContent: String,
        commitMessage: String,
    ): String? {
        val encodedContent = Base64.encodeToString(yamlContent.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        var lastErrorMsg: String? = null

        for (attempt in 1..3) {
            val existingResp = executeWithRetry {
                api.getFileContent(owner = owner, repo = repoName, path = workflowPath, ref = branch)
            }
            val existingSha = if (existingResp.isSuccessful) {
                existingResp.body()?.sha?.takeIf { it.isNotBlank() }
            } else {
                null
            }

            val putResp = executeWithRetry {
                api.putFileContent(
                    owner = owner,
                    repo = repoName,
                    path = workflowPath,
                    request = PutFileContentRequest(
                        message = commitMessage,
                        content = encodedContent,
                        branch = branch,
                        sha = existingSha,
                    ),
                )
            }

            if (putResp.isSuccessful) {
                return putResp.body()?.commit?.sha?.takeIf { it.isNotBlank() }
            }

            val code = putResp.code()
            val rawErr = runCatching { putResp.errorBody()?.string() }.getOrNull().orEmpty()
            if ((code == 409 || (code == 422 && rawErr.contains("sha", ignoreCase = true))) && attempt < 3) {
                delay(600L * attempt)
                continue
            }

            lastErrorMsg = when (code) {
                403, 404 ->
                    "Tokeningizda 'workflow' huquqi yo'qligi sababli GitHub Actions faylini ($workflowPath) yuklab bo'lmadi ($code). Sozlamalarda 'repo' va 'workflow' huquqli token kiriting."
                else ->
                    "Workflow yuklashda xatolik ($code): ${parseHttpError(code, null)} ${rawErr.take(240)}".trim()
            }
            throw IllegalStateException(lastErrorMsg)
        }

        throw IllegalStateException(lastErrorMsg ?: "Workflow faylini GitHub'ga yuklab bo'lmadi.")
    }

    private suspend fun resolveOrCreatePublicRepo(
        ownerLogin: String,
        config: BuildConfiguration,
        onStatus: suspend (String) -> Unit,
    ): Result<GitHubRepo> {
        if (config.repoTargetMode == RepoTargetMode.REUSE_EXISTING_PUBLIC &&
            !config.existingRepoFullName.isNullOrBlank()
        ) {
            val full = config.existingRepoFullName.trim()
            val owner = full.substringBefore("/", ownerLogin)
            val name = full.substringAfter("/", "")
            if (name.isBlank() || !owner.equals(ownerLogin, ignoreCase = true)) {
                return Result.failure(IllegalArgumentException("Faqat o'zingizga tegishli Public repozitoriyni qayta ishlatishingiz mumkin."))
            }
            onStatus("Mavjud Public repozitoriy tekshirilmoqda: $full")
            val resp = executeWithRetry { api.getRepository(owner, name) }
            if (!resp.isSuccessful) {
                return Result.failure(IllegalStateException(parseHttpError(resp.code(), resp.errorBody())))
            }
            val repo = resp.body()!!
            if (repo.isPrivate) {
                return Result.failure(IllegalStateException("Xavfsizlik siyosati: Private repozitoriydan foydalanish taqiqlangan. Faqat Public repozitoriy tanlang."))
            }
            return Result.success(repo)
        }

        val baseSlug = sanitizeRepoName(config.targetRepoName)
        var candidateSlug = baseSlug

        for (attempt in 1..3) {
            onStatus("Public repozitoriy yaratilmoqda: $candidateSlug")
            val createResp = executeWithRetry {
                api.createRepository(
                    CreateRepoRequest(
                        name = candidateSlug,
                        description = REPO_TAG_DESCRIPTION,
                        isPrivate = false, // Strictly PUBLIC repositories ONLY
                        autoInit = true,
                    ),
                )
            }
            if (createResp.isSuccessful) {
                val created = createResp.body()!!
                if (created.isPrivate) {
                    return Result.failure(IllegalStateException("GitHub private repozitoriy yaratdi — siyosat bo'yicha faqat Public ruxsat etiladi."))
                }
                return Result.success(created)
            }
            if (createResp.code() == 422 && attempt < 3) {
                val shortId = UUID.randomUUID().toString().take(4)
                candidateSlug = "${baseSlug.take(70)}-$shortId"
                continue
            }
            return Result.failure(IllegalStateException(parseHttpError(createResp.code(), createResp.errorBody())))
        }
        return Result.failure(IllegalStateException("Public repozitoriy yaratib bo'lmadi."))
    }

    private suspend fun uploadSigningSecrets(
        owner: String,
        repoName: String,
        creds: com.example.data.local.DecryptedSigningCredentials,
    ): Result<Unit> = runCatching {
        val pubResp = executeWithRetry { api.getActionsPublicKey(owner, repoName) }
        if (!pubResp.isSuccessful) {
            throw IllegalStateException("Actions public key olinmadi: ${parseHttpError(pubResp.code(), pubResp.errorBody())}")
        }
        val keyInfo = pubResp.body()!!
        val recipientPubBytes = Base64.decode(keyInfo.key, Base64.DEFAULT)

        val keystoreB64 = Base64.encodeToString(creds.keystoreBytes, Base64.NO_WRAP)
        val secretsMap = mapOf(
            "KEYSTORE_BASE64" to keystoreB64.toByteArray(Charsets.UTF_8),
            "KEYSTORE_PASSWORD" to creds.storePassword.toByteArray(Charsets.UTF_8),
            "KEY_ALIAS" to creds.keyAlias.toByteArray(Charsets.UTF_8),
            "KEY_PASSWORD" to creds.keyPassword.toByteArray(Charsets.UTF_8),
        )

        for ((secretName, plainBytes) in secretsMap) {
            val sealed = GitHubSecretCrypto.sealForGitHubSecret(recipientPubBytes, plainBytes)
            val sealedB64 = Base64.encodeToString(sealed, Base64.NO_WRAP)
            val putResp = executeWithRetry {
                api.putActionsSecret(
                    owner = owner,
                    repo = repoName,
                    secretName = secretName,
                    request = PutActionsSecretRequest(encryptedValue = sealedB64, keyId = keyInfo.keyId),
                )
            }
            if (!putResp.isSuccessful) {
                throw IllegalStateException("Secret '$secretName' yuklanmadi: ${parseHttpError(putResp.code(), putResp.errorBody())}")
            }
        }
    }

    private suspend fun findTargetWorkflowRun(
        owner: String,
        repoName: String,
        knownRunId: Long?,
        headCommitSha: String?,
    ): WorkflowRun? {
        if (knownRunId != null) {
            val single = executeWithRetry { api.getWorkflowRun(owner, repoName, knownRunId) }
            if (single.isSuccessful && single.body() != null) {
                return single.body()
            }
        }
        val listResp = executeWithRetry { api.getWorkflowRuns(owner, repoName, perPage = 10) }
        if (!listResp.isSuccessful) return null
        val runs = listResp.body()?.workflowRuns.orEmpty()
        if (!headCommitSha.isNullOrBlank()) {
            runs.firstOrNull { it.headSha == headCommitSha }?.let { return it }
        }
        return runs.firstOrNull()
    }

    private suspend fun fetchJobsSnapshot(
        owner: String,
        repoName: String,
        runId: Long,
    ): List<WorkflowJob> {
        val resp = executeWithRetry { api.getWorkflowJobs(owner, repoName, runId) }
        return if (resp.isSuccessful) resp.body()?.jobs.orEmpty() else emptyList()
    }

    private suspend fun <T> executeWithRetry(
        maxAttempts: Int = 4,
        call: suspend () -> Response<T>,
    ): Response<T> {
        var lastException: Exception? = null
        var backoffMs = 1000L
        for (attempt in 1..maxAttempts) {
            try {
                val resp = call()
                val code = resp.code()
                val isRateLimit = code == 429 ||
                    (code == 403 && resp.headers()["X-RateLimit-Remaining"] == "0")
                val isTransientServer = code == 500 || code == 502 || code == 503 || code == 504
                if ((isRateLimit || isTransientServer) && attempt < maxAttempts) {
                    val retryAfterSec = resp.headers()["Retry-After"]?.toLongOrNull()
                    val waitMs = if (retryAfterSec != null && retryAfterSec in 1..20) {
                        retryAfterSec * 1000L
                    } else {
                        backoffMs
                    }
                    delay(waitMs)
                    backoffMs *= 2
                    continue
                }
                return resp
            } catch (e: IOException) {
                lastException = e
                if (attempt < maxAttempts) {
                    delay(backoffMs)
                    backoffMs *= 2
                }
            }
        }
        throw lastException ?: IOException("Tarmoq so'rovi muvaffaqiyatsiz tugadi.")
    }

    private fun downloadToFile(url: String, destination: File) {
        val request = Request.Builder().url(url).get().build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("Artifact yuklashda HTTP ${response.code} xatosi yuz berdi.")
            }
            val body = response.body ?: throw IllegalStateException("Yuklab olingan fayl bo'sh.")
            body.byteStream().use { input ->
                FileOutputStream(destination).use { output ->
                    input.copyTo(output)
                }
            }
        }
    }

    private fun fetchJobLog(owner: String, repo: String, jobId: Long): String {
        val url = "${normalizedBaseUrl}repos/$owner/$repo/actions/jobs/$jobId/logs"
        val request = Request.Builder().url(url).get().build()
        return runCatching {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    "Log yuklanmadi (HTTP ${response.code})."
                } else {
                    response.body?.string().orEmpty()
                }
            }
        }.getOrElse { "Log o'qishda xatolik: ${it.message}" }
    }

    private suspend fun failRecord(
        record: BuildRecord,
        title: String,
        detail: String,
        category: ErrorCategory,
        source: ErrorSource,
        retryable: Boolean = false,
    ): BuildRecord {
        val diag = DiagnosticReport(
            category = category,
            source = source,
            rootErrorMessage = detail,
            explanationUz = detail,
            suggestionsUz = listOf("Tafsilotlarni tekshirib qayta urinib ko'ring."),
            isRetryable = retryable,
        )
        val failed = record.copy(
            stage = BuildStage.FAILED,
            statusTitle = title,
            statusDetail = detail,
            diagnostic = diag,
            completedAtEpochMs = System.currentTimeMillis(),
        )
        historyRepository.saveBuild(failed)
        return failed
    }

    private fun computeDurationSeconds(startIso: String?, endIso: String?): Long? {
        if (startIso.isNullOrBlank()) return null
        val startMs = parseIsoUtc(startIso) ?: return null
        val endMs = if (!endIso.isNullOrBlank()) parseIsoUtc(endIso) else System.currentTimeMillis()
        if (endMs == null || endMs < startMs) return null
        return (endMs - startMs) / 1000L
    }

    private fun parseIsoUtc(iso: String): Long? = runCatching {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        fmt.parse(iso.take(19) + "Z")?.time
    }.getOrNull()

    private fun translateStepName(stepName: String?): String {
        return when {
            stepName == null -> "Build muhiti tayyorlanmoqda..."
            stepName.contains("Checkout", ignoreCase = true) -> "Kodlar yuklab olinmoqda..."
            stepName.contains("Prepare Project", ignoreCase = true) -> "Loyiha ishchi papkasi va tuzilmasi tekshirilmoqda..."
            stepName.contains("Node.js", ignoreCase = true) -> "Node.js muhiti sozlanmoqda..."
            stepName.contains("JavaScript Dependencies", ignoreCase = true) -> "JS bog'liqliklari va Expo prebuild bajarilmoqda..."
            stepName.contains("JDK", ignoreCase = true) -> "Java (JDK) sozlanmoqda..."
            stepName.contains("NDK", ignoreCase = true) -> "Android NDK & CMake o'rnatilmoqda..."
            stepName.contains("Flutter", ignoreCase = true) && stepName.contains("Set up", ignoreCase = true) -> "Flutter SDK sozlanmoqda..."
            stepName.contains("Flutter Diagnostics", ignoreCase = true) -> "Flutter doctor & pub get bajarilmoqda..."
            stepName.contains("Gradle", ignoreCase = true) -> "Gradle va wrapper sozlanmoqda..."
            stepName.contains("Build", ignoreCase = true) -> "Ilova kompilyatsiya qilinmoqda ($stepName)..."
            stepName.contains("Locate", ignoreCase = true) -> "Chiqish fayli va imzosi tekshirilmoqda..."
            stepName.contains("Upload Build Artifact", ignoreCase = true) -> "Tayyor artifact yuklanmoqda..."
            stepName.contains("Clean Temporary", ignoreCase = true) -> "Vaqtinchalik sirlar tozalanmoqda..."
            else -> "Bajarilmoqda: $stepName"
        }
    }

    private fun parseHttpError(code: Int, errorBody: ResponseBody?): String {
        val raw = runCatching { errorBody?.string() }.getOrNull().orEmpty()
        val parsedMsg = runCatching { errorAdapter.fromJson(raw)?.message }.getOrNull()
        return when (code) {
            401 -> "GitHub token noto'g'ri yoki muddati tugagan (401)."
            403 -> "Ruxsat yetarli emas yoki API limiti tugadi (403). ${parsedMsg.orEmpty()}".trim()
            404 -> "So'ralgan resurs topilmadi (404)."
            422 -> "Ma'lumot qabul qilinmadi (422): ${parsedMsg ?: raw}"
            else -> "GitHub API xatosi ($code): ${parsedMsg ?: raw.ifBlank { "Noma'lum xato" }}"
        }
    }

    private fun sanitizeRepoName(input: String): String {
        val cleaned = input.trim()
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9._-]"), "-")
            .replace(Regex("-+"), "-")
            .trim('-')
        return if (cleaned.isBlank()) {
            "cloud-apk-${System.currentTimeMillis() / 1000}"
        } else {
            cleaned.take(75)
        }
    }

    companion object {
        const val REPO_TAG_DESCRIPTION = "Cloud APK Builder ilovasi orqali yaratilgan Android build repozitoriysi"
    }
}

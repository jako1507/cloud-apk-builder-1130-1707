package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ApkStorageManager
import com.example.data.local.BuildHistoryRepository
import com.example.data.local.SecurePreferences
import com.example.data.repository.GitHubBuildRepository
import com.example.data.zip.ZipProjectProcessor
import com.example.domain.model.BuildConfiguration
import com.example.domain.model.BuildMode
import com.example.domain.model.BuildStage
import com.example.domain.model.ErrorCategory
import com.example.domain.model.OutputFormat
import com.example.domain.model.RepairKind
import com.example.domain.model.RepoTargetMode
import com.example.ui.viewmodel.HomeBuildViewModel
import com.example.ui.viewmodel.ProjectsViewModel
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GitHubRepositoryIntegrationTest {

    @Test
    fun gitHubRepository_handlesAuthScopesRetryRepoCrudAndDispatch() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = SecurePreferences(context)
        val storage = ApkStorageManager(context)
        val history = BuildHistoryRepository(context)

        val userAttempts = AtomicInteger(0)
        var lastAuthHeader: String? = null
        var deletedRepoCalled = false
        var dispatchedRef: String? = null

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/user/repos") { ex ->
            val body = """[{"id":101,"name":"demo-apk","full_name":"uzdev/demo-apk","description":"Cloud APK Builder","private":false,"html_url":"https://github.com/uzdev/demo-apk","default_branch":"main","owner":{"login":"uzdev"}}]"""
            ex.responseHeaders.add("Content-Type", "application/json")
            val bytes = body.toByteArray()
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.createContext("/user") { ex ->
            lastAuthHeader = ex.requestHeaders.getFirst("Authorization")
            val attempt = userAttempts.incrementAndGet()
            if (attempt == 1) {
                ex.responseHeaders.add("Retry-After", "1")
                val err = """{"message":"rate limit"}""".toByteArray()
                ex.sendResponseHeaders(429, err.size.toLong())
                ex.responseBody.use { it.write(err) }
            } else {
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.responseHeaders.add("X-OAuth-Scopes", "repo, workflow, delete_repo")
                val ok = """{"login":"uzdev","name":"Uzbek Dev","public_repos":4,"html_url":"https://github.com/uzdev"}""".toByteArray()
                ex.sendResponseHeaders(200, ok.size.toLong())
                ex.responseBody.use { it.write(ok) }
            }
        }
        server.createContext("/repos/uzdev/demo-apk/branches") { ex ->
            val json = """[{"name":"main","protected":false},{"name":"release","protected":true}]""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, json.size.toLong())
            ex.responseBody.use { it.write(json) }
        }
        server.createContext("/repos/uzdev/demo-apk/actions/workflows/build.yml/dispatches") { ex ->
            dispatchedRef = ex.requestBody.bufferedReader().readText()
            ex.sendResponseHeaders(204, -1)
        }
        server.createContext("/repos/uzdev/demo-apk/actions/workflows") { ex ->
            val json = """{"total_count":1,"workflows":[{"id":77,"name":"Cloud APK Builder","path":".github/workflows/build.yml","state":"active"}]}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, json.size.toLong())
            ex.responseBody.use { it.write(json) }
        }
        server.createContext("/repos/uzdev/demo-apk") { ex ->
            if (ex.requestMethod.equals("DELETE", ignoreCase = true)) {
                deletedRepoCalled = true
                ex.sendResponseHeaders(204, -1)
            } else {
                ex.sendResponseHeaders(404, -1)
            }
        }
        server.start()

        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}/"
            val repo = GitHubBuildRepository(context, prefs, storage, history, baseUrl = baseUrl)

            val ver = repo.verifyToken("sample-local-test-credential")
            assertTrue(ver.isSuccess)
            assertEquals("Bearer sample-local-test-credential", lastAuthHeader)
            assertEquals("uzdev", ver.getOrNull()?.user?.login)
            assertTrue(ver.getOrNull()?.scopes.orEmpty().contains("workflow"))
            assertEquals(2, userAttempts.get())

            val reposRes = repo.fetchRepositories()
            assertTrue(reposRes.isSuccess)
            assertEquals(1, reposRes.getOrNull()?.size)

            val branchesRes = repo.fetchBranches("uzdev", "demo-apk")
            assertTrue(branchesRes.isSuccess)
            assertEquals(listOf("main", "release"), branchesRes.getOrNull()?.map { it.name })

            val wfRes = repo.fetchWorkflows("uzdev", "demo-apk")
            assertTrue(wfRes.isSuccess)
            assertEquals(1, wfRes.getOrNull()?.size)

            val dispatchRes = repo.dispatchWorkflow("uzdev", "demo-apk", "build.yml", "main")
            assertTrue(dispatchRes.isSuccess)
            assertTrue(dispatchedRef.orEmpty().contains("main"))

            val delRes = repo.deleteRepository("uzdev", "demo-apk")
            assertTrue(delRes.isSuccess)
            assertTrue(deletedRepoCalled)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun gitHubRepository_endToEndCloudBuildUploadsVerifiesArtifactAndStripsAuthOnRedirect() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = SecurePreferences(context)
        prefs.saveToken("local-e2e-credential")
        val storage = ApkStorageManager(context)
        val history = BuildHistoryRepository(context)

        val tempRoot = Files.createTempDirectory("gh_e2e_test").toFile()
        var redirectAuthHeader: String? = "UNSET"
        var createdPrivateFlag: Boolean? = null
        val runPolls = AtomicInteger(0)

        // Build valid signed-like APK inside artifact ZIP bytes
        val apkBytes = createZipBytes(
            mapOf(
                "AndroidManifest.xml" to ByteArray(320) { 7 },
                "classes.dex" to ByteArray(256) { 8 },
                "META-INF/CERT.RSA" to ByteArray(64) { 9 },
            ),
        )
        val artifactZipBytes = createZipBytes(mapOf("app-debug.apk" to apkBytes))

        // Secondary artifact host to verify Authorization header is NOT sent across redirect
        val cdnServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        cdnServer.createContext("/download/tayyor-apk.zip") { ex ->
            redirectAuthHeader = ex.requestHeaders.getFirst("Authorization")
            ex.responseHeaders.add("Content-Type", "application/zip")
            ex.sendResponseHeaders(200, artifactZipBytes.size.toLong())
            ex.responseBody.use { it.write(artifactZipBytes) }
        }
        cdnServer.start()

        val apiServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        apiServer.createContext("/user") { ex ->
            val ok = """{"login":"uzdev","name":"Uzbek Dev","public_repos":1,"html_url":"https://github.com/uzdev"}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/user/repos") { ex ->
            val reqBody = ex.requestBody.bufferedReader().readText()
            createdPrivateFlag = reqBody.contains("\"private\":true")
            val ok = """{"id":55,"name":"sample-app","full_name":"uzdev/sample-app","private":false,"html_url":"https://github.com/uzdev/sample-app","default_branch":"main","owner":{"login":"uzdev"}}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(201, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/sample-app/git/ref/heads/main") { ex ->
            val ok = """{"ref":"refs/heads/main","object":{"sha":"basecommit123","type":"commit"}}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/sample-app/git/commits/basecommit123") { ex ->
            val ok = """{"sha":"basecommit123","tree":{"sha":"basetree123"}}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/sample-app/git/blobs") { ex ->
            val ok = """{"sha":"blobsha_${System.nanoTime()}"}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(201, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/sample-app/git/trees") { ex ->
            val ok = """{"sha":"newtreesha"}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(201, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/sample-app/git/commits") { ex ->
            val ok = """{"sha":"newcommitsha"}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(201, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/sample-app/git/refs/heads/main") { ex ->
            val ok = """{"ref":"refs/heads/main","object":{"sha":"newcommitsha","type":"commit"}}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/sample-app/actions/runs/9001/jobs") { ex ->
            val status = if (runPolls.get() <= 1) "in_progress" else "completed"
            val conclusion = if (status == "completed") "\"success\"" else "null"
            val ok = """{"total_count":1,"jobs":[{"id":801,"name":"build","status":"$status","conclusion":$conclusion,"steps":[{"name":"Build Native Android","status":"$status","conclusion":$conclusion,"number":1}]}]}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/sample-app/actions/runs/9001/artifacts") { ex ->
            val dlUrl = "http://127.0.0.1:${apiServer.address.port}/artifact-redirect/99"
            val ok = """{"total_count":1,"artifacts":[{"id":99,"name":"tayyor-apk","size_in_bytes":${artifactZipBytes.size},"archive_download_url":"$dlUrl","expired":false}]}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/sample-app/contents/") { ex ->
            if (ex.requestMethod.equals("GET", ignoreCase = true)) {
                ex.sendResponseHeaders(404, -1)
            } else {
                val ok = """{"content":{"sha":"wf_sha_sample"}}""".toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(201, ok.size.toLong())
                ex.responseBody.use { it.write(ok) }
            }
        }
        apiServer.createContext("/repos/uzdev/sample-app/actions/runs/9001") { ex ->
            val poll = runPolls.incrementAndGet()
            val status = if (poll <= 1) "in_progress" else "completed"
            val conclusion = if (status == "completed") "\"success\"" else "null"
            val ok = """{"id":9001,"name":"Cloud APK Builder","status":"$status","conclusion":$conclusion,"head_sha":"newcommitsha","html_url":"https://github.com/uzdev/sample-app/actions/runs/9001","run_number":1}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/sample-app/actions/runs") { ex ->
            val poll = runPolls.incrementAndGet()
            val status = if (poll == 1) "in_progress" else "completed"
            val conclusion = if (status == "completed") "\"success\"" else "null"
            val ok = """{"total_count":1,"workflow_runs":[{"id":9001,"name":"Cloud APK Builder","status":"$status","conclusion":$conclusion,"head_sha":"newcommitsha","html_url":"https://github.com/uzdev/sample-app/actions/runs/9001","run_number":1}]}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/artifact-redirect/99") { ex ->
            ex.responseHeaders.add("Location", "http://127.0.0.1:${cdnServer.address.port}/download/tayyor-apk.zip")
            ex.sendResponseHeaders(302, -1)
        }
        apiServer.start()

        try {
            val sampleZip = File(tempRoot, "demo.zip")
            sampleZip.writeBytes(
                createZipBytes(
                    mapOf(
                        "settings.gradle.kts" to "rootProject.name = \"SampleApp\"".toByteArray(),
                        "app/build.gradle.kts" to "plugins { id(\"com.android.application\") }".toByteArray(),
                        "app/src/main/MainActivity.kt" to "class MainActivity".toByteArray(),
                    ),
                ),
            )
            val inspection = ZipProjectProcessor.inspectAndStageFile(
                sourceZip = sampleZip,
                displayFileName = "demo.zip",
                stagingWorkDir = File(tempRoot, "stage"),
            )

            val repo = GitHubBuildRepository(
                context = context,
                preferences = prefs,
                storageManager = storage,
                historyRepository = history,
                baseUrl = "http://127.0.0.1:${apiServer.address.port}/",
            )

            val records = repo.startCloudBuild(
                inspection = inspection,
                config = BuildConfiguration(
                    projectId = "proj-e2e",
                    outputFormat = OutputFormat.APK,
                    buildMode = BuildMode.DEBUG,
                    repoTargetMode = RepoTargetMode.CREATE_NEW_PUBLIC,
                    targetRepoName = "sample-app",
                ),
            ).toList()

            assertFalse(createdPrivateFlag ?: true)
            val finalRecord = records.last()
            assertEquals(BuildStage.READY, finalRecord.stage)
            val artifact = requireNotNull(finalRecord.artifact)
            assertTrue(artifact.verifiedIntegrity)
            assertTrue(artifact.signatureVerified)
            assertNull("Authorization header must not leak across 302 artifact redirect", redirectAuthHeader)
        } finally {
            apiServer.stop(0)
            cdnServer.stop(0)
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun gitHubRepository_failedRunFetchesLogsAndProducesDiagnostics() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = SecurePreferences(context)
        prefs.saveToken("local-fail-credential")
        val storage = ApkStorageManager(context)
        val history = BuildHistoryRepository(context)

        val apiServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        apiServer.createContext("/repos/uzdev/fail-repo/actions/runs/7001/jobs") { ex ->
            val ok = """{"total_count":1,"jobs":[{"id":555,"name":"build","status":"completed","conclusion":"failure","steps":[{"name":"Build Native Android","status":"completed","conclusion":"failure","number":4}]}]}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/fail-repo/actions/runs/7001") { ex ->
            val ok = """{"id":7001,"name":"Cloud APK Builder","status":"completed","conclusion":"failure","head_sha":"deadbeef","html_url":"https://github.com/uzdev/fail-repo/actions/runs/7001","run_number":2}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/fail-repo/actions/jobs/555/logs") { ex ->
            val log = "e: file:///home/runner/work/fail-repo/src_project/app/src/main/java/App.kt:12:5 Unresolved reference: BrokenSymbol\nExecution failed for task ':app:compileDebugKotlin'."
                .toByteArray()
            ex.sendResponseHeaders(200, log.size.toLong())
            ex.responseBody.use { it.write(log) }
        }
        apiServer.start()

        try {
            val repo = GitHubBuildRepository(
                context = context,
                preferences = prefs,
                storageManager = storage,
                historyRepository = history,
                baseUrl = "http://127.0.0.1:${apiServer.address.port}/",
            )
            val seed = com.example.domain.model.BuildRecord(
                id = "fail-build-1",
                projectName = "FailDemo",
                ecosystem = com.example.domain.model.EcosystemType.KOTLIN_ANDROID,
                outputFormat = OutputFormat.APK,
                buildMode = BuildMode.DEBUG,
                signingStatus = com.example.domain.model.SigningStatus.DEBUG_KEY,
                repoFullName = "uzdev/fail-repo",
                workflowRunId = 7001L,
                headCommitSha = "deadbeef",
                stage = BuildStage.BUILDING,
            )
            history.saveBuild(seed)

            val refreshed = repo.refreshSingleBuildSnapshot("fail-build-1").getOrThrow()
            assertEquals(BuildStage.FAILED, refreshed.stage)
            assertNotNull(refreshed.diagnostic)
            assertEquals(ErrorCategory.KOTLIN, refreshed.diagnostic?.category)
            assertTrue(refreshed.diagnostic?.affectedFiles.orEmpty().contains("app/src/main/java/App.kt"))
        } finally {
            apiServer.stop(0)
        }
    }

    @Test
    fun gitHubRepository_autoRepairsBrokenDebugSigningAndRetriesToSuccess() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = SecurePreferences(context)
        prefs.saveToken("local-repair-credential")
        val storage = ApkStorageManager(context)
        val history = BuildHistoryRepository(context)
        val tempRoot = Files.createTempDirectory("gh_repair_e2e_test").toFile()

        val apkBytes = createZipBytes(
            mapOf(
                "AndroidManifest.xml" to ByteArray(320) { 4 },
                "classes.dex" to ByteArray(256) { 5 },
                "META-INF/CERT.RSA" to ByteArray(64) { 6 },
            ),
        )
        val artifactZipBytes = createZipBytes(mapOf("app-debug.apk" to apkBytes))
        val commitCounter = AtomicInteger(0)
        val uploadedBlobPayloads = mutableListOf<String>()

        val apiServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        apiServer.createContext("/user") { ex ->
            val ok = """{"login":"uzdev","name":"Uzbek Dev","public_repos":1,"html_url":"https://github.com/uzdev"}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/user/repos") { ex ->
            val ok = """{"id":88,"name":"repair-app","full_name":"uzdev/repair-app","private":false,"html_url":"https://github.com/uzdev/repair-app","default_branch":"main","owner":{"login":"uzdev"}}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(201, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/repair-app/git/ref/heads/main") { ex ->
            val ok = """{"ref":"refs/heads/main","object":{"sha":"base000","type":"commit"}}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/repair-app/git/commits/base000") { ex ->
            val ok = """{"sha":"base000","tree":{"sha":"basetree000"}}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/repair-app/git/commits/commit_1") { ex ->
            val ok = """{"sha":"commit_1","tree":{"sha":"tree_1"}}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/repair-app/git/blobs") { ex ->
            val raw = ex.requestBody.readAllBytes().toString(Charsets.UTF_8)
            synchronized(uploadedBlobPayloads) { uploadedBlobPayloads.add(raw) }
            val ok = """{"sha":"blob_${System.nanoTime()}"}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(201, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/repair-app/git/trees") { ex ->
            val n = commitCounter.get() + 1
            val ok = """{"sha":"tree_$n"}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(201, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/repair-app/git/commits") { ex ->
            val n = commitCounter.incrementAndGet()
            val ok = """{"sha":"commit_$n"}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(201, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/repair-app/contents/") { ex ->
            if (ex.requestMethod.equals("GET", ignoreCase = true)) {
                val ok = """{"sha":"existing_repair_wf_sha"}""".toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, ok.size.toLong())
                ex.responseBody.use { it.write(ok) }
            } else {
                val ok = """{"content":{"sha":"updated_repair_wf_sha"}}""".toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, ok.size.toLong())
                ex.responseBody.use { it.write(ok) }
            }
        }
        apiServer.createContext("/repos/uzdev/repair-app/git/refs/heads/main") { ex ->
            val n = commitCounter.get()
            val ok = """{"ref":"refs/heads/main","object":{"sha":"commit_$n","type":"commit"}}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/repair-app/actions/runs") { ex ->
            val n = commitCounter.get()
            val ok = if (n <= 1) {
                """{"total_count":1,"workflow_runs":[{"id":5001,"name":"Cloud APK Builder","status":"completed","conclusion":"failure","head_sha":"commit_1","html_url":"https://github.com/uzdev/repair-app/actions/runs/5001","run_number":1}]}"""
            } else {
                """{"total_count":1,"workflow_runs":[{"id":5002,"name":"Cloud APK Builder","status":"completed","conclusion":"success","head_sha":"commit_$n","html_url":"https://github.com/uzdev/repair-app/actions/runs/5002","run_number":2}]}"""
            }.toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/repair-app/actions/runs/5001/jobs") { ex ->
            val ok = """{"total_count":1,"jobs":[{"id":6001,"name":"build","status":"completed","conclusion":"failure","steps":[{"name":"Build Native Android","status":"completed","conclusion":"failure","number":5}]}]}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/repair-app/actions/jobs/6001/logs") { ex ->
            val log = "Execution failed for task ':app:validateSigningDebug'.\nKeystore file '/home/runner/work/repair-app/src_project/debug.keystore' not found for signing config 'debugConfig'."
                .toByteArray()
            ex.sendResponseHeaders(200, log.size.toLong())
            ex.responseBody.use { it.write(log) }
        }
        apiServer.createContext("/repos/uzdev/repair-app/actions/runs/5002/jobs") { ex ->
            val ok = """{"total_count":1,"jobs":[{"id":6002,"name":"build","status":"completed","conclusion":"success","steps":[{"name":"Build Native Android","status":"completed","conclusion":"success","number":5}]}]}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/repair-app/actions/runs/5002/artifacts") { ex ->
            val dlUrl = "http://127.0.0.1:${apiServer.address.port}/dl-repair/tayyor-apk.zip"
            val ok = """{"total_count":1,"artifacts":[{"id":777,"name":"tayyor-apk","size_in_bytes":${artifactZipBytes.size},"archive_download_url":"$dlUrl","expired":false}]}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/dl-repair/tayyor-apk.zip") { ex ->
            ex.responseHeaders.add("Content-Type", "application/zip")
            ex.sendResponseHeaders(200, artifactZipBytes.size.toLong())
            ex.responseBody.use { it.write(artifactZipBytes) }
        }
        apiServer.start()

        try {
            val brokenGradle = """
                plugins { id("com.android.application") }
                android {
                    compileSdk = 36
                    signingConfigs {
                        create("debugConfig") {
                            storeFile = file("${'$'}{rootDir}/debug.keystore")
                            storePassword = "android"
                            keyAlias = "androiddebugkey"
                            keyPassword = "android"
                        }
                    }
                    buildTypes {
                        debug {
                            signingConfig = signingConfigs.getByName("debugConfig")
                        }
                    }
                }
            """.trimIndent()
            val sampleZip = File(tempRoot, "broken_debug.zip")
            sampleZip.writeBytes(
                createZipBytes(
                    mapOf(
                        "settings.gradle.kts" to "rootProject.name = \"RepairE2E\"".toByteArray(),
                        "app/build.gradle.kts" to brokenGradle.toByteArray(),
                        "app/src/main/MainActivity.kt" to "class MainActivity".toByteArray(),
                    ),
                ),
            )
            val inspection = ZipProjectProcessor.inspectAndStageFile(
                sourceZip = sampleZip,
                displayFileName = "broken_debug.zip",
                stagingWorkDir = File(tempRoot, "stage"),
            )
            assertTrue(inspection.detection.hasBrokenDebugSigningConfig)

            val repo = GitHubBuildRepository(
                context = context,
                preferences = prefs,
                storageManager = storage,
                historyRepository = history,
                baseUrl = "http://127.0.0.1:${apiServer.address.port}/",
            )
            val records = repo.startCloudBuild(
                inspection = inspection,
                config = BuildConfiguration(
                    projectId = "proj-repair-e2e",
                    outputFormat = OutputFormat.APK,
                    buildMode = BuildMode.DEBUG,
                    repoTargetMode = RepoTargetMode.CREATE_NEW_PUBLIC,
                    targetRepoName = "repair-app",
                ),
            ).toList()

            val finalRecord = records.last()
            assertEquals(BuildStage.READY, finalRecord.stage)
            assertEquals(1, finalRecord.retryCount)
            assertTrue(finalRecord.repairHistory.any { it.kind == RepairKind.DEBUG_SIGNING_CONFIG })
            assertNotNull(finalRecord.artifact)
            assertTrue(finalRecord.artifact!!.signatureVerified)
            // Preflight repaired app/build.gradle.kts in stagedRootDir so uploaded file has no debugConfig
            val repairedOnDisk = File(inspection.stagedRootDir, "app/build.gradle.kts").readText()
            assertFalse(repairedOnDisk.contains("debugConfig"))
            assertTrue(repairedOnDisk.contains("signingConfigs.getByName(\"debug\")"))
        } finally {
            apiServer.stop(0)
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun gitHubRepository_capsAutoRepairRetriesAtMaxRetries() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = SecurePreferences(context)
        prefs.saveToken("local-cap-credential")
        val storage = ApkStorageManager(context)
        val history = BuildHistoryRepository(context)
        val tempRoot = Files.createTempDirectory("gh_cap_test").toFile()

        val commitCounter = AtomicInteger(0)
        val apiServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        apiServer.createContext("/user") { ex ->
            val ok = """{"login":"uzdev","name":"Uzbek Dev","public_repos":1,"html_url":"https://github.com/uzdev"}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/user/repos") { ex ->
            val ok = """{"id":89,"name":"cap-app","full_name":"uzdev/cap-app","private":false,"html_url":"https://github.com/uzdev/cap-app","default_branch":"main","owner":{"login":"uzdev"}}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(201, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/cap-app/git/ref/heads/main") { ex ->
            val ok = """{"ref":"refs/heads/main","object":{"sha":"base0","type":"commit"}}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/cap-app/git/commits/base0") { ex ->
            val ok = """{"sha":"base0","tree":{"sha":"basetree0"}}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/cap-app/git/commits/c_") { ex ->
            val sha = ex.requestURI.path.substringAfterLast('/')
            val ok = """{"sha":"$sha","tree":{"sha":"tree_$sha"}}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/cap-app/git/blobs") { ex ->
            val ok = """{"sha":"blob_${System.nanoTime()}"}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(201, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/cap-app/git/trees") { ex ->
            val ok = """{"sha":"tree_${commitCounter.get() + 1}"}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(201, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/cap-app/git/commits") { ex ->
            val n = commitCounter.incrementAndGet()
            val ok = """{"sha":"c_$n"}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(201, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/cap-app/contents/") { ex ->
            if (ex.requestMethod.equals("GET", ignoreCase = true)) {
                ex.sendResponseHeaders(404, -1)
            } else {
                val ok = """{"content":{"sha":"cap_wf_sha"}}""".toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(201, ok.size.toLong())
                ex.responseBody.use { it.write(ok) }
            }
        }
        apiServer.createContext("/repos/uzdev/cap-app/git/refs/heads/main") { ex ->
            val n = commitCounter.get()
            val ok = """{"ref":"refs/heads/main","object":{"sha":"c_$n","type":"commit"}}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/cap-app/actions/runs") { ex ->
            val n = commitCounter.get()
            val runId = 8000L + n
            val ok = """{"total_count":1,"workflow_runs":[{"id":$runId,"name":"Cloud APK Builder","status":"completed","conclusion":"failure","head_sha":"c_$n","html_url":"https://github.com/uzdev/cap-app/actions/runs/$runId","run_number":$n}]}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/cap-app/actions/runs/") { ex ->
            val path = ex.requestURI.path
            if (path.endsWith("/jobs")) {
                val ok = """{"total_count":1,"jobs":[{"id":9100,"name":"build","status":"completed","conclusion":"failure","steps":[{"name":"Build Native Android","status":"completed","conclusion":"failure","number":1}]}]}""".toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, ok.size.toLong())
                ex.responseBody.use { it.write(ok) }
            } else {
                ex.sendResponseHeaders(404, -1)
            }
        }
        apiServer.createContext("/repos/uzdev/cap-app/actions/jobs/9100/logs") { ex ->
            val log = "./gradlew: No such file or directory".toByteArray()
            ex.sendResponseHeaders(200, log.size.toLong())
            ex.responseBody.use { it.write(log) }
        }
        apiServer.start()

        try {
            val sampleZip = File(tempRoot, "cap.zip")
            sampleZip.writeBytes(
                createZipBytes(
                    mapOf(
                        "settings.gradle.kts" to "rootProject.name = \"Cap\"".toByteArray(),
                        "app/build.gradle.kts" to "plugins { id(\"com.android.application\") }".toByteArray(),
                        "app/src/main/MainActivity.kt" to "class MainActivity".toByteArray(),
                    ),
                ),
            )
            val inspection = ZipProjectProcessor.inspectAndStageFile(
                sourceZip = sampleZip,
                displayFileName = "cap.zip",
                stagingWorkDir = File(tempRoot, "stage"),
            )
            val repo = GitHubBuildRepository(
                context = context,
                preferences = prefs,
                storageManager = storage,
                historyRepository = history,
                baseUrl = "http://127.0.0.1:${apiServer.address.port}/",
            )
            val records = repo.startCloudBuild(
                inspection = inspection,
                config = BuildConfiguration(
                    projectId = "proj-cap",
                    outputFormat = OutputFormat.APK,
                    buildMode = BuildMode.DEBUG,
                    repoTargetMode = RepoTargetMode.CREATE_NEW_PUBLIC,
                    targetRepoName = "cap-app",
                ),
            ).toList()

            val finalRecord = records.last()
            assertEquals(BuildStage.FAILED, finalRecord.stage)
            assertEquals(2, finalRecord.retryCount)
            assertEquals(3, commitCounter.get()) // initial + 2 retries
            assertEquals(RepairKind.MISSING_GRADLE_WRAPPER, finalRecord.diagnostic?.autoRepairKind)
        } finally {
            apiServer.stop(0)
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun gitHubRepository_checksExistingWorkflowShaRetries502And409AndExtractsNestedAab() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = SecurePreferences(context)
        prefs.saveToken("local-wf-sha-credential")
        val storage = ApkStorageManager(context)
        val history = BuildHistoryRepository(context)
        val tempRoot = Files.createTempDirectory("gh_wf_sha_test").toFile()

        val aabBytes = createZipBytes(
            mapOf(
                "BundleConfig.pb" to ByteArray(320) { 3 },
                "base/manifest/AndroidManifest.xml" to ByteArray(140) { 4 },
                "META-INF/UPLOAD.RSA" to ByteArray(64) { 5 },
            ),
        )
        val nestedAabZip = createZipBytes(
            mapOf("src_project/app/build/outputs/bundle/release/app-release.aab" to aabBytes),
        )

        val getCount = AtomicInteger(0)
        val putCount = AtomicInteger(0)
        val putShas = mutableListOf<String>()

        val apiServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        apiServer.createContext("/user") { ex ->
            val ok = """{"login":"uzdev","name":"Uzbek Dev","public_repos":1,"html_url":"https://github.com/uzdev"}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/user/repos") { ex ->
            val ok = """{"id":92,"name":"aab-app","full_name":"uzdev/aab-app","private":false,"html_url":"https://github.com/uzdev/aab-app","default_branch":"main","owner":{"login":"uzdev"}}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(201, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/aab-app/git/ref/heads/main") { ex ->
            val ok = """{"ref":"refs/heads/main","object":{"sha":"base_aab","type":"commit"}}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/aab-app/git/commits/base_aab") { ex ->
            val ok = """{"sha":"base_aab","tree":{"sha":"tree_aab_base"}}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/aab-app/git/blobs") { ex ->
            val ok = """{"sha":"blob_${System.nanoTime()}"}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(201, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/aab-app/git/trees") { ex ->
            val ok = """{"sha":"tree_aab_1"}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(201, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/aab-app/git/commits") { ex ->
            val ok = """{"sha":"commit_aab_1"}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(201, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/aab-app/git/refs/heads/main") { ex ->
            val ok = """{"ref":"refs/heads/main","object":{"sha":"commit_aab_1","type":"commit"}}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/aab-app/contents/.github/workflows/android-build.yml") { ex ->
            if (ex.requestMethod.equals("GET", ignoreCase = true)) {
                val n = getCount.incrementAndGet()
                val sha = if (n == 1) "old_wf_sha" else "fresh_wf_sha"
                val ok = """{"sha":"$sha"}""".toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, ok.size.toLong())
                ex.responseBody.use { it.write(ok) }
            } else {
                val body = ex.requestBody.readAllBytes().toString(Charsets.UTF_8)
                synchronized(putShas) { putShas.add(body) }
                val attempt = putCount.incrementAndGet()
                when (attempt) {
                    1 -> {
                        val err = """{"message":"Bad Gateway"}""".toByteArray()
                        ex.sendResponseHeaders(502, err.size.toLong())
                        ex.responseBody.use { it.write(err) }
                    }
                    2 -> {
                        val err = """{"message":"does not match"}""".toByteArray()
                        ex.sendResponseHeaders(409, err.size.toLong())
                        ex.responseBody.use { it.write(err) }
                    }
                    else -> {
                        val ok = """{"content":{"sha":"new_wf_blob"},"commit":{"sha":"commit_wf_push"}}""".toByteArray()
                        ex.responseHeaders.add("Content-Type", "application/json")
                        ex.sendResponseHeaders(200, ok.size.toLong())
                        ex.responseBody.use { it.write(ok) }
                    }
                }
            }
        }
        apiServer.createContext("/repos/uzdev/aab-app/actions/runs") { ex ->
            val ok = """{"total_count":1,"workflow_runs":[{"id":9901,"name":"Cloud APK Builder","status":"completed","conclusion":"success","head_sha":"commit_wf_push","html_url":"https://github.com/uzdev/aab-app/actions/runs/9901","run_number":1}]}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/aab-app/actions/runs/9901/jobs") { ex ->
            val ok = """{"total_count":1,"jobs":[{"id":9902,"name":"build","status":"completed","conclusion":"success","steps":[{"name":"Upload Build Artifact","status":"completed","conclusion":"success","number":6}]}]}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/repos/uzdev/aab-app/actions/runs/9901/artifacts") { ex ->
            val dlUrl = "http://127.0.0.1:${apiServer.address.port}/dl-aab/tayyor-aab.zip"
            val ok = """{"total_count":1,"artifacts":[{"id":321,"name":"tayyor-aab","size_in_bytes":${nestedAabZip.size},"archive_download_url":"$dlUrl","expired":false}]}""".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, ok.size.toLong())
            ex.responseBody.use { it.write(ok) }
        }
        apiServer.createContext("/dl-aab/tayyor-aab.zip") { ex ->
            ex.responseHeaders.add("Content-Type", "application/zip")
            ex.sendResponseHeaders(200, nestedAabZip.size.toLong())
            ex.responseBody.use { it.write(nestedAabZip) }
        }
        apiServer.start()

        try {
            val sampleZip = File(tempRoot, "aab_proj.zip")
            sampleZip.writeBytes(
                createZipBytes(
                    mapOf(
                        "settings.gradle.kts" to "rootProject.name = \"AabApp\"\ninclude(\":app\")".toByteArray(),
                        "app/build.gradle.kts" to "plugins { id(\"com.android.application\") }\nandroid { compileSdk = 34 }".toByteArray(),
                        "app/src/main/MainActivity.kt" to "class MainActivity".toByteArray(),
                    ),
                ),
            )
            val inspection = ZipProjectProcessor.inspectAndStageFile(
                sourceZip = sampleZip,
                displayFileName = "aab_proj.zip",
                stagingWorkDir = File(tempRoot, "stage"),
            )
            val repo = GitHubBuildRepository(
                context = context,
                preferences = prefs,
                storageManager = storage,
                historyRepository = history,
                baseUrl = "http://127.0.0.1:${apiServer.address.port}/",
            )
            val records = repo.startCloudBuild(
                inspection = inspection,
                config = BuildConfiguration(
                    projectId = "proj-aab",
                    outputFormat = OutputFormat.AAB,
                    buildMode = BuildMode.DEBUG,
                    repoTargetMode = RepoTargetMode.CREATE_NEW_PUBLIC,
                    targetRepoName = "aab-app",
                ),
            ).toList()

            val finalRecord = records.last()
            assertEquals(BuildStage.READY, finalRecord.stage)
            assertEquals("commit_wf_push", finalRecord.headCommitSha)
            assertEquals(2, getCount.get())
            assertEquals(3, putCount.get())
            assertTrue(putShas.first().contains("old_wf_sha"))
            assertTrue(putShas.last().contains("fresh_wf_sha"))
            val artifact = requireNotNull(finalRecord.artifact)
            assertEquals(OutputFormat.AAB, artifact.format)
            assertTrue(artifact.fileName.endsWith("app-release.aab"))
            assertTrue(artifact.verifiedIntegrity)
            assertTrue(artifact.signatureVerified)
        } finally {
            apiServer.stop(0)
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun homeBuildViewModel_onZipPickedSyncsToProjectRepositoryAndProjectsViewModel() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val container = com.example.di.AppContainer(app)
        val tempRoot = Files.createTempDirectory("vm_sync_test").toFile()
        try {
            val zipFile = File(tempRoot, "SyncedDemo.zip")
            zipFile.writeBytes(
                createZipBytes(
                    mapOf(
                        "settings.gradle.kts" to "rootProject.name = \"SyncedDemo\"\ninclude(\":app\")".toByteArray(),
                        "app/build.gradle.kts" to "plugins { id(\"com.android.application\") }\nandroid { compileSdk = 34 }".toByteArray(),
                        "app/src/main/MainActivity.kt" to "class MainActivity".toByteArray(),
                    ),
                ),
            )
            val homeVm = HomeBuildViewModel(container)
            val projectsVm = ProjectsViewModel(container)

            homeVm.onZipPicked(android.net.Uri.fromFile(zipFile))

            val deadline = System.currentTimeMillis() + 15_000
            while (projectsVm.projects.value.none { it.name == "SyncedDemo" } && System.currentTimeMillis() < deadline) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                Thread.sleep(50)
            }
            org.robolectric.shadows.ShadowLooper.idleMainLooper()

            val imported = projectsVm.projects.value.firstOrNull { it.name == "SyncedDemo" }
            assertNotNull("Expected SyncedDemo to be synced to ProjectsViewModel.projects", imported)
            val mirrors = container.storageManager.loadImportedProjectMirrors()
            assertTrue(mirrors.any { it.id == imported!!.id })
            assertEquals(imported!!.id, projectsVm.uiState.value.selectedProjectId)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    private fun createZipBytes(entries: Map<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            entries.forEach { (name, bytes) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }
}

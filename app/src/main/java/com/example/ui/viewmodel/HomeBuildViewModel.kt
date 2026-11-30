package com.example.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.BundledFirebaseSummary
import com.example.data.remote.GitHubBranch
import com.example.data.remote.GitHubRepo
import com.example.data.zip.ZipProjectProcessor
import com.example.data.zip.ZipValidationException
import com.example.di.AppContainer
import com.example.domain.model.ArchiveInspectionSummary
import com.example.domain.model.BuildConfiguration
import com.example.domain.model.BuildDefaults
import com.example.domain.model.BuildMode
import com.example.domain.model.BuildRecord
import com.example.domain.model.BuildStage
import com.example.domain.model.CpuAbiOption
import com.example.domain.model.EcosystemType
import com.example.domain.model.ImportedProjectRecord
import com.example.domain.model.OutputFormat
import com.example.domain.model.ReleaseSigningSummary
import com.example.domain.model.RepoTargetMode
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class HomeUiState(
    val isInspectingZip: Boolean = false,
    val selectedZipUri: Uri? = null,
    val selectedProjectId: String? = null,
    val zipErrorMessage: String? = null,
    val inspection: ArchiveInspectionSummary? = null,
    val config: BuildConfiguration = BuildConfiguration(),
    val bundledFirebase: BundledFirebaseSummary? = null,
    val availablePublicRepos: List<GitHubRepo> = emptyList(),
    val availableBranches: List<GitHubBranch> = emptyList(),
    val isStartingBuild: Boolean = false,
    val activeBuildId: String? = null,
    val lastCompletedBuildId: String? = null,
)

class HomeBuildViewModel(private val container: AppContainer) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    val recentBuilds: StateFlow<List<BuildRecord>> = container.historyRepository.allBuildsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val savedProjects: StateFlow<List<ImportedProjectRecord>> = container.projectRepository.allProjectsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val signingSummary: StateFlow<ReleaseSigningSummary> = container.preferences.signingSummaryFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, ReleaseSigningSummary(isConfigured = false))

    val connectedLogin: StateFlow<String?> = container.preferences.connectedLoginFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val hasToken: StateFlow<Boolean> = MutableStateFlow(false).also { flow ->
        viewModelScope.launch {
            container.preferences.tokenFlow.collect { token ->
                flow.value = token.isNotBlank()
            }
        }
    }.asStateFlow()

    private var monitorJob: Job? = null
    private var lastSubmittedProject: ImportedProjectRecord? = null

    init {
        _uiState.update {
            it.copy(bundledFirebase = container.storageManager.getBundledFirebaseSummary())
        }
        viewModelScope.launch {
            val defaults: BuildDefaults = container.preferences.buildDefaultsFlow.first()
            _uiState.update { state ->
                state.copy(
                    config = state.config.copy(
                        outputFormat = defaults.defaultOutputFormat,
                        buildMode = defaults.defaultBuildMode,
                        selectedAbi = defaults.defaultAbi,
                        attachFirebaseAuto = defaults.defaultFirebaseAuto,
                    ),
                )
            }
            container.syncProjectMirrorsIfNeeded()
        }
        restoreActiveBuildIfAny()
    }

    private fun restoreActiveBuildIfAny() {
        viewModelScope.launch {
            val active = container.historyRepository.getLatestActiveBuild() ?: return@launch
            _uiState.update { it.copy(activeBuildId = active.id) }
            resumeBuildMonitoring(active.id)
        }
    }

    fun selectProject(project: ImportedProjectRecord) {
        viewModelScope.launch {
            val defaults = container.preferences.buildDefaultsFlow.first()
            val summary = project.inspection
            val slugBase = summary.detection.projectName
                .lowercase(Locale.ROOT)
                .replace(Regex("[^a-z0-9-]"), "-")
                .replace(Regex("-+"), "-")
                .trim('-')
                .ifBlank { "android-app" }
                .take(36)
            val stamp = SimpleDateFormat("MMdd-HHmm", Locale.US).format(Date())
            val supportsAab = summary.detection.ecosystem.supportsAab
            val targetFormat = if (!supportsAab && defaults.defaultOutputFormat == OutputFormat.AAB) {
                OutputFormat.APK
            } else {
                defaults.defaultOutputFormat
            }
            val useExisting = !project.linkedRepoFullName.isNullOrBlank()
            lastSubmittedProject = project
            container.setSelectedProjectId(project.id)
            _uiState.update { state ->
                state.copy(
                    selectedProjectId = project.id,
                    inspection = summary,
                    zipErrorMessage = null,
                    config = state.config.copy(
                        projectId = project.id,
                        selectedTargetRoot = summary.detection.projectRoot,
                        selectedFlavor = summary.detection.detectedFlavors.firstOrNull(),
                        outputFormat = targetFormat,
                        manualFrameworkOverride = null,
                        repoTargetMode = if (useExisting) RepoTargetMode.REUSE_EXISTING_PUBLIC else RepoTargetMode.CREATE_NEW_PUBLIC,
                        targetRepoName = "$slugBase-$stamp",
                        existingRepoFullName = project.linkedRepoFullName ?: state.config.existingRepoFullName,
                        branchName = project.preferredBranch.ifBlank { "main" },
                    ),
                )
            }
            if (useExisting) {
                loadPublicReposForSelection()
                project.linkedRepoFullName?.let { loadBranchesForRepo(it) }
            }
        }
    }

    fun onZipPicked(uri: Uri, preferredRoot: String? = null) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isInspectingZip = true,
                    selectedZipUri = uri,
                    zipErrorMessage = null,
                )
            }
            val projectId = UUID.randomUUID().toString().take(12)
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val stagingDir = container.storageManager.projectStagingDir(projectId)
                    val summary = ZipProjectProcessor.inspectAndStageUri(
                        context = container.application,
                        uri = uri,
                        stagingWorkDir = stagingDir,
                        preferredRoot = preferredRoot,
                    )
                    val now = System.currentTimeMillis()
                    val record = ImportedProjectRecord(
                        id = projectId,
                        name = summary.detection.projectName.ifBlank {
                            summary.sourceFileName.substringBeforeLast(".")
                        },
                        sourceFileName = summary.sourceFileName,
                        zipSha256 = summary.zipSha256,
                        stagingWorkDir = stagingDir.absolutePath,
                        inspection = summary,
                        importedAtEpochMs = now,
                        lastAnalyzedAtEpochMs = now,
                    )
                    container.storageManager.saveImportedProjectMirror(record)
                    container.projectRepository.saveProject(record)
                    record
                }
            }
            result.onSuccess { record ->
                _uiState.update { it.copy(isInspectingZip = false) }
                selectProject(record)
            }.onFailure { err ->
                container.storageManager.deleteProjectStaging(projectId)
                val msg = when (err) {
                    is ZipValidationException -> err.message
                    else -> err.message ?: "ZIP arxivni tekshirib bo'lmadi."
                }
                _uiState.update {
                    it.copy(
                        isInspectingZip = false,
                        zipErrorMessage = msg,
                    )
                }
            }
        }
    }

    fun onSelectTargetRoot(rootPath: String) {
        val currentProjectId = _uiState.value.selectedProjectId
        val currentInspection = _uiState.value.inspection
        if (currentProjectId != null && currentInspection != null) {
            val stagedZip = File(currentInspection.stagedZipPath)
            if (stagedZip.exists()) {
                viewModelScope.launch {
                    _uiState.update { it.copy(isInspectingZip = true) }
                    val reanalyzed = withContext(Dispatchers.IO) {
                        runCatching {
                            val updatedInspection = ZipProjectProcessor.reanalyzeStagedArchive(
                                stagedZipFile = stagedZip,
                                sourceFileName = currentInspection.sourceFileName,
                                preferredRoot = rootPath,
                            )
                            val existing = container.projectRepository.getProject(currentProjectId)
                            if (existing != null) {
                                val next = existing.copy(
                                    name = updatedInspection.detection.projectName.ifBlank { existing.name },
                                    inspection = updatedInspection,
                                    lastAnalyzedAtEpochMs = System.currentTimeMillis(),
                                )
                                container.storageManager.saveImportedProjectMirror(next)
                                container.projectRepository.saveProject(next)
                            }
                            updatedInspection
                        }
                    }
                    reanalyzed.onSuccess { updated ->
                        _uiState.update { state ->
                            state.copy(
                                isInspectingZip = false,
                                inspection = updated,
                                config = state.config.copy(
                                    selectedTargetRoot = updated.detection.projectRoot,
                                    selectedFlavor = updated.detection.detectedFlavors.firstOrNull(),
                                    manualFrameworkOverride = null,
                                ),
                            )
                        }
                    }.onFailure {
                        _uiState.update { it.copy(isInspectingZip = false) }
                    }
                }
                return
            }
        }
        val uri = _uiState.value.selectedZipUri ?: return
        onZipPicked(uri, preferredRoot = rootPath)
    }

    fun onOutputFormatChanged(format: OutputFormat) {
        _uiState.update { it.copy(config = it.config.copy(outputFormat = format)) }
    }

    fun onBuildModeChanged(mode: BuildMode) {
        val hasSigning = signingSummary.value.isConfigured
        _uiState.update {
            it.copy(
                config = it.config.copy(
                    buildMode = mode,
                    useReleaseSigning = if (mode == BuildMode.RELEASE) hasSigning else false,
                ),
            )
        }
    }

    fun onFlavorChanged(flavor: String?) {
        _uiState.update { it.copy(config = it.config.copy(selectedFlavor = flavor)) }
    }

    fun onAbiChanged(abi: CpuAbiOption) {
        _uiState.update { it.copy(config = it.config.copy(selectedAbi = abi)) }
    }

    fun onManualFrameworkChanged(ecosystem: EcosystemType?) {
        _uiState.update { state ->
            val nextFormat = if (ecosystem != null && !ecosystem.supportsAab && state.config.outputFormat == OutputFormat.AAB) {
                OutputFormat.APK
            } else {
                state.config.outputFormat
            }
            state.copy(
                config = state.config.copy(
                    manualFrameworkOverride = ecosystem,
                    outputFormat = nextFormat,
                ),
            )
        }
    }

    fun onCustomArgsChanged(args: String) {
        _uiState.update { it.copy(config = it.config.copy(customBuildArgs = args)) }
    }

    fun onFirebaseAutoToggled(enabled: Boolean) {
        _uiState.update { it.copy(config = it.config.copy(attachFirebaseAuto = enabled)) }
    }

    fun onReleaseSigningToggled(enabled: Boolean) {
        _uiState.update { it.copy(config = it.config.copy(useReleaseSigning = enabled)) }
    }

    fun onRepoTargetModeChanged(mode: RepoTargetMode) {
        _uiState.update { it.copy(config = it.config.copy(repoTargetMode = mode)) }
        if (mode == RepoTargetMode.REUSE_EXISTING_PUBLIC) {
            loadPublicReposForSelection()
        }
    }

    fun onTargetRepoNameChanged(name: String) {
        _uiState.update { it.copy(config = it.config.copy(targetRepoName = name)) }
    }

    fun onBranchNameChanged(branch: String) {
        _uiState.update { it.copy(config = it.config.copy(branchName = branch)) }
    }

    fun onExistingRepoSelected(fullName: String) {
        _uiState.update { it.copy(config = it.config.copy(existingRepoFullName = fullName)) }
        loadBranchesForRepo(fullName)
    }

    fun loadPublicReposForSelection() {
        viewModelScope.launch {
            container.gitHubRepository.fetchRepositories().onSuccess { repos ->
                val publicOnly = repos.filter { !it.isPrivate }
                val currentSelected = _uiState.value.config.existingRepoFullName ?: publicOnly.firstOrNull()?.fullName
                _uiState.update { state ->
                    state.copy(
                        availablePublicRepos = publicOnly,
                        config = if (state.config.existingRepoFullName == null && publicOnly.isNotEmpty()) {
                            state.config.copy(existingRepoFullName = publicOnly.first().fullName)
                        } else {
                            state.config
                        },
                    )
                }
                if (!currentSelected.isNullOrBlank()) {
                    loadBranchesForRepo(currentSelected)
                }
            }
        }
    }

    fun loadBranchesForRepo(fullName: String) {
        val owner = fullName.substringBefore("/", "")
        val repo = fullName.substringAfter("/", "")
        if (owner.isBlank() || repo.isBlank()) return
        viewModelScope.launch {
            container.gitHubRepository.fetchBranches(owner, repo).onSuccess { branches ->
                _uiState.update { state ->
                    val currentBranch = state.config.branchName
                    val nextBranch = if (branches.any { it.name == currentBranch } || branches.isEmpty()) {
                        currentBranch
                    } else {
                        branches.first().name
                    }
                    state.copy(
                        availableBranches = branches,
                        config = state.config.copy(branchName = nextBranch),
                    )
                }
            }
        }
    }

    fun startBuild(onNavigateToBuild: (String) -> Unit) {
        val state = _uiState.value
        val inspection = state.inspection
        if (inspection == null) {
            container.emitMessage("Avval Loyihalar bo'limidan ZIP loyihani import qiling yoki tanlang.")
            return
        }
        val effectiveEco = state.config.manualFrameworkOverride ?: inspection.detection.ecosystem
        if (effectiveEco == EcosystemType.UNSUPPORTED || (!inspection.detection.isSupported && state.config.manualFrameworkOverride == null)) {
            container.emitMessage(inspection.detection.blockingReason ?: "Loyiha turi qo'llab-quvvatlanmaydi.")
            return
        }

        val submitConfig = state.config.copy(projectId = state.selectedProjectId ?: state.config.projectId)

        monitorJob?.cancel()
        monitorJob = viewModelScope.launch {
            _uiState.update { it.copy(isStartingBuild = true) }
            var navigated = false
            container.gitHubRepository.startCloudBuild(inspection, submitConfig).collect { record ->
                _uiState.update {
                    it.copy(
                        isStartingBuild = false,
                        activeBuildId = record.id,
                        lastCompletedBuildId = if (record.stage == BuildStage.READY) record.id else it.lastCompletedBuildId,
                    )
                }
                val pid = record.projectId
                if (!pid.isNullOrBlank()) {
                    val proj = container.projectRepository.getProject(pid)
                    if (proj != null && (proj.lastBuildId != record.id || (record.repoFullName.isNotBlank() && proj.linkedRepoFullName != record.repoFullName))) {
                        val updatedProj = proj.copy(
                            lastBuildId = record.id,
                            linkedRepoFullName = record.repoFullName.ifBlank { proj.linkedRepoFullName },
                            preferredBranch = record.targetBranch.ifBlank { proj.preferredBranch },
                        )
                        container.storageManager.saveImportedProjectMirror(updatedProj)
                        container.projectRepository.saveProject(updatedProj)
                    }
                }
                if (!navigated) {
                    navigated = true
                    onNavigateToBuild(record.id)
                }
                if (record.stage == BuildStage.READY) {
                    container.emitMessage("${record.outputFormat.extension.uppercase(Locale.ROOT)} tayyor va tekshirildi!")
                }
            }
        }
    }

    fun resumeBuildMonitoring(buildId: String) {
        monitorJob?.cancel()
        monitorJob = viewModelScope.launch {
            container.gitHubRepository.resumeMonitoring(buildId).collect { record ->
                _uiState.update {
                    it.copy(
                        activeBuildId = record.id,
                        lastCompletedBuildId = if (record.stage == BuildStage.READY) record.id else it.lastCompletedBuildId,
                    )
                }
            }
        }
    }

    fun refreshBuildStatus(buildId: String) {
        viewModelScope.launch {
            container.gitHubRepository.refreshSingleBuildSnapshot(buildId)
                .onSuccess { updated ->
                    container.emitMessage("Holat yangilandi: ${updated.statusTitle}")
                }
                .onFailure { err ->
                    container.emitMessage(err.message ?: "Holatni yangilab bo'lmadi.")
                }
        }
    }

    fun cancelBuild(record: BuildRecord) {
        viewModelScope.launch {
            container.gitHubRepository.cancelWorkflowRun(record)
                .onSuccess {
                    monitorJob?.cancel()
                    container.emitMessage("Build bekor qilindi.")
                }
                .onFailure { err ->
                    container.emitMessage(err.message ?: "Bekor qilishda xatolik.")
                }
        }
    }

    fun retryLastBuild(onNavigateToBuild: (String) -> Unit) {
        val state = _uiState.value
        if (state.inspection != null) {
            startBuild(onNavigateToBuild)
        } else if (lastSubmittedProject != null) {
            selectProject(lastSubmittedProject!!)
            startBuild(onNavigateToBuild)
        } else {
            container.emitMessage("Qayta urinish uchun loyihani tanlang.")
        }
    }

    fun observeBuild(buildId: String) = container.historyRepository.observeBuild(buildId)
}

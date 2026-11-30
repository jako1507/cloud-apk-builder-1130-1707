package com.example.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.remote.GitHubBranch
import com.example.data.remote.GitHubRepo
import com.example.data.zip.ZipProjectProcessor
import com.example.data.zip.ZipValidationException
import com.example.di.AppContainer
import com.example.domain.model.ImportedProjectRecord
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ProjectsUiState(
    val isImporting: Boolean = false,
    val reanalyzingProjectId: String? = null,
    val selectedProjectId: String? = null,
    val importError: String? = null,
    val availablePublicRepos: List<GitHubRepo> = emptyList(),
    val branchesByRepo: Map<String, List<GitHubBranch>> = emptyMap(),
)

class ProjectsViewModel(private val container: AppContainer) : ViewModel() {

    private val _uiState = MutableStateFlow(ProjectsUiState())
    val uiState: StateFlow<ProjectsUiState> = _uiState.asStateFlow()

    val projects: StateFlow<List<ImportedProjectRecord>> = container.projectRepository.allProjectsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    init {
        viewModelScope.launch {
            container.syncProjectMirrorsIfNeeded()
        }
        viewModelScope.launch {
            container.syncedSelectedProjectId.collect { syncedId ->
                if (syncedId != null && syncedId != _uiState.value.selectedProjectId) {
                    _uiState.update { it.copy(selectedProjectId = syncedId) }
                }
            }
        }
    }

    fun selectProject(projectId: String?) {
        container.setSelectedProjectId(projectId)
        _uiState.update { it.copy(selectedProjectId = projectId) }
    }

    fun importZipProject(uri: Uri, onImported: ((ImportedProjectRecord) -> Unit)? = null) {
        viewModelScope.launch {
            _uiState.update { it.copy(isImporting = true, importError = null) }
            val projectId = UUID.randomUUID().toString().take(12)
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val stagingDir = container.storageManager.projectStagingDir(projectId)
                    val summary = ZipProjectProcessor.inspectAndStageUri(
                        context = container.application,
                        uri = uri,
                        stagingWorkDir = stagingDir,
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
                container.setSelectedProjectId(record.id)
                _uiState.update {
                    it.copy(
                        isImporting = false,
                        selectedProjectId = record.id,
                        importError = null,
                    )
                }
                container.emitMessage("Loyiha import qilindi va tahlil tugadi: ${record.name}")
                onImported?.invoke(record)
            }.onFailure { err ->
                container.storageManager.deleteProjectStaging(projectId)
                val msg = when (err) {
                    is ZipValidationException -> err.message
                    else -> err.message ?: "ZIP loyihani import qilib bo'lmadi."
                }
                _uiState.update {
                    it.copy(isImporting = false, importError = msg)
                }
            }
        }
    }

    fun reanalyzeProject(project: ImportedProjectRecord, preferredRoot: String? = null) {
        viewModelScope.launch {
            _uiState.update { it.copy(reanalyzingProjectId = project.id, importError = null) }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val stagedZip = File(project.inspection.stagedZipPath)
                    if (!stagedZip.exists()) {
                        throw IllegalStateException("Loyiha arxivi topilmadi. Iltimos, ZIP faylni qayta import qiling.")
                    }
                    val updatedInspection = ZipProjectProcessor.reanalyzeStagedArchive(
                        stagedZipFile = stagedZip,
                        sourceFileName = project.sourceFileName,
                        preferredRoot = preferredRoot ?: project.inspection.detection.projectRoot,
                    )
                    val updated = project.copy(
                        name = updatedInspection.detection.projectName.ifBlank { project.name },
                        inspection = updatedInspection,
                        lastAnalyzedAtEpochMs = System.currentTimeMillis(),
                    )
                    container.storageManager.saveImportedProjectMirror(updated)
                    container.projectRepository.saveProject(updated)
                    updated
                }
            }
            result.onSuccess { updated ->
                _uiState.update { it.copy(reanalyzingProjectId = null) }
                container.emitMessage("Qayta tahlil yakunlandi: ${updated.inspection.detection.ecosystem.badge}")
            }.onFailure { err ->
                _uiState.update { it.copy(reanalyzingProjectId = null) }
                container.emitMessage(err.message ?: "Qayta tahlil qilib bo'lmadi.")
            }
        }
    }

    fun linkRepository(project: ImportedProjectRecord, repoFullName: String?, branch: String) {
        viewModelScope.launch {
            val updated = project.copy(
                linkedRepoFullName = repoFullName?.takeIf { it.isNotBlank() },
                preferredBranch = branch.trim().ifBlank { "main" },
            )
            container.storageManager.saveImportedProjectMirror(updated)
            container.projectRepository.saveProject(updated)
            container.emitMessage("Repozitoriy bog'lanishi saqlandi.")
        }
    }

    fun loadPublicReposAndBranches() {
        viewModelScope.launch {
            container.gitHubRepository.fetchRepositories().onSuccess { repos ->
                val publicOnly = repos.filter { !it.isPrivate }
                _uiState.update { it.copy(availablePublicRepos = publicOnly) }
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
                    state.copy(branchesByRepo = state.branchesByRepo + (fullName to branches))
                }
            }
        }
    }

    fun deleteProject(projectId: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                container.storageManager.deleteProjectStaging(projectId)
            }
            container.projectRepository.deleteProject(projectId)
            _uiState.update { state ->
                state.copy(
                    selectedProjectId = if (state.selectedProjectId == projectId) null else state.selectedProjectId,
                )
            }
            container.emitMessage("Loyiha o'chirildi.")
        }
    }
}

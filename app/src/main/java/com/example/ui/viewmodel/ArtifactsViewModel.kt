package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.di.AppContainer
import com.example.domain.model.BuildRecord
import com.example.domain.model.BuildStage
import com.example.domain.model.OutputFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ArtifactsUiState(
    val selectedFormat: OutputFormat? = null,
    val buildsWithArtifacts: List<BuildRecord> = emptyList(),
    val redownloadingBuildId: String? = null,
)

class ArtifactsViewModel(private val container: AppContainer) : ViewModel() {

    private val formatFilterFlow = MutableStateFlow<OutputFormat?>(null)
    private val redownloadingIdFlow = MutableStateFlow<String?>(null)

    val uiState: StateFlow<ArtifactsUiState> = combine(
        container.historyRepository.allBuildsFlow,
        formatFilterFlow,
        redownloadingIdFlow,
    ) { builds, formatFilter, redownloadingId ->
        val eligible = builds.filter { rec ->
            rec.artifact != null || (rec.stage == BuildStage.READY && rec.workflowRunId != null)
        }.filter { rec ->
            formatFilter == null || rec.outputFormat == formatFilter
        }
        ArtifactsUiState(
            selectedFormat = formatFilter,
            buildsWithArtifacts = eligible,
            redownloadingBuildId = redownloadingId,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ArtifactsUiState())

    fun setFormatFilter(format: OutputFormat?) {
        formatFilterFlow.value = format
    }

    fun redownloadArtifact(record: BuildRecord) {
        viewModelScope.launch {
            redownloadingIdFlow.value = record.id
            container.gitHubRepository.redownloadAndVerifyBuildArtifact(record)
                .onSuccess {
                    container.emitMessage("Artifact qayta yuklandi, tekshirildi va Downloads'ga saqlandi.")
                }
                .onFailure { err ->
                    container.emitMessage(err.message ?: "Artifactni qayta yuklab bo'lmadi.")
                }
            redownloadingIdFlow.value = null
        }
    }

    fun deleteLocalArtifact(record: BuildRecord) {
        val path = record.artifact?.filePath ?: return
        viewModelScope.launch {
            val deleted = withContext(Dispatchers.IO) {
                container.storageManager.deleteLocalArtifactFile(path)
            }
            if (deleted) {
                container.emitMessage("Ichki xotiradagi artifact fayli o'chirildi.")
            } else {
                container.emitMessage("Fayl allaqachon o'chirilgan yoki topilmadi.")
            }
        }
    }
}

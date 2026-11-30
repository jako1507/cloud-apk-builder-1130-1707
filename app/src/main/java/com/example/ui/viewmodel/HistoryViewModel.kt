package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.di.AppContainer
import com.example.domain.model.BuildRecord
import com.example.domain.model.BuildStage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class HistoryFilter(val labelUz: String) {
    ALL("Barchasi"),
    READY("Tayyor"),
    FAILED("Xatoliklar"),
    ACTIVE("Jarayonda"),
}

data class HistoryUiState(
    val filter: HistoryFilter = HistoryFilter.ALL,
    val builds: List<BuildRecord> = emptyList(),
)

class HistoryViewModel(private val container: AppContainer) : ViewModel() {

    private val filterFlow = MutableStateFlow(HistoryFilter.ALL)

    val uiState: StateFlow<HistoryUiState> = combine(
        container.historyRepository.allBuildsFlow,
        filterFlow,
    ) { all, filter ->
        val filtered = when (filter) {
            HistoryFilter.ALL -> all
            HistoryFilter.READY -> all.filter { it.stage == BuildStage.READY }
            HistoryFilter.FAILED -> all.filter { it.stage == BuildStage.FAILED }
            HistoryFilter.ACTIVE -> all.filter {
                it.stage in setOf(BuildStage.PREPARING, BuildStage.QUEUED, BuildStage.BUILDING, BuildStage.DOWNLOADING)
            }
        }
        HistoryUiState(filter = filter, builds = filtered)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = HistoryUiState(),
    )

    fun setFilter(filter: HistoryFilter) {
        filterFlow.value = filter
    }

    fun deleteBuildRecord(id: String) {
        viewModelScope.launch {
            container.historyRepository.deleteBuild(id)
            container.emitMessage("Build yozuvi tarixdan o'chirildi.")
        }
    }
}

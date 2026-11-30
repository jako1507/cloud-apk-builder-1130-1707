package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.remote.GitHubRepo
import com.example.data.remote.WorkflowRun
import com.example.di.AppContainer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface ReposListState {
    data object Idle : ReposListState
    data object Loading : ReposListState
    data class Success(val repos: List<GitHubRepo>) : ReposListState
    data class Error(val message: String) : ReposListState
}

data class RepositoriesUiState(
    val listState: ReposListState = ReposListState.Idle,
    val searchQuery: String = "",
    val onlyCloudBuilderRepos: Boolean = false,
    val deletingRepoFullName: String? = null,
    val latestRunsByRepo: Map<String, WorkflowRun?> = emptyMap(),
    val checkingWorkflowRepo: String? = null,
)

class RepositoriesViewModel(private val container: AppContainer) : ViewModel() {

    private val _uiState = MutableStateFlow(RepositoriesUiState())
    val uiState: StateFlow<RepositoriesUiState> = _uiState.asStateFlow()

    val hasToken: StateFlow<Boolean> = MutableStateFlow(false).also { flow ->
        viewModelScope.launch {
            container.preferences.tokenFlow.collect { flow.value = it.isNotBlank() }
        }
    }.asStateFlow()

    fun loadRepositories() {
        viewModelScope.launch {
            _uiState.update { it.copy(listState = ReposListState.Loading) }
            container.gitHubRepository.fetchRepositories()
                .onSuccess { repos ->
                    val publicOnly = repos.filter { !it.isPrivate }
                    _uiState.update { it.copy(listState = ReposListState.Success(publicOnly)) }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(listState = ReposListState.Error(err.message ?: "Repozitoriylarni yuklab bo'lmadi."))
                    }
                }
        }
    }

    fun onSearchChanged(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun onToggleCloudFilter(onlyCloudBuilder: Boolean) {
        _uiState.update { it.copy(onlyCloudBuilderRepos = onlyCloudBuilder) }
    }

    fun checkLatestWorkflow(repo: GitHubRepo) {
        val owner = repo.owner?.login ?: repo.fullName.substringBefore("/", "")
        if (owner.isBlank()) return
        viewModelScope.launch {
            _uiState.update { it.copy(checkingWorkflowRepo = repo.fullName) }
            container.gitHubRepository.fetchLatestWorkflowForRepo(owner, repo.name)
                .onSuccess { run ->
                    _uiState.update { state ->
                        state.copy(
                            checkingWorkflowRepo = null,
                            latestRunsByRepo = state.latestRunsByRepo + (repo.fullName to run),
                        )
                    }
                    if (run == null) {
                        container.emitMessage("${repo.name} da workflow run topilmadi.")
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(checkingWorkflowRepo = null) }
                    container.emitMessage(err.message ?: "Workflow holatini olib bo'lmadi.")
                }
        }
    }

    fun deleteRepository(repo: GitHubRepo) {
        val owner = repo.owner?.login ?: repo.fullName.substringBefore("/", "")
        if (owner.isBlank()) {
            container.emitMessage("Repozitoriy egasi aniqlanmadi.")
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(deletingRepoFullName = repo.fullName) }
            container.gitHubRepository.deleteRepository(owner, repo.name)
                .onSuccess {
                    _uiState.update { state ->
                        val updatedList = (state.listState as? ReposListState.Success)
                            ?.repos
                            ?.filterNot { it.id == repo.id }
                        state.copy(
                            listState = updatedList?.let { ReposListState.Success(it) } ?: state.listState,
                            deletingRepoFullName = null,
                        )
                    }
                    container.emitMessage("'${repo.name}' GitHub'dan butunlay o'chirildi.")
                }
                .onFailure { err ->
                    _uiState.update { it.copy(deletingRepoFullName = null) }
                    container.emitMessage(err.message ?: "Repozitoriyni o'chirishda xatolik.")
                }
        }
    }
}

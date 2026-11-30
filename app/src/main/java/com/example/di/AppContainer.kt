package com.example.di

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.example.data.local.ApkStorageManager
import com.example.data.local.BuildHistoryRepository
import com.example.data.local.ProjectRepository
import com.example.data.local.SecurePreferences
import com.example.data.repository.GitHubBuildRepository
import com.example.ui.viewmodel.ArtifactsViewModel
import com.example.ui.viewmodel.HistoryViewModel
import com.example.ui.viewmodel.HomeBuildViewModel
import com.example.ui.viewmodel.ProjectsViewModel
import com.example.ui.viewmodel.RepositoriesViewModel
import com.example.ui.viewmodel.SettingsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class AppContainer(val application: Application) {
    val preferences = SecurePreferences(application)
    val storageManager = ApkStorageManager(application)
    val historyRepository = BuildHistoryRepository(application)
    val projectRepository = ProjectRepository(application)
    val gitHubRepository = GitHubBuildRepository(
        context = application,
        preferences = preferences,
        storageManager = storageManager,
        historyRepository = historyRepository,
    )

    private val mirrorSyncMutex = Mutex()

    private val _syncedSelectedProjectId = MutableStateFlow<String?>(null)
    val syncedSelectedProjectId: StateFlow<String?> = _syncedSelectedProjectId.asStateFlow()

    fun setSelectedProjectId(projectId: String?) {
        _syncedSelectedProjectId.value = projectId
    }

    suspend fun syncProjectMirrorsIfNeeded() {
        mirrorSyncMutex.withLock {
            val mirrors = withContext(Dispatchers.IO) {
                storageManager.loadImportedProjectMirrors()
            }
            for (mirror in mirrors) {
                val existing = projectRepository.getProject(mirror.id)
                if (existing == null || mirror.lastAnalyzedAtEpochMs > existing.lastAnalyzedAtEpochMs) {
                    projectRepository.saveProject(mirror)
                }
            }
        }
    }

    private val _snackbarEvents = MutableSharedFlow<String>(extraBufferCapacity = 12)
    val snackbarEvents = _snackbarEvents.asSharedFlow()

    fun emitMessage(message: String) {
        _snackbarEvents.tryEmit(message)
    }

    val viewModelFactory: ViewModelProvider.Factory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return when (modelClass) {
                HomeBuildViewModel::class.java -> HomeBuildViewModel(this@AppContainer) as T
                ProjectsViewModel::class.java -> ProjectsViewModel(this@AppContainer) as T
                ArtifactsViewModel::class.java -> ArtifactsViewModel(this@AppContainer) as T
                HistoryViewModel::class.java -> HistoryViewModel(this@AppContainer) as T
                RepositoriesViewModel::class.java -> RepositoriesViewModel(this@AppContainer) as T
                SettingsViewModel::class.java -> SettingsViewModel(this@AppContainer) as T
                else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
            }
        }
    }

    companion object {
        @Volatile
        private var instance: AppContainer? = null

        fun getInstance(application: Application): AppContainer {
            return instance ?: synchronized(this) {
                instance ?: AppContainer(application).also { instance = it }
            }
        }
    }
}

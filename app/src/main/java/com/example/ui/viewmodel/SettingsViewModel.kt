package com.example.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.crypto.UploadKeystoreGenerator
import com.example.data.local.ImportedKeystoreData
import com.example.data.repository.TokenVerificationResult
import com.example.di.AppContainer
import com.example.domain.model.BuildDefaults
import com.example.domain.model.BuildMode
import com.example.domain.model.CpuAbiOption
import com.example.domain.model.OutputFormat
import com.example.domain.model.ReleaseSigningSummary
import com.example.domain.model.StorageStats
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface VerificationState {
    data object Idle : VerificationState
    data object Checking : VerificationState
    data class Verified(val result: TokenVerificationResult) : VerificationState
    data class Failed(val message: String) : VerificationState
}

data class SettingsUiState(
    val tokenInput: String = "",
    val verificationState: VerificationState = VerificationState.Idle,
    val pendingKeystore: ImportedKeystoreData? = null,
    val storePasswordInput: String = "",
    val keyAliasInput: String = "",
    val keyPasswordInput: String = "",
    val isSavingSigning: Boolean = false,
    val isGeneratingKeystore: Boolean = false,
    val lastGeneratedCertSha256: String? = null,
    val storageStats: StorageStats = StorageStats(0L, 0L, 0),
    val isHardwareKeystoreReady: Boolean = true,
)

class SettingsViewModel(private val container: AppContainer) : ViewModel() {

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    val themeMode: StateFlow<ThemeMode> = container.preferences.themeModeFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ThemeMode.SYSTEM)

    val signingSummary: StateFlow<ReleaseSigningSummary> = container.preferences.signingSummaryFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ReleaseSigningSummary(isConfigured = false))

    val buildDefaults: StateFlow<BuildDefaults> = container.preferences.buildDefaultsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), BuildDefaults())

    val connectedLogin: StateFlow<String?> = container.preferences.connectedLoginFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    init {
        viewModelScope.launch {
            val savedToken = container.preferences.tokenFlow.first()
            if (savedToken.isNotBlank()) {
                _uiState.update { it.copy(tokenInput = savedToken) }
            }
            refreshStorageAndSecurity()
        }
    }

    fun refreshStorageAndSecurity() {
        viewModelScope.launch {
            val stats = withContext(Dispatchers.IO) { container.storageManager.computeStorageStats() }
            val hwReady = withContext(Dispatchers.IO) { container.preferences.isHardwareKeystoreAvailable() }
            _uiState.update {
                it.copy(
                    storageStats = stats,
                    isHardwareKeystoreReady = hwReady,
                )
            }
        }
    }

    fun onTokenChanged(value: String) {
        _uiState.update {
            it.copy(
                tokenInput = value,
                verificationState = if (it.verificationState is VerificationState.Failed) {
                    VerificationState.Idle
                } else {
                    it.verificationState
                },
            )
        }
    }

    fun saveToken() {
        val token = _uiState.value.tokenInput.trim()
        viewModelScope.launch {
            container.preferences.saveToken(token)
            if (token.isEmpty()) {
                _uiState.update { it.copy(verificationState = VerificationState.Idle) }
                container.emitMessage("GitHub token o'chirildi.")
            } else {
                container.emitMessage("Token shifrlangan xotiraga saqlandi.")
            }
        }
    }

    fun verifyConnection() {
        val token = _uiState.value.tokenInput.trim()
        if (token.isEmpty()) {
            _uiState.update {
                it.copy(verificationState = VerificationState.Failed("Iltimos, avval GitHub PAT tokenni kiriting."))
            }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(verificationState = VerificationState.Checking) }
            container.gitHubRepository.verifyToken(token)
                .onSuccess { result ->
                    _uiState.update { it.copy(verificationState = VerificationState.Verified(result)) }
                    container.emitMessage("Ulanish tasdiqlandi: @${result.user.login}")
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            verificationState = VerificationState.Failed(
                                err.message ?: "Tokenni tekshirishda xatolik yuz berdi.",
                            ),
                        )
                    }
                }
        }
    }

    fun disconnectGitHub() {
        viewModelScope.launch {
            container.preferences.disconnectGitHub()
            _uiState.update {
                it.copy(
                    tokenInput = "",
                    verificationState = VerificationState.Idle,
                )
            }
            container.emitMessage("GitHub akkaunti xavfsiz uzildi va token o'chirildi.")
        }
    }

    fun onKeystoreFilePicked(uri: Uri) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching { container.storageManager.importKeystoreFromUri(uri) }
            }
            res.onSuccess { ks ->
                _uiState.update { it.copy(pendingKeystore = ks) }
                container.emitMessage("Keystore tanlandi: ${ks.fileName}")
            }.onFailure { err ->
                container.emitMessage(err.message ?: "Keystore faylini o'qib bo'lmadi.")
            }
        }
    }

    fun onStorePasswordChanged(value: String) {
        _uiState.update { it.copy(storePasswordInput = value) }
    }

    fun onKeyAliasChanged(value: String) {
        _uiState.update { it.copy(keyAliasInput = value) }
    }

    fun onKeyPasswordChanged(value: String) {
        _uiState.update { it.copy(keyPasswordInput = value) }
    }

    fun saveSigningConfig() {
        val s = _uiState.value
        val ks = s.pendingKeystore
        if (ks == null) {
            container.emitMessage("Avval .jks yoki .keystore faylini tanlang.")
            return
        }
        if (s.storePasswordInput.isEmpty() || s.keyAliasInput.isBlank() || s.keyPasswordInput.isEmpty()) {
            container.emitMessage("Store paroli, Key Alias va Key parolini to'liq kiriting.")
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isSavingSigning = true) }
            runCatching {
                container.preferences.saveReleaseSigningConfig(
                    keystoreBytes = ks.bytes,
                    keystoreFileName = ks.fileName,
                    storePassword = s.storePasswordInput,
                    keyAlias = s.keyAliasInput,
                    keyPassword = s.keyPasswordInput,
                )
            }.onSuccess {
                _uiState.update {
                    it.copy(
                        isSavingSigning = false,
                        pendingKeystore = null,
                        storePasswordInput = "",
                        keyAliasInput = "",
                        keyPasswordInput = "",
                    )
                }
                container.emitMessage("Release Keystore xavfsiz shifrlab saqlandi.")
            }.onFailure { err ->
                _uiState.update { it.copy(isSavingSigning = false) }
                container.emitMessage(err.message ?: "Keystore saqlashda xatolik.")
            }
        }
    }

    fun generateUploadKeystore(
        keyAlias: String,
        storePassword: String,
        keyPassword: String,
        commonName: String,
    ) {
        if (keyAlias.isBlank() || storePassword.length < 6 || keyPassword.length < 6) {
            container.emitMessage("Key Alias kiritilishi va parollar kamida 6 belgidan iborat bo'lishi kerak.")
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isGeneratingKeystore = true) }
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val generated = UploadKeystoreGenerator.generatePkcs12UploadKeystore(
                        keyAlias = keyAlias.trim(),
                        storePassword = storePassword,
                        keyPassword = keyPassword,
                        commonName = commonName.trim().ifBlank { "Cloud APK Builder" },
                    )
                    container.preferences.saveReleaseSigningConfig(
                        keystoreBytes = generated.keystoreBytes,
                        keystoreFileName = generated.fileName,
                        storePassword = storePassword,
                        keyAlias = generated.keyAlias,
                        keyPassword = keyPassword,
                    )
                    generated
                }
            }
            res.onSuccess { gen ->
                _uiState.update {
                    it.copy(
                        isGeneratingKeystore = false,
                        lastGeneratedCertSha256 = gen.certificateSha256,
                    )
                }
                container.emitMessage("Yangi Upload Keystore (${gen.fileName}) yaratildi va xavfsiz shifrlab saqlandi.")
            }.onFailure { err ->
                _uiState.update { it.copy(isGeneratingKeystore = false) }
                container.emitMessage(err.message ?: "Keystore yaratishda xatolik yuz berdi.")
            }
        }
    }

    fun clearSigningConfig() {
        viewModelScope.launch {
            container.preferences.clearReleaseSigningConfig()
            _uiState.update { it.copy(lastGeneratedCertSha256 = null) }
            container.emitMessage("Release Keystore konfiguratsiyasi o'chirildi.")
        }
    }

    fun updateDefaults(
        outputFormat: OutputFormat = buildDefaults.value.defaultOutputFormat,
        buildMode: BuildMode = buildDefaults.value.defaultBuildMode,
        abi: CpuAbiOption = buildDefaults.value.defaultAbi,
        firebaseAuto: Boolean = buildDefaults.value.defaultFirebaseAuto,
    ) {
        viewModelScope.launch {
            container.preferences.saveBuildDefaults(
                BuildDefaults(
                    defaultOutputFormat = outputFormat,
                    defaultBuildMode = buildMode,
                    defaultAbi = abi,
                    defaultFirebaseAuto = firebaseAuto,
                ),
            )
            container.emitMessage("Standart build sozlamalari saqlandi.")
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            container.preferences.saveThemeMode(mode)
        }
    }

    fun clearTempCache() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { container.storageManager.clearTemporaryCache() }
            refreshStorageAndSecurity()
            container.emitMessage("Vaqtinchalik kesh tozalandi.")
        }
    }

    fun clearLocalArtifacts() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { container.storageManager.clearLocalArtifacts() }
            refreshStorageAndSecurity()
            container.emitMessage("Ichki APK/AAB nusxalari tozalandi (Downloads saqlanib qoladi).")
        }
    }
}

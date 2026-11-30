package com.example.data.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.BuildDefaults
import com.example.domain.model.BuildMode
import com.example.domain.model.CpuAbiOption
import com.example.domain.model.OutputFormat
import com.example.domain.model.ReleaseSigningSummary
import com.example.ui.theme.ThemeMode
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "cloud_apk_prefs")

data class DecryptedSigningCredentials(
    val keystoreBytes: ByteArray,
    val keystoreFileName: String,
    val storePassword: String,
    val keyAlias: String,
    val keyPassword: String,
)

class SecurePreferences(private val context: Context) {

    private object Keys {
        val ENCRYPTED_PAT = stringPreferencesKey("encrypted_github_pat")
        val CONNECTED_LOGIN = stringPreferencesKey("connected_github_login")
        val THEME_MODE = stringPreferencesKey("theme_mode")

        val SIGNING_KEYSTORE_NAME = stringPreferencesKey("signing_keystore_name")
        val SIGNING_ENC_STORE_PASS = stringPreferencesKey("signing_enc_store_pass")
        val SIGNING_ENC_KEY_ALIAS = stringPreferencesKey("signing_enc_key_alias")
        val SIGNING_ENC_KEY_PASS = stringPreferencesKey("signing_enc_key_pass")
        val SIGNING_KEYSTORE_SIZE = longPreferencesKey("signing_keystore_size")
        val SIGNING_UPDATED_AT = longPreferencesKey("signing_updated_at")

        val DEFAULT_OUTPUT_FORMAT = stringPreferencesKey("default_output_format")
        val DEFAULT_BUILD_MODE = stringPreferencesKey("default_build_mode")
        val DEFAULT_ABI = stringPreferencesKey("default_abi")
        val DEFAULT_FIREBASE_AUTO = booleanPreferencesKey("default_firebase_auto")
    }

    private fun encryptedKeystoreFile(): File {
        val dir = File(context.filesDir, "signing").apply { mkdirs() }
        return File(dir, "release_keystore.enc")
    }

    val tokenFlow: Flow<String> = context.dataStore.data.map { prefs ->
        val raw = prefs[Keys.ENCRYPTED_PAT].orEmpty()
        if (raw.isBlank()) "" else TokenCrypto.decryptString(raw)
    }

    val connectedLoginFlow: Flow<String?> = context.dataStore.data.map { prefs ->
        prefs[Keys.CONNECTED_LOGIN]?.takeIf { it.isNotBlank() }
    }

    val themeModeFlow: Flow<ThemeMode> = context.dataStore.data.map { prefs ->
        val stored = prefs[Keys.THEME_MODE]
        ThemeMode.entries.firstOrNull { it.name == stored } ?: ThemeMode.SYSTEM
    }

    val signingSummaryFlow: Flow<ReleaseSigningSummary> = context.dataStore.data.map { prefs ->
        val ksName = prefs[Keys.SIGNING_KEYSTORE_NAME].orEmpty()
        val aliasEnc = prefs[Keys.SIGNING_ENC_KEY_ALIAS].orEmpty()
        val storeEnc = prefs[Keys.SIGNING_ENC_STORE_PASS].orEmpty()
        val keyPassEnc = prefs[Keys.SIGNING_ENC_KEY_PASS].orEmpty()
        val ksFile = encryptedKeystoreFile()
        val configured = ksName.isNotBlank() &&
            aliasEnc.isNotBlank() &&
            storeEnc.isNotBlank() &&
            keyPassEnc.isNotBlank() &&
            ksFile.exists() && ksFile.length() > 0L

        if (!configured) {
            ReleaseSigningSummary(isConfigured = false)
        } else {
            ReleaseSigningSummary(
                isConfigured = true,
                keystoreFileName = ksName,
                keyAlias = TokenCrypto.decryptString(aliasEnc),
                keystoreSizeBytes = prefs[Keys.SIGNING_KEYSTORE_SIZE] ?: 0L,
                updatedAtEpochMs = prefs[Keys.SIGNING_UPDATED_AT] ?: 0L,
            )
        }
    }

    val buildDefaultsFlow: Flow<BuildDefaults> = context.dataStore.data.map { prefs ->
        BuildDefaults(
            defaultOutputFormat = OutputFormat.entries.firstOrNull { it.name == prefs[Keys.DEFAULT_OUTPUT_FORMAT] }
                ?: OutputFormat.APK,
            defaultBuildMode = BuildMode.entries.firstOrNull { it.name == prefs[Keys.DEFAULT_BUILD_MODE] }
                ?: BuildMode.DEBUG,
            defaultAbi = CpuAbiOption.entries.firstOrNull { it.name == prefs[Keys.DEFAULT_ABI] }
                ?: CpuAbiOption.UNIVERSAL,
            defaultFirebaseAuto = prefs[Keys.DEFAULT_FIREBASE_AUTO] ?: false,
        )
    }

    suspend fun getToken(): String = tokenFlow.first()

    suspend fun saveToken(token: String) {
        val trimmed = token.trim()
        context.dataStore.edit { prefs ->
            if (trimmed.isEmpty()) {
                prefs.remove(Keys.ENCRYPTED_PAT)
                prefs.remove(Keys.CONNECTED_LOGIN)
            } else {
                prefs[Keys.ENCRYPTED_PAT] = TokenCrypto.encryptString(trimmed)
            }
        }
    }

    suspend fun disconnectGitHub() {
        context.dataStore.edit { prefs ->
            prefs.remove(Keys.ENCRYPTED_PAT)
            prefs.remove(Keys.CONNECTED_LOGIN)
        }
    }

    suspend fun saveConnectedLogin(login: String?) {
        context.dataStore.edit { prefs ->
            if (login.isNullOrBlank()) {
                prefs.remove(Keys.CONNECTED_LOGIN)
            } else {
                prefs[Keys.CONNECTED_LOGIN] = login
            }
        }
    }

    suspend fun saveThemeMode(mode: ThemeMode) {
        context.dataStore.edit { prefs ->
            prefs[Keys.THEME_MODE] = mode.name
        }
    }

    suspend fun saveBuildDefaults(defaults: BuildDefaults) {
        context.dataStore.edit { prefs ->
            prefs[Keys.DEFAULT_OUTPUT_FORMAT] = defaults.defaultOutputFormat.name
            prefs[Keys.DEFAULT_BUILD_MODE] = defaults.defaultBuildMode.name
            prefs[Keys.DEFAULT_ABI] = defaults.defaultAbi.name
            prefs[Keys.DEFAULT_FIREBASE_AUTO] = defaults.defaultFirebaseAuto
        }
    }

    suspend fun saveReleaseSigningConfig(
        keystoreBytes: ByteArray,
        keystoreFileName: String,
        storePassword: String,
        keyAlias: String,
        keyPassword: String,
    ) {
        require(keystoreBytes.isNotEmpty()) { "Keystore fayl bo'sh." }
        require(storePassword.isNotEmpty() && keyAlias.isNotBlank() && keyPassword.isNotEmpty()) {
            "Keystore parollari va alias bo'sh bo'lmasligi kerak."
        }
        val encryptedBlob = TokenCrypto.encryptBytes(keystoreBytes)
        encryptedKeystoreFile().writeBytes(encryptedBlob)

        context.dataStore.edit { prefs ->
            prefs[Keys.SIGNING_KEYSTORE_NAME] = keystoreFileName
            prefs[Keys.SIGNING_ENC_STORE_PASS] = TokenCrypto.encryptString(storePassword)
            prefs[Keys.SIGNING_ENC_KEY_ALIAS] = TokenCrypto.encryptString(keyAlias.trim())
            prefs[Keys.SIGNING_ENC_KEY_PASS] = TokenCrypto.encryptString(keyPassword)
            prefs[Keys.SIGNING_KEYSTORE_SIZE] = keystoreBytes.size.toLong()
            prefs[Keys.SIGNING_UPDATED_AT] = System.currentTimeMillis()
        }
    }

    suspend fun clearReleaseSigningConfig() {
        encryptedKeystoreFile().delete()
        context.dataStore.edit { prefs ->
            prefs.remove(Keys.SIGNING_KEYSTORE_NAME)
            prefs.remove(Keys.SIGNING_ENC_STORE_PASS)
            prefs.remove(Keys.SIGNING_ENC_KEY_ALIAS)
            prefs.remove(Keys.SIGNING_ENC_KEY_PASS)
            prefs.remove(Keys.SIGNING_KEYSTORE_SIZE)
            prefs.remove(Keys.SIGNING_UPDATED_AT)
        }
    }

    suspend fun decryptSigningCredentials(): DecryptedSigningCredentials? {
        val prefs = context.dataStore.data.first()
        val ksFile = encryptedKeystoreFile()
        if (!ksFile.exists()) return null

        val ksName = prefs[Keys.SIGNING_KEYSTORE_NAME].orEmpty()
        val storePass = TokenCrypto.decryptString(prefs[Keys.SIGNING_ENC_STORE_PASS].orEmpty())
        val alias = TokenCrypto.decryptString(prefs[Keys.SIGNING_ENC_KEY_ALIAS].orEmpty())
        val keyPass = TokenCrypto.decryptString(prefs[Keys.SIGNING_ENC_KEY_PASS].orEmpty())
        val ksBytes = TokenCrypto.decryptBytes(ksFile.readBytes())

        if (ksName.isBlank() || storePass.isEmpty() || alias.isBlank() || keyPass.isEmpty() || ksBytes.isEmpty()) {
            return null
        }
        return DecryptedSigningCredentials(
            keystoreBytes = ksBytes,
            keystoreFileName = ksName,
            storePassword = storePass,
            keyAlias = alias,
            keyPassword = keyPass,
        )
    }

    fun isHardwareKeystoreAvailable(): Boolean = TokenCrypto.isKeystoreReady()
}

private object TokenCrypto {
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "cloud_apk_builder_pat_key_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val PREFIX_ENC = "enc:"
    private const val PREFIX_FALLBACK = "b64:"

    fun isKeystoreReady(): Boolean = getOrCreateKey() != null

    private fun getOrCreateKey(): SecretKey? {
        return runCatching {
            val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) return@runCatching existing

            val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            keyGenerator.init(spec)
            keyGenerator.generateKey()
        }.getOrNull()
    }

    fun encryptString(plainText: String): String {
        val bytes = plainText.toByteArray(Charsets.UTF_8)
        val key = getOrCreateKey()
        if (key != null) {
            return PREFIX_ENC + Base64.encodeToString(encryptWithKey(key, bytes), Base64.NO_WRAP)
        }
        return PREFIX_FALLBACK + Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    fun decryptString(payload: String): String {
        if (payload.isBlank()) return ""
        return runCatching {
            when {
                payload.startsWith(PREFIX_ENC) -> {
                    val data = Base64.decode(payload.removePrefix(PREFIX_ENC), Base64.NO_WRAP)
                    String(decryptBytes(data), Charsets.UTF_8)
                }
                payload.startsWith(PREFIX_FALLBACK) -> {
                    val bytes = Base64.decode(payload.removePrefix(PREFIX_FALLBACK), Base64.NO_WRAP)
                    String(bytes, Charsets.UTF_8)
                }
                else -> payload
            }
        }.getOrDefault("")
    }

    fun encryptBytes(plainBytes: ByteArray): ByteArray {
        val key = getOrCreateKey() ?: return byteArrayOf(0) + plainBytes
        return byteArrayOf(1) + encryptWithKey(key, plainBytes)
    }

    fun decryptBytes(payload: ByteArray): ByteArray {
        if (payload.isEmpty()) return ByteArray(0)
        return runCatching {
            if (payload[0] == 1.toByte() || payload.size > 14 && payload[0] != 0.toByte()) {
                val raw = if (payload[0] == 1.toByte()) payload.copyOfRange(1, payload.size) else payload
                val ivLen = raw[0].toInt() and 0xFF
                val iv = raw.copyOfRange(1, 1 + ivLen)
                val cipherText = raw.copyOfRange(1 + ivLen, raw.size)
                val key = getOrCreateKey() ?: return ByteArray(0)
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
                cipher.doFinal(cipherText)
            } else {
                payload.copyOfRange(1, payload.size)
            }
        }.getOrDefault(ByteArray(0))
    }

    private fun encryptWithKey(key: SecretKey, bytes: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val encrypted = cipher.doFinal(bytes)
        val combined = ByteArray(1 + iv.size + encrypted.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(encrypted, 0, combined, 1 + iv.size, encrypted.size)
        return combined
    }
}

package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SettingsBrightness
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.domain.model.BuildDefaults
import com.example.domain.model.BuildMode
import com.example.domain.model.CpuAbiOption
import com.example.domain.model.EcosystemType
import com.example.domain.model.OutputFormat
import com.example.domain.model.ReleaseSigningSummary
import com.example.ui.components.ForgeCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.formatByteSize
import com.example.ui.theme.MonoTextStyle
import com.example.ui.theme.ThemeMode
import com.example.ui.viewmodel.SettingsUiState
import com.example.ui.viewmodel.VerificationState

@Composable
fun SettingsScreen(
    uiState: SettingsUiState,
    themeMode: ThemeMode,
    signingSummary: ReleaseSigningSummary,
    buildDefaults: BuildDefaults,
    connectedLogin: String?,
    onTokenChanged: (String) -> Unit,
    onSaveToken: () -> Unit,
    onVerifyConnection: () -> Unit,
    onDisconnectGitHub: () -> Unit,
    onKeystorePicked: (Uri) -> Unit,
    onStorePasswordChanged: (String) -> Unit,
    onKeyAliasChanged: (String) -> Unit,
    onKeyPasswordChanged: (String) -> Unit,
    onSaveSigningConfig: () -> Unit,
    onGenerateUploadKeystore: (alias: String, storePass: String, keyPass: String, commonName: String) -> Unit,
    onClearSigningConfig: () -> Unit,
    onUpdateDefaults: (OutputFormat, BuildMode, CpuAbiOption, Boolean) -> Unit,
    onThemeModeChanged: (ThemeMode) -> Unit,
    onClearTempCache: () -> Unit,
    onClearLocalArtifacts: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var showToken by remember { mutableStateOf(false) }
    var showPasswords by remember { mutableStateOf(false) }
    var showGenerateKeystoreDialog by remember { mutableStateOf(false) }

    val keystoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) onKeystorePicked(uri)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SectionHeader(
            title = "Sozlamalar",
            subtitle = "GitHub ulanishi, Release imzolash, standartlar va tizim diagnostikasi",
        )

        // 1. GitHub Connection & PAT Management
        ForgeCard {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Rounded.Key, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Column {
                    Text("GitHub ulanishi (Bir martalik sozlash)", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = if (!connectedLogin.isNullOrBlank()) {
                            "Ulangan hisob: @$connectedLogin"
                        } else {
                            "Kerakli ruxsatlar: repo, workflow (o'chirish uchun delete_repo)"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedTextField(
                value = uiState.tokenInput,
                onValueChange = onTokenChanged,
                label = { Text("GitHub PAT (ghp_... yoki github_pat_...)") },
                placeholder = { Text("ghp_xxxxxxxxxxxxxxxxxxxx") },
                singleLine = true,
                textStyle = MonoTextStyle.copy(
                    fontSize = MaterialTheme.typography.bodyMedium.fontSize,
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                val pasted = clipboard.getText()?.text.orEmpty().trim()
                                if (pasted.isNotEmpty()) onTokenChanged(pasted)
                            },
                        ) {
                            Icon(Icons.Rounded.ContentPaste, contentDescription = "Buferdan joylash")
                        }
                        if (uiState.tokenInput.isNotEmpty()) {
                            IconButton(onClick = { onTokenChanged("") }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Tozalash")
                            }
                        }
                        IconButton(onClick = { showToken = !showToken }) {
                            Icon(
                                imageVector = if (showToken) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = if (showToken) "Yashirish" else "Ko'rsatish",
                            )
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("pat_input"),
            )

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Rounded.Security, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(16.dp))
                Text(
                    text = if (uiState.isHardwareKeystoreReady) {
                        "Android Keystore AES-256-GCM orqali shifrlanadi • Loglarga chiqarilmaydi"
                    } else {
                        "Shifrlangan saqlash faol (Qurilma Keystore mavjud emas)"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onSaveToken,
                    modifier = Modifier
                        .weight(0.95f)
                        .height(48.dp)
                        .testTag("save_token_button"),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                ) {
                    Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Saqlash", maxLines = 1, softWrap = false, fontSize = 13.sp)
                }

                Button(
                    onClick = onVerifyConnection,
                    enabled = uiState.verificationState !is VerificationState.Checking,
                    modifier = Modifier
                        .weight(1.45f)
                        .height(48.dp)
                        .testTag("verify_connection_button"),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    if (uiState.verificationState is VerificationState.Checking) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Tekshirilmoqda...", maxLines = 1, softWrap = false, fontSize = 13.sp)
                    } else {
                        Icon(Icons.Rounded.VerifiedUser, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Ulanishni tekshirish", maxLines = 1, softWrap = false, fontSize = 13.sp)
                    }
                }
            }

            if (!connectedLogin.isNullOrBlank() || uiState.tokenInput.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onDisconnectGitHub,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("GitHub hisobini uzish va tokenni tozalash")
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = {
                    val url = "https://github.com/settings/tokens/new?scopes=repo,workflow,delete_repo&description=Cloud%20APK%20Builder"
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text("GitHub'da kerakli ruxsatlar bilan token yaratish")
                Spacer(modifier = Modifier.width(6.dp))
                Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
            }
        }

        AnimatedVisibility(visible = uiState.verificationState is VerificationState.Verified || uiState.verificationState is VerificationState.Failed) {
            when (val ver = uiState.verificationState) {
                is VerificationState.Verified -> {
                    ForgeCard(
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f),
                        borderColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.55f),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            AsyncImage(
                                model = ver.result.user.avatarUrl,
                                contentDescription = "GitHub profil rasmi",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = ver.result.user.name?.takeIf { it.isNotBlank() } ?: ver.result.user.login,
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(18.dp))
                                }
                                Text("@${ver.result.user.login} • ${ver.result.user.publicRepos} ta public repo", style = MonoTextStyle)
                            }
                        }
                        if (ver.result.scopes.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                ver.result.scopes.forEach { scope ->
                                    Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surface) {
                                        Text(scope, style = MonoTextStyle, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                                    }
                                }
                            }
                        }
                    }
                }
                is VerificationState.Failed -> {
                    ForgeCard(
                        containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                        borderColor = MaterialTheme.colorScheme.error.copy(alpha = 0.55f),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                            Text(ver.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
                        }
                    }
                }
                else -> Unit
            }
        }

        // 2. Release Signing Configuration
        ForgeCard {
            Text("Release Imzolash (Signing Keystore)", style = MaterialTheme.typography.titleMedium)
            Text(
                text = "Release APK/AAB fayllarni Google Play va qurilmalar uchun imzolash. Keystore fayl va parollar Android Keystore orqali shifrlanadi va Git repoga HECH QACHON kiritilmaydi — faqat GitHub Actions Secrets ga xavfsiz uzatiladi.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(modifier = Modifier.height(10.dp))

            if (signingSummary.isConfigured) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Keystore ulangan: ${signingSummary.keystoreFileName}", style = MaterialTheme.typography.titleSmall)
                            Text("Key Alias: ${signingSummary.keyAlias} (${formatByteSize(signingSummary.keystoreSizeBytes)})", style = MonoTextStyle)
                            uiState.lastGeneratedCertSha256?.let { fp ->
                                Text("SHA-256: $fp", style = MonoTextStyle, fontSize = 10.sp)
                            }
                        }
                        IconButton(onClick = onClearSigningConfig) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Keystoreni o'chirish", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            OutlinedButton(
                onClick = { showGenerateKeystoreDialog = true },
                enabled = !uiState.isGeneratingKeystore,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("generate_keystore_button"),
                shape = RoundedCornerShape(12.dp),
            ) {
                if (uiState.isGeneratingKeystore) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Upload Keystore yaratilmoqda...")
                } else {
                    Icon(Icons.Rounded.VpnKey, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Yangi Upload Keystore yaratish (PKCS12)")
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            OutlinedButton(
                onClick = { keystoreLauncher.launch(arrayOf("*/*")) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(uiState.pendingKeystore?.fileName ?: "Mavjud .jks / .keystore fayl tanlash")
            }

            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = uiState.keyAliasInput,
                onValueChange = onKeyAliasChanged,
                label = { Text("Key Alias") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = uiState.storePasswordInput,
                onValueChange = onStorePasswordChanged,
                label = { Text("Store Password") },
                singleLine = true,
                visualTransformation = if (showPasswords) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showPasswords = !showPasswords }) {
                        Icon(if (showPasswords) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, contentDescription = null)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = uiState.keyPasswordInput,
                onValueChange = onKeyPasswordChanged,
                label = { Text("Key Password") },
                singleLine = true,
                visualTransformation = if (showPasswords) VisualTransformation.None else PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(10.dp))
            Button(
                onClick = onSaveSigningConfig,
                enabled = !uiState.isSavingSigning,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(12.dp),
            ) {
                Text("Tanlangan Keystore ni shifrlab saqlash")
            }
        }

        // 3. Build Defaults
        ForgeCard {
            Text("Standart build sozlamalari", style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(10.dp))

            Text("Standart chiqish formati", style = MaterialTheme.typography.labelMedium)
            Spacer(modifier = Modifier.height(6.dp))
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                OutputFormat.entries.forEachIndexed { idx, fmt ->
                    SegmentedButton(
                        selected = buildDefaults.defaultOutputFormat == fmt,
                        onClick = {
                            onUpdateDefaults(fmt, buildDefaults.defaultBuildMode, buildDefaults.defaultAbi, buildDefaults.defaultFirebaseAuto)
                        },
                        shape = SegmentedButtonDefaults.itemShape(idx, OutputFormat.entries.size),
                    ) {
                        Text(fmt.label)
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text("Standart rejim", style = MaterialTheme.typography.labelMedium)
            Spacer(modifier = Modifier.height(6.dp))
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                BuildMode.entries.forEachIndexed { idx, mode ->
                    SegmentedButton(
                        selected = buildDefaults.defaultBuildMode == mode,
                        onClick = {
                            onUpdateDefaults(buildDefaults.defaultOutputFormat, mode, buildDefaults.defaultAbi, buildDefaults.defaultFirebaseAuto)
                        },
                        shape = SegmentedButtonDefaults.itemShape(idx, BuildMode.entries.size),
                    ) {
                        Text(mode.label)
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text("Standart CPU ABI", style = MaterialTheme.typography.labelMedium)
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CpuAbiOption.entries.forEach { abi ->
                    FilterChip(
                        selected = buildDefaults.defaultAbi == abi,
                        onClick = {
                            onUpdateDefaults(buildDefaults.defaultOutputFormat, buildDefaults.defaultBuildMode, abi, buildDefaults.defaultFirebaseAuto)
                        },
                        label = { Text(abi.label) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Firebase auto-biriktirish standart holati", style = MaterialTheme.typography.bodyMedium)
                Switch(
                    checked = buildDefaults.defaultFirebaseAuto,
                    onCheckedChange = {
                        onUpdateDefaults(buildDefaults.defaultOutputFormat, buildDefaults.defaultBuildMode, buildDefaults.defaultAbi, it)
                    },
                )
            }
        }

        // 4. Theme Selector
        ForgeCard {
            Text("Ilova mavzusi (Rejim)", style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(10.dp))
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                ThemeMode.entries.forEachIndexed { index, mode ->
                    SegmentedButton(
                        selected = themeMode == mode,
                        onClick = { onThemeModeChanged(mode) },
                        shape = SegmentedButtonDefaults.itemShape(index, ThemeMode.entries.size),
                        icon = {
                            val icon = when (mode) {
                                ThemeMode.SYSTEM -> Icons.Rounded.SettingsBrightness
                                ThemeMode.LIGHT -> Icons.Rounded.LightMode
                                ThemeMode.DARK -> Icons.Rounded.DarkMode
                            }
                            Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        modifier = Modifier.testTag("theme_${mode.name.lowercase()}"),
                    ) {
                        Text(mode.labelUz)
                    }
                }
            }
        }

        // 5. Storage & Cleanup
        ForgeCard {
            Text("Xotira va tozalash", style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Vaqtinchalik kesh: ${formatByteSize(uiState.storageStats.stagedAndCacheBytes)}",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                text = "Ichki saqlangan APK/AABlar (${uiState.storageStats.artifactFileCount} ta): ${formatByteSize(uiState.storageStats.downloadedArtifactsBytes)}",
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onClearTempCache,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Icon(Icons.Rounded.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Keshni tozalash", maxLines = 1, softWrap = false, fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = onClearLocalArtifacts,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Artifactlarni tozalash", maxLines = 1, softWrap = false, fontSize = 12.sp)
                }
            }
        }

        // 6. About & Supported Ecosystems Diagnostics
        ForgeCard {
            Text("Ilova haqida va qo'llab-quvvatlanadigan tizimlar", style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Cloud APK Builder v2.0 • GitHub Actions bulutli Android build platformasi",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(modifier = Modifier.height(8.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(8.dp))
            EcosystemType.entries.filter { it != EcosystemType.UNSUPPORTED }.forEach { eco ->
                Text(
                    text = "• ${eco.displayName}: ${eco.notesUz}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 2.dp),
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
    }

    if (showGenerateKeystoreDialog) {
        var genAlias by remember { mutableStateOf("upload") }
        var genCn by remember { mutableStateOf("Cloud APK Builder") }
        var genStorePass by remember { mutableStateOf("") }
        var genKeyPass by remember { mutableStateOf("") }
        val isValid = genAlias.isNotBlank() && genStorePass.length >= 6 && genKeyPass.length >= 6

        AlertDialog(
            onDismissRequest = { showGenerateKeystoreDialog = false },
            title = { Text("Yangi Upload Keystore yaratish") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (signingSummary.isConfigured) {
                            "Diqqat: Mavjud '${signingSummary.keystoreFileName}' kaliti yangi PKCS12 Upload Keystore bilan almashtiriladi (30 yil amal qiladi)."
                        } else {
                            "2048-bit RSA PKCS12 (.p12) Upload Keystore qurilmaning o'zida yaratiladi va GitHub Secrets'ga xavfsiz uzatish uchun shifrlab saqlanadi."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = genAlias,
                        onValueChange = { genAlias = it },
                        label = { Text("Key Alias") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = genCn,
                        onValueChange = { genCn = it },
                        label = { Text("Tashkilot / Muallif (CN)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = genStorePass,
                        onValueChange = { genStorePass = it },
                        label = { Text("Store Password (kamida 6 ta belgi)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = genKeyPass,
                        onValueChange = { genKeyPass = it },
                        label = { Text("Key Password (kamida 6 ta belgi)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = isValid,
                    onClick = {
                        showGenerateKeystoreDialog = false
                        onGenerateUploadKeystore(genAlias, genStorePass, genKeyPass, genCn)
                    },
                ) {
                    Text("Yaratish va Saqlash")
                }
            },
            dismissButton = {
                TextButton(onClick = { showGenerateKeystoreDialog = false }) {
                    Text("Bekor qilish")
                }
            },
        )
    }
}

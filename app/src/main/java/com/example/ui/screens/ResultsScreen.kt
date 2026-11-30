package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.BuildRecord
import com.example.domain.model.OutputFormat
import com.example.ui.components.ForgeCard
import com.example.ui.components.StatusBadge
import com.example.ui.components.formatByteSize
import com.example.ui.components.formatDurationSeconds
import com.example.ui.components.formatEpochDate
import com.example.ui.components.rememberStatusColors
import com.example.ui.theme.MonoTextStyle
import com.example.ui.theme.ThemeMode
import java.io.File

@Composable
fun ResultsScreen(
    record: BuildRecord?,
    themeMode: ThemeMode,
    onBack: () -> Unit,
    onInstallApk: (File) -> Unit,
    onShareArtifact: (File, OutputFormat) -> Unit,
    onSaveCopyToDownloads: (File, String, OutputFormat) -> Unit,
    onCopiedSha: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)

    val clipboard = LocalClipboardManager.current
    val statusColors = rememberStatusColors(themeMode)
    val artifact = record?.artifact

    if (record == null || artifact == null) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Artifact hali yuklanmagan yoki topilmadi", style = MaterialTheme.typography.titleMedium)
                OutlinedButton(onClick = onBack) { Text("Ortga qaytish") }
            }
        }
        return
    }

    val localFile = File(artifact.filePath)
    val localFileExists = localFile.exists() && localFile.length() > 0L

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Ortga")
            }
            Column {
                Text("Build Natijasi", style = MaterialTheme.typography.titleLarge)
                Text(
                    text = record.projectName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Verified Artifact Card
        ForgeCard(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.35f),
            borderColor = statusColors.ready.copy(alpha = 0.55f),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(statusColors.ready),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (artifact.format == OutputFormat.APK) Icons.Rounded.Android else Icons.Rounded.Inventory2,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(28.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = artifact.fileName,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${artifact.format.label} • ${formatByteSize(artifact.sizeBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                StatusBadge(
                    text = if (artifact.verifiedIntegrity) "Tekshirilgan" else "Tekshirilmagan",
                    color = statusColors.ready,
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(10.dp))

            artifact.packageName?.let { ResultRow("Paket nomi", it) }
            artifact.versionName?.let { ver ->
                val codeSuffix = artifact.versionCode?.let { " ($it)" }.orEmpty()
                ResultRow("Versiya", "$ver$codeSuffix")
            }
            ResultRow("Yaratilgan sana", formatEpochDate(artifact.downloadedAtEpochMs))
            ResultRow("Joylashuv", artifact.downloadsLocationLabel)

            Spacer(modifier = Modifier.height(8.dp))
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surface,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("SHA-256 nazorat summasi", style = MaterialTheme.typography.labelSmall)
                        Text(
                            text = artifact.sha256,
                            style = MonoTextStyle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(artifact.sha256))
                            onCopiedSha()
                        },
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = "SHA-256 nusxalash", modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        // Signing Status Card
        val signColor = if (artifact.signingStatus.isSigned) statusColors.ready else statusColors.queued
        ForgeCard(borderColor = signColor.copy(alpha = 0.5f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = if (artifact.signingStatus.isSigned) Icons.Rounded.VerifiedUser else Icons.Rounded.WarningAmber,
                    contentDescription = null,
                    tint = signColor,
                )
                Column {
                    Text("Imzolash holati", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = artifact.signingStatus.labelUz,
                        style = MaterialTheme.typography.bodyMedium,
                        color = signColor,
                        fontWeight = FontWeight.SemiBold,
                    )
                    artifact.signerSummary?.takeIf { it.isNotBlank() }?.let { summary ->
                        Text(
                            text = summary,
                            style = MonoTextStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (!artifact.signingStatus.isSigned || !artifact.signatureVerified) {
                        Text(
                            text = "Ushbu fayl imzolanmagan Release bo'lgani uchun Android qurilmaga to'g'ridan-to'g'ri o'rnatilmaydi. Sozlamalardan Release Keystore ulang yoki Debug rejimida yig'ing.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // Actions: Install / Save / Share
        if (!localFileExists) {
            ForgeCard(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)) {
                Text(
                    text = "Ichki keshdagi fayl tozalangan. Lekin Downloads/CloudApkBuilder papkasida saqlangan nusxasini tekshirishingiz mumkin.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (artifact.format == OutputFormat.APK && artifact.signingStatus.isSigned) {
                    Button(
                        onClick = { onInstallApk(localFile) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("install_apk_button"),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = statusColors.ready),
                    ) {
                        Icon(Icons.Rounded.InstallMobile, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Ilovani o'rnatish", maxLines = 1, softWrap = false)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = { onSaveCopyToDownloads(localFile, artifact.fileName, artifact.format) },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("download_artifact_button"),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Rounded.DownloadDone, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Saqlash", maxLines = 1, softWrap = false)
                    }

                    Button(
                        onClick = { onShareArtifact(localFile, artifact.format) },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("share_artifact_button"),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Ulashish", maxLines = 1, softWrap = false)
                    }
                }
            }
        }

        // Artifact Expiration & Full Build Report
        ForgeCard {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.Schedule, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text("Build hisoboti va GitHub artifact muddati", style = MaterialTheme.typography.titleMedium)
            }
            Spacer(modifier = Modifier.height(10.dp))
            ResultRow("Ekotizim", record.ecosystem.displayName)
            ResultRow("Variant", "${record.outputFormat.extension.uppercase()} • ${record.variantLabel}")
            ResultRow("Repozitoriy", record.repoFullName)
            ResultRow("Run ID", record.workflowRunId?.let { "#$it" } ?: "-")
            ResultRow("Davomiyligi", formatDurationSeconds(record.durationSeconds))
            ResultRow("Firebase", if (record.firebaseAttached) "Avtomatik ulangan" else "Ulanmagan")
            ResultRow(
                "GitHub artifact muddati",
                artifact.artifactExpiresAtIso?.take(10) ?: "14 kun (qurilmaga yuklab olingan)",
            )
        }
    }
}

@Composable
private fun ResultRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

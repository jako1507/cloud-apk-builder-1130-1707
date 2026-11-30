package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.model.BuildRecord
import com.example.domain.model.OutputFormat
import com.example.ui.components.ForgeCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusBadge
import com.example.ui.components.formatByteSize
import com.example.ui.components.formatEpochDate
import com.example.ui.components.rememberStatusColors
import com.example.ui.theme.MonoTextStyle
import com.example.ui.theme.ThemeMode
import com.example.ui.viewmodel.ArtifactsUiState
import java.io.File

@Composable
fun ArtifactsScreen(
    uiState: ArtifactsUiState,
    themeMode: ThemeMode,
    onFilterChanged: (OutputFormat?) -> Unit,
    onInstallApk: (File) -> Unit,
    onSaveToDownloads: (File, String, OutputFormat) -> Unit,
    onShareArtifact: (File, OutputFormat) -> Unit,
    onRedownloadArtifact: (BuildRecord) -> Unit,
    onDeleteLocalArtifact: (BuildRecord) -> Unit,
    onOpenResults: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val statusColors = rememberStatusColors(themeMode)

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionHeader(
            title = "Artifactlar (APK / AAB)",
            subtitle = "Yuklab olingan, imzosi tekshirilgan va tayyor paketlar",
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = uiState.selectedFormat == null,
                onClick = { onFilterChanged(null) },
                label = { Text("Barchasi") },
            )
            FilterChip(
                selected = uiState.selectedFormat == OutputFormat.APK,
                onClick = { onFilterChanged(OutputFormat.APK) },
                label = { Text("APK") },
            )
            FilterChip(
                selected = uiState.selectedFormat == OutputFormat.AAB,
                onClick = { onFilterChanged(OutputFormat.AAB) },
                label = { Text("AAB") },
            )
        }

        if (uiState.buildsWithArtifacts.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.Inventory2, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(46.dp))
                    Text("Artifactlar hali mavjud emas", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "Build Markazi orqali muvaffaqiyatli APK yoki AAB yig'ilganda shu yerda saqlanadi.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                items(uiState.buildsWithArtifacts, key = { it.id }) { rec ->
                    val art = rec.artifact
                    val localFile = art?.filePath?.let { File(it) }
                    val fileExists = localFile != null && localFile.exists() && localFile.length() > 0L
                    val isRedownloading = uiState.redownloadingBuildId == rec.id

                    ForgeCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = if (rec.outputFormat == OutputFormat.APK) Icons.Rounded.Android else Icons.Rounded.Inventory2,
                                    contentDescription = null,
                                    tint = statusColors.ready,
                                    modifier = Modifier.size(28.dp),
                                )
                                Column {
                                    Text(
                                        text = art?.fileName ?: rec.projectName,
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${rec.ecosystem.badge} • ${rec.outputFormat.extension.uppercase()} • ${formatByteSize(art?.sizeBytes ?: 0L)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            if (art != null) {
                                StatusBadge(
                                    text = if (art.signatureVerified) "Imzolangan" else "Imzosiz",
                                    color = if (art.signatureVerified) statusColors.ready else statusColors.queued,
                                )
                            }
                        }

                        if (art != null) {
                            Spacer(modifier = Modifier.height(8.dp))
                            art.packageName?.let { pkg ->
                                Text("Paket: $pkg (${art.versionName ?: "-"})", style = MonoTextStyle)
                            }
                            Text(
                                text = "SHA-256: ${art.sha256.take(20)}... • ${formatEpochDate(art.downloadedAtEpochMs)}",
                                style = MonoTextStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(top = 4.dp),
                            ) {
                                Icon(
                                    imageVector = if (art.signatureVerified) Icons.Rounded.VerifiedUser else Icons.Rounded.WarningAmber,
                                    contentDescription = null,
                                    tint = if (art.signatureVerified) statusColors.ready else statusColors.queued,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = art.signerSummary ?: art.signingStatus.labelUz,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (fileExists && localFile != null && art != null) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (art.format == OutputFormat.APK && art.signingStatus.isSigned) {
                                        Button(
                                            onClick = { onInstallApk(localFile) },
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(48.dp)
                                                .testTag("artifact_install_${rec.id}"),
                                            colors = ButtonDefaults.buttonColors(containerColor = statusColors.ready),
                                            shape = RoundedCornerShape(12.dp),
                                            contentPadding = PaddingValues(horizontal = 12.dp),
                                        ) {
                                            Icon(Icons.Rounded.InstallMobile, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("O'rnatish", maxLines = 1, softWrap = false, fontSize = 13.sp)
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = { onSaveToDownloads(localFile, art.fileName, art.format) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("artifact_save_${rec.id}"),
                                        shape = RoundedCornerShape(12.dp),
                                        contentPadding = PaddingValues(horizontal = 12.dp),
                                    ) {
                                        Icon(Icons.Rounded.DownloadDone, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Saqlash", maxLines = 1, softWrap = false, fontSize = 13.sp)
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TextButton(
                                        onClick = { onShareArtifact(localFile, art.format) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("artifact_share_${rec.id}"),
                                        contentPadding = PaddingValues(horizontal = 8.dp),
                                    ) {
                                        Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Ulashish", maxLines = 1, softWrap = false, fontSize = 12.sp)
                                    }
                                    TextButton(
                                        onClick = { onOpenResults(rec.id) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("artifact_details_${rec.id}"),
                                        contentPadding = PaddingValues(horizontal = 8.dp),
                                    ) {
                                        Text("Batafsil", maxLines = 1, softWrap = false, fontSize = 12.sp)
                                    }
                                    TextButton(
                                        onClick = { onDeleteLocalArtifact(rec) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(48.dp)
                                            .testTag("artifact_delete_${rec.id}"),
                                        contentPadding = PaddingValues(horizontal = 8.dp),
                                    ) {
                                        Icon(
                                            Icons.Rounded.DeleteOutline,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            "O'chirish",
                                            maxLines = 1,
                                            softWrap = false,
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                    }
                                }
                            } else {
                                OutlinedButton(
                                    onClick = { onRedownloadArtifact(rec) },
                                    enabled = !isRedownloading && rec.workflowRunId != null,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp),
                                ) {
                                    if (isRedownloading) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    } else {
                                        Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("GitHub'dan qayta yuklash", maxLines = 1, softWrap = false, fontSize = 13.sp)
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                ) {
                                    TextButton(
                                        onClick = { onOpenResults(rec.id) },
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("artifact_details_${rec.id}"),
                                    ) {
                                        Text("Batafsil", maxLines = 1, softWrap = false, fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.FolderCopy
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.model.BuildRecord
import com.example.domain.model.BuildStage
import com.example.domain.model.EcosystemType
import com.example.domain.model.ImportedProjectRecord
import com.example.ui.components.AccountStatusPill
import com.example.ui.components.ForgeCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusBadge
import com.example.ui.components.formatByteSize
import com.example.ui.components.formatEpochDate
import com.example.ui.components.rememberStatusColors
import com.example.ui.components.stageColorFor
import com.example.ui.theme.ThemeMode

@Composable
fun DashboardScreen(
    hasToken: Boolean,
    connectedLogin: String?,
    themeMode: ThemeMode,
    projects: List<ImportedProjectRecord>,
    recentBuilds: List<BuildRecord>,
    onQuickImportZip: (Uri) -> Unit,
    onOpenProjects: () -> Unit,
    onOpenBuildCenter: () -> Unit,
    onOpenProjectInBuild: (ImportedProjectRecord) -> Unit,
    onOpenBuildMonitor: (String) -> Unit,
    onOpenResults: (String) -> Unit,
    onOpenDiagnostics: (String) -> Unit,
    onOpenHistory: () -> Unit,
    onOpenRepositories: () -> Unit,
    onOpenArtifacts: () -> Unit,
    onNavigateToSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val statusColors = rememberStatusColors(themeMode)
    val zipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) onQuickImportZip(uri)
    }

    val activeBuild = recentBuilds.firstOrNull {
        it.stage in setOf(BuildStage.PREPARING, BuildStage.QUEUED, BuildStage.BUILDING, BuildStage.DOWNLOADING)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SectionHeader(
            title = "Cloud APK Builder",
            subtitle = "Mobil IDE • GitHub Actions APK / AAB yig'ish platformasi",
            trailing = {
                AccountStatusPill(
                    connectedLogin = connectedLogin,
                    hasToken = hasToken,
                    onClick = onNavigateToSettings,
                    modifier = Modifier.testTag("account_status_pill"),
                )
            },
        )

        if (!hasToken) {
            ForgeCard(
                containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
                borderColor = MaterialTheme.colorScheme.error.copy(alpha = 0.45f),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "GitHub token ulanmagan",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Text(
                            text = "Bulutli buildlar uchun Sozlamalarda GitHub PAT tokenini bir marta ulang.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                    TextButton(onClick = onNavigateToSettings) {
                        Text("Sozlash")
                    }
                }
            }
        }

        if (activeBuild != null) {
            val activeColor = stageColorFor(activeBuild.stage, statusColors, MaterialTheme.colorScheme.outline)
            Surface(
                onClick = { onOpenBuildMonitor(activeBuild.id) },
                shape = RoundedCornerShape(16.dp),
                color = activeColor.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, activeColor.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.5.dp,
                        color = activeColor,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Faol build: ${activeBuild.projectName}", style = MaterialTheme.typography.titleSmall)
                        Text(
                            text = activeBuild.statusDetail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = "Jarayonni ochish",
                        tint = activeColor,
                    )
                }
            }
        }

        // Quick Actions Card
        ForgeCard {
            Text("Tezkor amallar", style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = {
                        zipLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "*/*"))
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("dashboard_import_zip_button"),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                ) {
                    Icon(Icons.Rounded.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("ZIP yuklash", maxLines = 1, softWrap = false, fontSize = 13.sp)
                }
                OutlinedButton(
                    onClick = onOpenBuildCenter,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("dashboard_build_center_button"),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                ) {
                    Icon(Icons.Rounded.RocketLaunch, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Build Markazi", maxLines = 1, softWrap = false, fontSize = 13.sp)
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onOpenRepositories,
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .testTag("dashboard_repos_button"),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp),
                ) {
                    Icon(Icons.Rounded.FolderCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Repolar", maxLines = 1, softWrap = false, fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = onOpenHistory,
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .testTag("dashboard_history_button"),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp),
                ) {
                    Icon(Icons.Rounded.History, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Tarix", maxLines = 1, softWrap = false, fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = onOpenArtifacts,
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp),
                ) {
                    Icon(Icons.Rounded.Inventory2, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Fayllar", maxLines = 1, softWrap = false, fontSize = 12.sp)
                }
            }
        }

        // Strict 4 Supported Technologies strip
        ForgeCard {
            Text("Qo'llab-quvvatlanadigan texnologiyalar", style = MaterialTheme.typography.titleMedium)
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                EcosystemType.entries.filter { it != EcosystemType.UNSUPPORTED }.forEach { eco ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                            Text(eco.badge, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                            Text(
                                text = "APK • AAB",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        // Recent Projects
        ForgeCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("So'nggi loyihalar (${projects.size})", style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = onOpenProjects) {
                    Text("Barchasi")
                }
            }
            if (projects.isEmpty()) {
                Text(
                    text = "Hali loyiha import qilinmagan. Yuqoridagi 'ZIP yuklash' tugmasi orqali loyihani qo'shing.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                projects.take(3).forEach { proj ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        onClick = { onOpenProjectInBuild(proj) },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(proj.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    text = "${proj.inspection.detection.ecosystem.badge} • ${formatByteSize(proj.inspection.stagedZipBytes)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Icon(Icons.Rounded.Build, contentDescription = "Buildga o'tish", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }

        // Recent Builds Summary
        ForgeCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("So'nggi buildlar (${recentBuilds.size})", style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = onOpenHistory) {
                    Text("Tarix")
                }
            }
            if (recentBuilds.isEmpty()) {
                Text(
                    text = "Hali buildlar bajarilmagan.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                recentBuilds.take(4).forEach { rec ->
                    val stageColor = stageColorFor(rec.stage, statusColors, MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        onClick = {
                            when {
                                rec.stage == BuildStage.READY && rec.artifact != null -> onOpenResults(rec.id)
                                rec.stage == BuildStage.FAILED -> onOpenDiagnostics(rec.id)
                                else -> onOpenBuildMonitor(rec.id)
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(rec.projectName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    text = "${rec.outputFormat.extension.uppercase()} • ${formatEpochDate(rec.createdAtEpochMs)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            StatusBadge(text = rec.stage.labelUz, color = stageColor)
                        }
                    }
                }
            }
        }
    }
}

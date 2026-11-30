package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.model.EcosystemType
import com.example.domain.model.ImportedProjectRecord
import com.example.domain.model.IssueSeverity
import com.example.ui.components.ForgeCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusBadge
import com.example.ui.components.formatByteSize
import com.example.ui.components.formatEpochDate
import com.example.ui.components.rememberStatusColors
import com.example.ui.theme.MonoTextStyle
import com.example.ui.theme.ThemeMode
import com.example.ui.viewmodel.ProjectsUiState

@Composable
fun ProjectsScreen(
    uiState: ProjectsUiState,
    projects: List<ImportedProjectRecord>,
    themeMode: ThemeMode,
    onImportZip: (Uri) -> Unit,
    onSelectProject: (String) -> Unit,
    onReanalyzeProject: (ImportedProjectRecord, String?) -> Unit,
    onDeleteProject: (String) -> Unit,
    onSendToBuildCenter: (ImportedProjectRecord) -> Unit,
    modifier: Modifier = Modifier,
) {
    val statusColors = rememberStatusColors(themeMode)
    val zipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) onImportZip(uri)
    }

    val activeProject = projects.firstOrNull { it.id == uiState.selectedProjectId } ?: projects.firstOrNull()

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SectionHeader(
            title = "Loyihalar va Tahlil",
            subtitle = "ZIP loyihalarni saqlash, tuzilma va SDK mosligini tekshirish",
            trailing = {
                Button(
                    onClick = {
                        zipLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "*/*"))
                    },
                    enabled = !uiState.isImporting,
                    modifier = Modifier.testTag("projects_import_zip_button"),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    if (uiState.isImporting) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    } else {
                        Icon(Icons.Rounded.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Import", maxLines = 1, softWrap = false, fontSize = 13.sp)
                }
            },
        )

        if (!uiState.importError.isNullOrBlank()) {
            ForgeCard(
                containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                borderColor = MaterialTheme.colorScheme.error.copy(alpha = 0.5f),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                    Text(uiState.importError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                }
            }
        }

        if (projects.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 32.dp),
                contentAlignment = Alignment.Center,
            ) {
                ForgeCard {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.FolderZip, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(44.dp))
                        Text("Import qilingan loyihalar yo'q", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "Kotlin, Java, Flutter (Dart), React Native / Expo yoki Android C++/NDK loyiha .zip faylini yuklang — ilova uni saqlab, SDK, Gradle, Node/Pub, NDK va modul tuzilmasini tahlil qiladi.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            return
        }

        // Saved Projects Selector Row
        Text("Saqlangan loyihalar (${projects.size})", style = MaterialTheme.typography.labelLarge)
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            projects.forEach { proj ->
                val isSelected = activeProject?.id == proj.id
                FilterChip(
                    selected = isSelected,
                    onClick = { onSelectProject(proj.id) },
                    label = { Text("${proj.name} (${proj.inspection.detection.ecosystem.badge})") },
                )
            }
        }

        if (activeProject != null) {
            val ins = activeProject.inspection
            val det = ins.detection
            val isReanalyzing = uiState.reanalyzingProjectId == activeProject.id

            ForgeCard(
                borderColor = if (det.isSupported) statusColors.ready.copy(alpha = 0.45f) else statusColors.error.copy(alpha = 0.5f),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(activeProject.name, style = MaterialTheme.typography.titleLarge)
                        Text(det.ecosystem.displayName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    StatusBadge(
                        text = det.ecosystem.badge,
                        color = if (det.ecosystem == EcosystemType.UNSUPPORTED) statusColors.error else statusColors.ready,
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Arxiv: ${ins.sourceFileName} • ${ins.cleanedFileCount} fayl (${formatByteSize(ins.stagedZipBytes)})",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = "Oxirgi tahlil: ${formatEpochDate(activeProject.lastAnalyzedAtEpochMs)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                activeProject.linkedRepoFullName?.let { linked ->
                    Text(
                        text = "Bog'langan repo: $linked (${activeProject.preferredBranch})",
                        style = MonoTextStyle,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(10.dp))

                // Detailed Android / Toolchain Inspection Metadata
                Text("Texnik tahlil hisoboti", style = MaterialTheme.typography.titleSmall)
                Spacer(modifier = Modifier.height(6.dp))
                ProjectMetaLine("Ilova moduli", ":${det.appModuleName}")
                det.applicationId?.let { ProjectMetaLine("Application ID", it) }
                ProjectMetaLine("Paket menejeri", det.packageManager.label)
                ProjectMetaLine("Gradle Wrapper", if (det.hasGradleWrapper) if (det.hasGradleWrapperJar) "Mavjud (JAR bilan)" else "Wrapper skript bor (JAR yo'q)" else "Yo'q (setup-gradle ishlatiladi)")
                det.gradleVersion?.let { ProjectMetaLine("Gradle versiya", it) }
                det.agpVersion?.let { ProjectMetaLine("Android Gradle Plugin", it) }
                det.kotlinVersion?.let { ProjectMetaLine("Kotlin versiya", it) }
                det.javaVersion?.let { ProjectMetaLine("Java / JDK", it) }
                if (det.minSdk != null || det.compileSdk != null || det.targetSdk != null) {
                    ProjectMetaLine(
                        "Android SDK",
                        "min=${det.minSdk ?: "-"} / compile=${det.compileSdk ?: "-"} / target=${det.targetSdk ?: "-"}",
                    )
                }
                det.flutterConstraint?.let { ProjectMetaLine("Flutter / Dart SDK", it) }
                det.jsPackageManager?.let { pm ->
                    val expoTag = if (det.hasExpoConfig) " • Expo Prebuild" else ""
                    ProjectMetaLine("JS / React Native", "$pm$expoTag")
                }
                det.nodeVersion?.let { ProjectMetaLine("Node.js", it) }
                det.ndkVersion?.let { ProjectMetaLine("Android NDK", it) }
                det.cmakeVersion?.let { ProjectMetaLine("CMake", it) }
                if (det.hasCompose || det.hasXmlLayouts) {
                    val uiKinds = listOfNotNull(
                        if (det.hasCompose) "Jetpack Compose" else null,
                        if (det.hasXmlLayouts) "XML Layouts" else null,
                    ).joinToString(" + ")
                    ProjectMetaLine("UI texnologiyasi", uiKinds)
                }
                if (det.jniDirs.isNotEmpty()) {
                    ProjectMetaLine("JNI papkalari", det.jniDirs.joinToString(", "))
                }
                if (det.nativeLibraries.isNotEmpty()) {
                    ProjectMetaLine("Nativ kutubxonalar", det.nativeLibraries.joinToString(", "))
                }
                if (det.detectedAbis.isNotEmpty()) {
                    ProjectMetaLine("ABI filtrlari", det.detectedAbis.joinToString(", "))
                }

                if (det.candidateTargets.size > 1) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text("Aniqlangan nishon modullar:", style = MaterialTheme.typography.labelMedium)
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        det.candidateTargets.forEach { cand ->
                            FilterChip(
                                selected = cand.rootPath == det.projectRoot,
                                onClick = { onReanalyzeProject(activeProject, cand.rootPath) },
                                label = { Text("${cand.displayName} (${cand.rootPath.ifBlank { "/" }})") },
                            )
                        }
                    }
                }

                if (det.missingFiles.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text("Yetishmayotgan fayllar:", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                    det.missingFiles.forEach { mf ->
                        Text("• $mf", style = MonoTextStyle, color = MaterialTheme.colorScheme.error)
                    }
                }

                if (det.issues.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text("Aniqlangan muammolar va tekshiruvlar:", style = MaterialTheme.typography.titleSmall)
                    Spacer(modifier = Modifier.height(6.dp))
                    det.issues.forEach { issue ->
                        val issueColor = when (issue.severity) {
                            IssueSeverity.ERROR -> statusColors.error
                            IssueSeverity.WARNING -> statusColors.queued
                            IssueSeverity.INFO -> MaterialTheme.colorScheme.primary
                        }
                        val issueIcon = when (issue.severity) {
                            IssueSeverity.ERROR -> Icons.Rounded.ErrorOutline
                            IssueSeverity.WARNING -> Icons.Rounded.WarningAmber
                            IssueSeverity.INFO -> Icons.Rounded.Info
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = issueColor.copy(alpha = 0.1f),
                            border = BorderStroke(1.dp, issueColor.copy(alpha = 0.35f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Icon(issueIcon, contentDescription = null, tint = issueColor, modifier = Modifier.size(18.dp))
                                Column {
                                    Text(issue.titleUz, style = MaterialTheme.typography.labelLarge, color = issueColor)
                                    Text(issue.detailUz, style = MaterialTheme.typography.bodySmall)
                                    issue.suggestionUz?.let {
                                        Text("Tavsiya: $it", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                                    }
                                    if (issue.autoFixSafe) {
                                        Text(
                                            text = "Avtomatik xavfsiz tuzatish faol",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = statusColors.ready,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                if (det.recommendations.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text("Moslik tavsiyalari:", style = MaterialTheme.typography.titleSmall)
                    det.recommendations.forEach { rec ->
                        Text(
                            text = "• ${rec.toolName}: ${rec.detectedVersion ?: "?"} -> ${rec.recommendedVersion} (${rec.reasonUz})",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 2.dp),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { onReanalyzeProject(activeProject, null) },
                        enabled = !isReanalyzing,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("reanalyze_project_button"),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) {
                        if (isReanalyzing) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Qayta tahlil", maxLines = 1, softWrap = false, fontSize = 12.sp)
                    }

                    Button(
                        onClick = { onSendToBuildCenter(activeProject) },
                        enabled = det.isSupported,
                        modifier = Modifier
                            .weight(1.25f)
                            .height(48.dp)
                            .testTag("project_open_build_button"),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                    ) {
                        Icon(Icons.Rounded.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Build Markaziga", maxLines = 1, softWrap = false, fontSize = 13.sp)
                    }

                    IconButton(
                        onClick = { onDeleteProject(activeProject.id) },
                        modifier = Modifier.testTag("delete_project_button"),
                    ) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Loyihani o'chirish", tint = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

@Composable
private fun ProjectMetaLine(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = MonoTextStyle,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

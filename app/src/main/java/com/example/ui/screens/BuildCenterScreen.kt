package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.model.BuildMode
import com.example.domain.model.BuildRecord
import com.example.domain.model.BuildStage
import com.example.domain.model.CpuAbiOption
import com.example.domain.model.EcosystemType
import com.example.domain.model.ImportedProjectRecord
import com.example.domain.model.OutputFormat
import com.example.domain.model.ReleaseSigningSummary
import com.example.domain.model.RepoTargetMode
import com.example.ui.components.ForgeCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusBadge
import com.example.ui.components.formatByteSize
import com.example.ui.components.rememberStatusColors
import com.example.ui.components.stageColorFor
import com.example.ui.theme.MonoTextStyle
import com.example.ui.theme.ThemeMode
import com.example.ui.viewmodel.HomeUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BuildCenterScreen(
    uiState: HomeUiState,
    savedProjects: List<ImportedProjectRecord>,
    recentBuilds: List<BuildRecord>,
    signingSummary: ReleaseSigningSummary,
    hasToken: Boolean,
    themeMode: ThemeMode,
    onSelectProject: (ImportedProjectRecord) -> Unit,
    onZipPicked: (Uri) -> Unit,
    onSelectTargetRoot: (String) -> Unit,
    onOutputFormatChanged: (OutputFormat) -> Unit,
    onBuildModeChanged: (BuildMode) -> Unit,
    onFlavorChanged: (String?) -> Unit,
    onAbiChanged: (CpuAbiOption) -> Unit,
    onManualFrameworkChanged: (EcosystemType?) -> Unit,
    onCustomArgsChanged: (String) -> Unit,
    onFirebaseAutoToggled: (Boolean) -> Unit,
    onReleaseSigningToggled: (Boolean) -> Unit,
    onRepoTargetModeChanged: (RepoTargetMode) -> Unit,
    onTargetRepoNameChanged: (String) -> Unit,
    onBranchNameChanged: (String) -> Unit,
    onExistingRepoSelected: (String) -> Unit,
    onStartBuild: () -> Unit,
    onOpenBuildMonitor: (String) -> Unit,
    onOpenHistory: () -> Unit,
    onNavigateToSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val statusColors = rememberStatusColors(themeMode)
    var showAdvanced by remember { mutableStateOf(false) }
    var frameworkDropdownOpen by remember { mutableStateOf(false) }
    var repoDropdownOpen by remember { mutableStateOf(false) }
    var branchDropdownOpen by remember { mutableStateOf(false) }

    val zipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) onZipPicked(uri)
    }

    val activeBuild = recentBuilds.firstOrNull {
        it.stage in setOf(BuildStage.PREPARING, BuildStage.QUEUED, BuildStage.BUILDING, BuildStage.DOWNLOADING)
    }
    val latestBuild = recentBuilds.firstOrNull()

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SectionHeader(
            title = "Build Markazi",
            subtitle = "APK / AAB • Debug / Release • GitHub Actions",
            trailing = {
                OutlinedButton(
                    onClick = onOpenHistory,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Icon(Icons.Rounded.History, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Tarix", maxLines = 1, softWrap = false, fontSize = 12.sp)
                }
            },
        )

        if (activeBuild != null || latestBuild != null) {
            val target = activeBuild ?: latestBuild!!
            val c = stageColorFor(target.stage, statusColors, MaterialTheme.colorScheme.outline)
            Surface(
                onClick = { onOpenBuildMonitor(target.id) },
                shape = RoundedCornerShape(14.dp),
                color = c.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, c.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (activeBuild != null) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = c)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (activeBuild != null) "Faol build: ${target.projectName}" else "Oxirgi build: ${target.projectName}",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            text = "${target.stage.labelUz} • ${target.statusDetail}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "Monitorni ochish", tint = c)
                }
            }
        }

        // 1. Project Selection or Direct SAF ZIP Upload
        ForgeCard {
            Text("1. Loyihani tanlash yoki ZIP yuklash", style = MaterialTheme.typography.titleMedium)
            Text(
                text = "Kotlin, Java, Flutter (Dart), React Native / Expo va Android C++ / NDK loyihalari qo'llab-quvvatlanadi.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (savedProjects.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                Text("Saqlangan loyihalardan tanlang:", style = MaterialTheme.typography.labelMedium)
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    savedProjects.forEach { proj ->
                        FilterChip(
                            selected = uiState.selectedProjectId == proj.id,
                            onClick = { onSelectProject(proj) },
                            label = { Text("${proj.name} (${proj.inspection.detection.ecosystem.badge})") },
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            val inspection = uiState.inspection
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (inspection != null) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    )
                    .border(
                        1.5.dp,
                        if (inspection != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        RoundedCornerShape(14.dp),
                    )
                    .clickable(enabled = !uiState.isInspectingZip && !uiState.isStartingBuild) {
                        zipLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "*/*"))
                    }
                    .padding(14.dp)
                    .testTag("pick_zip_button"),
            ) {
                when {
                    uiState.isInspectingZip -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                            Text("ZIP xavfsizligi va loyiha tuzilmasi tahlil qilinmoqda...", style = MaterialTheme.typography.bodyMedium)
                        }
                    }

                    inspection == null -> {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(Icons.Rounded.CloudUpload, contentDescription = "ZIP tanlash", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(30.dp))
                            Text("Yangi .zip loyiha tanlash", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                            Text("Gradle, Pub, CMake va NDK avtomatik aniqlanadi", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }

                    else -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(Icons.Rounded.FolderZip, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(inspection.sourceFileName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    text = "${inspection.cleanedFileCount} fayl • ${formatByteSize(inspection.stagedZipBytes)} • SHA: ${inspection.zipSha256.take(10)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text("Almashtirish", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }

            if (!uiState.zipErrorMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.errorContainer) {
                    Row(modifier = Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                        Text(uiState.zipErrorMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                    }
                }
            }
        }

        // 2. Build Config
        val inspection = uiState.inspection
        if (inspection != null) {
            val det = inspection.detection
            val effectiveEco = uiState.config.manualFrameworkOverride ?: det.ecosystem

            ForgeCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("2. Build konfiguratsiyasi", style = MaterialTheme.typography.titleMedium)
                    StatusBadge(
                        text = effectiveEco.badge,
                        color = if (effectiveEco == EcosystemType.UNSUPPORTED) statusColors.error else statusColors.ready,
                    )
                }

                if (!det.blockingReason.isNullOrBlank() && uiState.config.manualFrameworkOverride == null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.errorContainer) {
                        Text(
                            text = det.blockingReason,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }

                if (det.candidateTargets.size > 1) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text("Modul / Nishon papka:", style = MaterialTheme.typography.labelMedium)
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        det.candidateTargets.forEach { cand ->
                            FilterChip(
                                selected = cand.rootPath == uiState.config.selectedTargetRoot,
                                onClick = { onSelectTargetRoot(cand.rootPath) },
                                label = { Text("${cand.displayName} (${cand.rootPath.ifBlank { "/" }})") },
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Text("Chiqish formati", style = MaterialTheme.typography.labelMedium)
                Spacer(modifier = Modifier.height(6.dp))
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    OutputFormat.entries.forEachIndexed { idx, fmt ->
                        val enabled = if (fmt == OutputFormat.AAB) effectiveEco.supportsAab else effectiveEco.supportsApk
                        SegmentedButton(
                            selected = uiState.config.outputFormat == fmt,
                            onClick = { onOutputFormatChanged(fmt) },
                            enabled = enabled,
                            shape = SegmentedButtonDefaults.itemShape(idx, OutputFormat.entries.size),
                            modifier = Modifier.testTag("format_${fmt.name.lowercase()}"),
                        ) {
                            Text(fmt.label, maxLines = 1, softWrap = false, fontSize = 13.sp)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Text("Build rejimi", style = MaterialTheme.typography.labelMedium)
                Spacer(modifier = Modifier.height(6.dp))
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    BuildMode.entries.forEachIndexed { idx, mode ->
                        SegmentedButton(
                            selected = uiState.config.buildMode == mode,
                            onClick = { onBuildModeChanged(mode) },
                            shape = SegmentedButtonDefaults.itemShape(idx, BuildMode.entries.size),
                            modifier = Modifier.testTag("mode_${mode.name.lowercase()}"),
                        ) {
                            Text(mode.label, maxLines = 1, softWrap = false, fontSize = 13.sp)
                        }
                    }
                }

                if (uiState.config.buildMode == BuildMode.RELEASE) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (signingSummary.isConfigured && uiState.config.useReleaseSigning) {
                            MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f)
                        } else {
                            statusColors.queued.copy(alpha = 0.12f)
                        },
                        border = BorderStroke(
                            1.dp,
                            if (signingSummary.isConfigured && uiState.config.useReleaseSigning) {
                                MaterialTheme.colorScheme.tertiary.copy(alpha = 0.5f)
                            } else {
                                statusColors.queued.copy(alpha = 0.5f)
                            },
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(Icons.Rounded.Key, contentDescription = null, tint = if (signingSummary.isConfigured) statusColors.ready else statusColors.queued)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (signingSummary.isConfigured) "Release Keystore (${signingSummary.keyAlias})" else "Release Keystore sozlanmagan",
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = if (signingSummary.isConfigured) "GitHub Secrets orqali imzolanadi" else "Unsigned Release bo'ladi",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (signingSummary.isConfigured) {
                                Switch(checked = uiState.config.useReleaseSigning, onCheckedChange = onReleaseSigningToggled)
                            } else {
                                TextButton(onClick = onNavigateToSettings) { Text("Sozlash") }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                val firebaseEnabled = uiState.config.attachFirebaseAuto
                Surface(
                    onClick = { onFirebaseAutoToggled(!firebaseEnabled) },
                    shape = RoundedCornerShape(12.dp),
                    color = if (firebaseEnabled) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    border = BorderStroke(1.dp, if (firebaseEnabled) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("firebase_auto_card"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.LocalFireDepartment, contentDescription = null, tint = if (firebaseEnabled) MaterialTheme.colorScheme.secondary else statusColors.queued)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Firebase ulash (Avtomatik)", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = uiState.bundledFirebase?.let { "${it.projectId} (${it.packageName})" } ?: "google-services.json avtomatik qo'shiladi",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = firebaseEnabled,
                            onCheckedChange = onFirebaseAutoToggled,
                            modifier = Modifier.testTag("firebase_auto_switch"),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Text("GitHub Public repozitoriy va Branch", style = MaterialTheme.typography.labelMedium)
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RepoTargetMode.entries.forEach { mode ->
                        FilterChip(
                            selected = uiState.config.repoTargetMode == mode,
                            onClick = { onRepoTargetModeChanged(mode) },
                            label = {
                                Text(if (mode == RepoTargetMode.CREATE_NEW_PUBLIC) "Yangi Public repo" else "Mavjud Public repo")
                            },
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))

                if (uiState.config.repoTargetMode == RepoTargetMode.CREATE_NEW_PUBLIC) {
                    OutlinedTextField(
                        value = uiState.config.targetRepoName,
                        onValueChange = onTargetRepoNameChanged,
                        label = { Text("Yangi Public repozitoriy nomi") },
                        leadingIcon = { Icon(Icons.Rounded.Public, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("repo_name_input"),
                    )
                } else {
                    ExposedDropdownMenuBox(
                        expanded = repoDropdownOpen,
                        onExpandedChange = { repoDropdownOpen = !repoDropdownOpen },
                    ) {
                        OutlinedTextField(
                            value = uiState.config.existingRepoFullName ?: "Public repozitoriy tanlang",
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Mavjud Public repozitoriy") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = repoDropdownOpen) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable),
                        )
                        ExposedDropdownMenu(
                            expanded = repoDropdownOpen,
                            onDismissRequest = { repoDropdownOpen = false },
                        ) {
                            uiState.availablePublicRepos.forEach { repo ->
                                DropdownMenuItem(
                                    text = { Text(repo.fullName) },
                                    onClick = {
                                        onExistingRepoSelected(repo.fullName)
                                        repoDropdownOpen = false
                                    },
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    if (uiState.availableBranches.isNotEmpty()) {
                        ExposedDropdownMenuBox(
                            expanded = branchDropdownOpen,
                            onExpandedChange = { branchDropdownOpen = !branchDropdownOpen },
                        ) {
                            OutlinedTextField(
                                value = uiState.config.branchName,
                                onValueChange = onBranchNameChanged,
                                label = { Text("Branch nomi") },
                                leadingIcon = { Icon(Icons.Rounded.AccountTree, contentDescription = null) },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = branchDropdownOpen) },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .menuAnchor(MenuAnchorType.PrimaryNotEditable),
                            )
                            ExposedDropdownMenu(
                                expanded = branchDropdownOpen,
                                onDismissRequest = { branchDropdownOpen = false },
                            ) {
                                uiState.availableBranches.forEach { br ->
                                    DropdownMenuItem(
                                        text = { Text(br.name) },
                                        onClick = {
                                            onBranchNameChanged(br.name)
                                            branchDropdownOpen = false
                                        },
                                    )
                                }
                            }
                        }
                    } else {
                        OutlinedTextField(
                            value = uiState.config.branchName,
                            onValueChange = onBranchNameChanged,
                            label = { Text("Branch nomi") },
                            leadingIcon = { Icon(Icons.Rounded.AccountTree, contentDescription = null) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                TextButton(onClick = { showAdvanced = !showAdvanced }, modifier = Modifier.fillMaxWidth()) {
                    Icon(if (showAdvanced) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (showAdvanced) "Qo'shimcha sozlamalarni yopish" else "Qo'shimcha sozlamalar (ABI, Flavor, Ekotizim)")
                }

                AnimatedVisibility(visible = showAdvanced) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        HorizontalDivider()
                        if (det.detectedFlavors.isNotEmpty() && effectiveEco.supportsFlavors) {
                            Text("Product Flavors", style = MaterialTheme.typography.labelMedium)
                            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = uiState.config.selectedFlavor.isNullOrBlank(),
                                    onClick = { onFlavorChanged(null) },
                                    label = { Text("Standart") },
                                )
                                det.detectedFlavors.forEach { flavor ->
                                    FilterChip(
                                        selected = uiState.config.selectedFlavor == flavor,
                                        onClick = { onFlavorChanged(flavor) },
                                        label = { Text(flavor) },
                                    )
                                }
                            }
                        }

                        Text("CPU Arxitekturasi (ABI)", style = MaterialTheme.typography.labelMedium)
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CpuAbiOption.entries.forEach { abi ->
                                FilterChip(
                                    selected = uiState.config.selectedAbi == abi,
                                    onClick = { onAbiChanged(abi) },
                                    label = { Text(abi.label) },
                                )
                            }
                        }

                        ExposedDropdownMenuBox(
                            expanded = frameworkDropdownOpen,
                            onExpandedChange = { frameworkDropdownOpen = !frameworkDropdownOpen },
                        ) {
                            OutlinedTextField(
                                value = uiState.config.manualFrameworkOverride?.displayName ?: "Avtomatik (${det.ecosystem.badge})",
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("Ekotizimni qo'lda tanlash") },
                                leadingIcon = { Icon(Icons.Rounded.Code, contentDescription = null) },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = frameworkDropdownOpen) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .menuAnchor(MenuAnchorType.PrimaryNotEditable),
                            )
                            ExposedDropdownMenu(expanded = frameworkDropdownOpen, onDismissRequest = { frameworkDropdownOpen = false }) {
                                DropdownMenuItem(
                                    text = { Text("Avtomatik aniqlash (${det.ecosystem.badge})") },
                                    onClick = {
                                        onManualFrameworkChanged(null)
                                        frameworkDropdownOpen = false
                                    },
                                )
                                EcosystemType.entries.filter { it != EcosystemType.UNSUPPORTED }.forEach { eco ->
                                    DropdownMenuItem(
                                        text = { Text(eco.displayName) },
                                        onClick = {
                                            onManualFrameworkChanged(eco)
                                            frameworkDropdownOpen = false
                                        },
                                    )
                                }
                            }
                        }

                        OutlinedTextField(
                            value = uiState.config.customBuildArgs,
                            onValueChange = onCustomArgsChanged,
                            label = { Text("Qo'shimcha xavfsiz bayroqlar (ixtiyoriy)") },
                            placeholder = { Text("--info --build-cache") },
                            singleLine = true,
                            textStyle = MonoTextStyle,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                if (!hasToken) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
                        Text("Build boshlash uchun Sozlamalarda GitHub PAT kiriting.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                val canBuild = hasToken &&
                    !uiState.isStartingBuild &&
                    effectiveEco != EcosystemType.UNSUPPORTED &&
                    (det.isSupported || uiState.config.manualFrameworkOverride != null)

                Button(
                    onClick = onStartBuild,
                    enabled = canBuild,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("build_apk_button"),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    if (uiState.isStartingBuild) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.5.dp, color = MaterialTheme.colorScheme.onPrimary)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("Yuborilmoqda...")
                    } else {
                        Icon(Icons.Rounded.RocketLaunch, contentDescription = null)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text("BUILD (${uiState.config.outputFormat.extension.uppercase()} • ${uiState.config.buildMode.label})")
                    }
                }
            }
        }
    }
}

package com.example.ui.screens

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.BuildCircle
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.model.BuildRecord
import com.example.domain.model.BuildStage
import com.example.ui.components.ForgeCard
import com.example.ui.components.StatusBadge
import com.example.ui.components.formatDurationSeconds
import com.example.ui.components.rememberStatusColors
import com.example.ui.components.stageColorFor
import com.example.ui.theme.MonoTextStyle
import com.example.ui.theme.TerminalBgDark
import com.example.ui.theme.TerminalTextDark
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.delay

@Composable
fun BuildMonitorScreen(
    record: BuildRecord?,
    themeMode: ThemeMode,
    onBack: () -> Unit,
    onRefresh: (String) -> Unit,
    onCancelBuild: (BuildRecord) -> Unit,
    onOpenResults: (String) -> Unit,
    onOpenDiagnostics: (String) -> Unit,
    onRetryBuild: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val statusColors = rememberStatusColors(themeMode)
    var showCancelConfirm by remember { mutableStateOf(false) }

    val isRunning = record?.stage in setOf(
        BuildStage.PREPARING,
        BuildStage.QUEUED,
        BuildStage.BUILDING,
        BuildStage.DOWNLOADING,
    )

    var liveElapsedSec by remember(record?.id, record?.createdAtEpochMs) {
        mutableLongStateOf(0L)
    }
    LaunchedEffect(record?.id, isRunning) {
        while (isRunning && record != null) {
            liveElapsedSec = ((System.currentTimeMillis() - record.createdAtEpochMs) / 1000L).coerceAtLeast(0L)
            delay(1000L)
        }
    }

    if (record == null) {
        Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Faol build tanlanmagan", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "Yangi build boshlash uchun Bosh sahifaga o'ting yoki Tarixdan buildni oching.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(onClick = onBack) {
                    Text("Bosh sahifaga qaytish")
                }
            }
        }
        return
    }

    val stageColor = stageColorFor(record.stage, statusColors, MaterialTheme.colorScheme.onSurfaceVariant)

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Ortga")
                }
                Column {
                    Text(record.projectName, style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = "${record.ecosystem.badge} • ${record.outputFormat.extension.uppercase()} (${record.variantLabel})",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row {
                IconButton(
                    onClick = { onRefresh(record.id) },
                    modifier = Modifier.testTag("refresh_build_button"),
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Holatni yangilash")
                }
                val ghUrl = record.workflowHtmlUrl ?: record.repoUrl
                if (ghUrl.isNotBlank()) {
                    IconButton(
                        onClick = {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ghUrl)))
                        },
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "GitHub'da ko'rish")
                    }
                }
            }
        }

        // Real-time Status Card
        ForgeCard(borderColor = stageColor.copy(alpha = 0.5f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Haqiqiy vaqt holati", style = MaterialTheme.typography.titleMedium)
                StatusBadge(text = record.statusTitle.ifBlank { record.stage.labelUz }, color = stageColor)
            }
            Spacer(modifier = Modifier.height(10.dp))

            if (isRunning) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape),
                    color = stageColor,
                )
                Spacer(modifier = Modifier.height(10.dp))
            }

            Text(record.statusDetail, style = MaterialTheme.typography.bodyMedium)

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(10.dp))

            val displayedDuration = if (isRunning) {
                formatDurationSeconds(liveElapsedSec)
            } else {
                formatDurationSeconds(record.durationSeconds ?: record.completedAtEpochMs?.let { (it - record.createdAtEpochMs) / 1000L })
            }

            MetaRow("Repozitoriy", record.repoFullName.ifBlank { "Tayyorlanmoqda..." })
            MetaRow("Branch", record.targetBranch.ifBlank { "main" })
            record.headCommitSha?.takeIf { it.isNotBlank() }?.let { sha ->
                MetaRow("Commit SHA", sha.take(8))
            }
            MetaRow("Workflow", record.workflowName.ifBlank { "-" })
            MetaRow("Run ID", record.workflowRunId?.let { "#$it" } ?: "Kutilmoqda")
            MetaRow("Davomiyligi", displayedDuration)
            MetaRow("Imzolash", record.signingStatus.labelUz)
            if (record.retryCount > 0) {
                MetaRow("Avto-qayta urinishlar", "${record.retryCount}/${record.maxRetries}")
            }
            record.startedAtIso?.let { MetaRow("Boshlangan vaqt", it) }
            record.completedAtIso?.let { MetaRow("Tugagan vaqt", it) }
        }

        if (record.repairHistory.isNotEmpty()) {
            ForgeCard(borderColor = statusColors.ready.copy(alpha = 0.4f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.BuildCircle, contentDescription = null, tint = statusColors.ready)
                    Text("Avtomatik tuzatishlar (${record.repairHistory.size})", style = MaterialTheme.typography.titleMedium)
                }
                Spacer(modifier = Modifier.height(8.dp))
                record.repairHistory.forEach { repair ->
                    Column(modifier = Modifier.padding(vertical = 4.dp)) {
                        Text(repair.kind.labelUz, style = MaterialTheme.typography.labelLarge, color = statusColors.ready)
                        Text(repair.filePath, style = MonoTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(repair.descriptionUz, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        // Action buttons based on state
        if (isRunning && record.workflowRunId != null) {
            OutlinedButton(
                onClick = { showCancelConfirm = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("cancel_build_button"),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Icon(Icons.Rounded.Cancel, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Buildni bekor qilish")
            }
        }

        if (record.stage == BuildStage.READY && record.artifact != null) {
            Button(
                onClick = { onOpenResults(record.id) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("open_results_button"),
                colors = ButtonDefaults.buttonColors(containerColor = statusColors.ready),
            ) {
                Icon(Icons.Rounded.Verified, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Natijani ochish (${record.outputFormat.extension.uppercase()})")
            }
        }

        if (record.stage == BuildStage.FAILED) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = { onOpenDiagnostics(record.id) },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("open_diagnostics_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Icon(Icons.Rounded.BugReport, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Diagnostika va Log")
                }
                if (record.diagnostic?.isRetryable == true) {
                    OutlinedButton(
                        onClick = onRetryBuild,
                        modifier = Modifier
                            .weight(0.8f)
                            .height(48.dp),
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Qayta urinish")
                    }
                }
            }
        }

        // Job & Step Timeline
        if (record.jobs.isNotEmpty()) {
            ForgeCard {
                Text("GitHub Actions bosqichlari", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(10.dp))
                record.jobs.forEach { job ->
                    Text(
                        text = "Job: ${job.name} (${job.conclusion ?: job.status})",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    job.steps.forEach { step ->
                        val stepColor = when {
                            step.conclusion == "success" -> statusColors.ready
                            step.conclusion == "failure" -> statusColors.error
                            step.status == "in_progress" -> statusColors.building
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        val stepIcon = when {
                            step.conclusion == "success" -> Icons.Rounded.CheckCircle
                            step.conclusion == "failure" -> Icons.Rounded.ErrorOutline
                            else -> Icons.Rounded.HourglassTop
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = stepIcon,
                                contentDescription = null,
                                tint = stepColor,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = "${step.number}. ${step.translatedName}",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }

        // Live / Recent Log Preview
        val logPreview = record.diagnostic?.rootErrorMessage ?: record.fullLog
        if (!logPreview.isNullOrBlank()) {
            ForgeCard {
                Text("Build loglari", style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 90.dp, max = 220.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(TerminalBgDark)
                        .padding(12.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = logPreview,
                        style = MonoTextStyle.copy(color = TerminalTextDark),
                    )
                }
            }
        }
    }

    if (showCancelConfirm) {
        AlertDialog(
            onDismissRequest = { showCancelConfirm = false },
            title = { Text("Buildni bekor qilish") },
            text = { Text("GitHub Actions serveridagi faol build jarayonini to'xtatmoqchimisiz?") },
            confirmButton = {
                Button(
                    onClick = {
                        showCancelConfirm = false
                        onCancelBuild(record)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("Ha, bekor qilish")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCancelConfirm = false }) {
                    Text("Yo'q")
                }
            },
        )
    }
}

@Composable
private fun MetaRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
        )
    }
}

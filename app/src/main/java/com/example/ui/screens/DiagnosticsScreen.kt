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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.model.BuildRecord
import com.example.ui.components.ForgeCard
import com.example.ui.components.StatusBadge
import com.example.ui.components.rememberStatusColors
import com.example.ui.theme.MonoTextStyle
import com.example.ui.theme.TerminalBgDark
import com.example.ui.theme.TerminalTextDark
import com.example.ui.theme.ThemeMode

@Composable
fun DiagnosticsScreen(
    record: BuildRecord?,
    themeMode: ThemeMode,
    onBack: () -> Unit,
    onCopyLog: () -> Unit,
    onRetryBuild: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)

    val clipboard = LocalClipboardManager.current
    val statusColors = rememberStatusColors(themeMode)

    if (record == null) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            OutlinedButton(onClick = onBack) { Text("Ortga qaytish") }
        }
        return
    }

    val diag = record.diagnostic
    val rootLogText = diag?.rootErrorMessage ?: record.statusDetail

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
                Text("Xato Diagnostikasi", style = MaterialTheme.typography.titleLarge)
                Text(
                    text = record.projectName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (diag != null) {
            ForgeCard(borderColor = statusColors.error.copy(alpha = 0.5f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Rounded.BugReport, contentDescription = null, tint = statusColors.error)
                        Text("Tahlil natijasi", style = MaterialTheme.typography.titleMedium)
                    }
                    StatusBadge(text = diag.category.labelUz, color = statusColors.error)
                }

                Spacer(modifier = Modifier.height(10.dp))

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Text(
                        text = "Manba: ${diag.source.labelUz}",
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }

                if (!diag.failingTaskOrStep.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Xato bergan vazifa: ${diag.failingTaskOrStep}",
                        style = MonoTextStyle,
                        fontWeight = FontWeight.SemiBold,
                        color = statusColors.error,
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                Text(diag.explanationUz, style = MaterialTheme.typography.bodyMedium)

                if (diag.affectedFiles.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text("Tegishli fayllar:", style = MaterialTheme.typography.titleSmall)
                    Spacer(modifier = Modifier.height(4.dp))
                    diag.affectedFiles.forEach { file ->
                        Text(
                            text = "• $file",
                            style = MonoTextStyle,
                            color = statusColors.error,
                            modifier = Modifier.padding(vertical = 1.dp),
                        )
                    }
                }

                if (diag.autoFixSafe) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = statusColors.ready.copy(alpha = 0.12f),
                    ) {
                        Text(
                            text = "Xavfsiz avtomatik tuzatish: ${diag.autoRepairKind?.labelUz ?: "qayta build qilish orqali hal qilinadi"}.",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }

                if (record.repairHistory.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text("Qo'llangan avtomatik tuzatishlar:", style = MaterialTheme.typography.titleSmall)
                    Spacer(modifier = Modifier.height(4.dp))
                    record.repairHistory.forEach { repair ->
                        Text(
                            text = "• [${repair.filePath}] ${repair.descriptionUz}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 2.dp),
                        )
                    }
                }

                if (diag.suggestionsUz.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("Tavsiya etilgan yechimlar:", style = MaterialTheme.typography.titleSmall)
                    Spacer(modifier = Modifier.height(6.dp))
                    diag.suggestionsUz.forEach { tip ->
                        Row(
                            modifier = Modifier.padding(vertical = 3.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircleOutline,
                                contentDescription = null,
                                tint = statusColors.ready,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(tip, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }

        ForgeCard {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.Terminal, contentDescription = null, tint = statusColors.error)
                Text("Xato jurnali (Log)", style = MaterialTheme.typography.titleMedium)
            }
            Spacer(modifier = Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 300.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(TerminalBgDark)
                    .padding(12.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                SelectionContainer {
                    Text(
                        text = rootLogText,
                        style = MonoTextStyle.copy(color = TerminalTextDark),
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = {
                        val payload = buildString {
                            appendLine(rootLogText)
                            val full = record.fullLog
                            if (!full.isNullOrBlank() && full != rootLogText) {
                                appendLine("\n--- To'liq log (oxirgi qismi) ---")
                                append(full)
                            }
                        }
                        clipboard.setText(AnnotatedString(payload))
                        onCopyLog()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("copy_error_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Xatoni nusxalash", maxLines = 1, softWrap = false, fontSize = 13.sp)
                }

                if (diag?.isRetryable == true) {
                    OutlinedButton(
                        onClick = onRetryBuild,
                        modifier = Modifier
                            .weight(0.85f)
                            .height(48.dp),
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Qayta urinish", maxLines = 1, softWrap = false, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

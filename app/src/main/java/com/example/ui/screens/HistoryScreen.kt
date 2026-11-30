package com.example.ui.screens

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.BuildRecord
import com.example.domain.model.BuildStage
import com.example.ui.components.ForgeCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusBadge
import com.example.ui.components.formatByteSize
import com.example.ui.components.formatDurationSeconds
import com.example.ui.components.formatEpochDate
import com.example.ui.components.rememberStatusColors
import com.example.ui.components.stageColorFor
import com.example.ui.theme.ThemeMode
import com.example.ui.viewmodel.HistoryFilter
import com.example.ui.viewmodel.HistoryUiState

@Composable
fun HistoryScreen(
    uiState: HistoryUiState,
    themeMode: ThemeMode,
    onFilterChanged: (HistoryFilter) -> Unit,
    onOpenBuildMonitor: (String) -> Unit,
    onOpenResults: (String) -> Unit,
    onOpenDiagnostics: (String) -> Unit,
    onDeleteRecord: (String) -> Unit,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val statusColors = rememberStatusColors(themeMode)

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Orqaga")
                }
            }
            SectionHeader(
                title = "Build Tarixi",
                subtitle = "Avvalgi buildlar, natijalar va xato jurnallari",
                modifier = Modifier.weight(1f),
            )
        }

        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            HistoryFilter.entries.forEach { filter ->
                FilterChip(
                    selected = uiState.filter == filter,
                    onClick = { onFilterChanged(filter) },
                    label = { Text(filter.labelUz) },
                )
            }
        }

        if (uiState.builds.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(46.dp),
                    )
                    Text("Build tarixi bo'sh", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "Bosh sahifadan birinchi loyihani build qilganingizda tarix shu yerda saqlanadi.",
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
                items(uiState.builds, key = { it.id }) { rec ->
                    HistoryBuildCard(
                        record = rec,
                        stageColor = stageColorFor(rec.stage, statusColors, MaterialTheme.colorScheme.onSurfaceVariant),
                        onOpenMonitor = { onOpenBuildMonitor(rec.id) },
                        onOpenResults = { onOpenResults(rec.id) },
                        onOpenDiagnostics = { onOpenDiagnostics(rec.id) },
                        onDelete = { onDeleteRecord(rec.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun HistoryBuildCard(
    record: BuildRecord,
    stageColor: androidx.compose.ui.graphics.Color,
    onOpenMonitor: () -> Unit,
    onOpenResults: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onDelete: () -> Unit,
) {
    ForgeCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = record.projectName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${record.ecosystem.badge} • ${record.outputFormat.extension.uppercase()} (${record.variantLabel})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            StatusBadge(text = record.stage.labelUz, color = stageColor)
        }

        Spacer(modifier = Modifier.height(8.dp))

        val dur = formatDurationSeconds(
            record.durationSeconds ?: record.completedAtEpochMs?.let { (it - record.createdAtEpochMs) / 1000L },
        )
        Text(
            text = "Sana: ${formatEpochDate(record.createdAtEpochMs)} • Vaqt: $dur",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (record.artifact != null) {
            Text(
                text = "Artifact: ${record.artifact.fileName} (${formatByteSize(record.artifact.sizeBytes)})",
                style = MaterialTheme.typography.bodySmall,
                color = stageColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = onOpenMonitor,
                modifier = Modifier
                    .weight(1f)
                    .height(42.dp),
                shape = RoundedCornerShape(10.dp),
            ) {
                Icon(Icons.Rounded.Visibility, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Jarayon")
            }

            if (record.stage == BuildStage.READY && record.artifact != null) {
                OutlinedButton(
                    onClick = onOpenResults,
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Icon(Icons.Rounded.Verified, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Natija")
                }
            } else if (record.stage == BuildStage.FAILED) {
                OutlinedButton(
                    onClick = onOpenDiagnostics,
                    modifier = Modifier
                        .weight(1f)
                        .height(42.dp),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Icon(Icons.Rounded.BugReport, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Loglar")
                }
            }

            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "Tarixdan o'chirish",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

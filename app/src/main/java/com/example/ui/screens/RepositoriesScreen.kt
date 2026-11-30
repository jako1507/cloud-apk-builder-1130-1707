package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.FolderOff
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.remote.GitHubRepo
import com.example.data.repository.GitHubBuildRepository
import com.example.ui.components.ForgeCard
import com.example.ui.components.SectionHeader
import com.example.ui.theme.MonoTextStyle
import com.example.ui.viewmodel.ReposListState
import com.example.ui.viewmodel.RepositoriesUiState

@Composable
fun RepositoriesScreen(
    uiState: RepositoriesUiState,
    hasToken: Boolean,
    onRefresh: () -> Unit,
    onSearchChanged: (String) -> Unit,
    onToggleCloudFilter: (Boolean) -> Unit,
    onCheckWorkflowStatus: (GitHubRepo) -> Unit,
    onDeleteRepository: (GitHubRepo) -> Unit,
    onNavigateToSettings: () -> Unit,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var repoPendingDelete by remember { mutableStateOf<GitHubRepo?>(null) }

    LaunchedEffect(hasToken) {
        if (hasToken && uiState.listState is ReposListState.Idle) {
            onRefresh()
        }
    }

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
                title = "Public Repozitoriylar",
                subtitle = "Faqat ommaviy (Public) GitHub repozitoriylar va workflow holati",
                modifier = Modifier.weight(1f),
                trailing = {
                    IconButton(
                        onClick = onRefresh,
                        enabled = hasToken && uiState.listState !is ReposListState.Loading,
                        modifier = Modifier.testTag("refresh_repos_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Ro'yxatni yangilash",
                        )
                    }
                },
            )
        }

        if (!hasToken) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                ForgeCard {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(40.dp),
                        )
                        Text(
                            text = "GitHub ulanmagan",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = "Public repozitoriylar ro'yxati va workflow holatini ko'rish uchun Sozlamalardan GitHub PAT ulang.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        Button(onClick = onNavigateToSettings) {
                            Text("Sozlamalarga o'tish")
                        }
                    }
                }
            }
            return
        }

        OutlinedTextField(
            value = uiState.searchQuery,
            onValueChange = onSearchChanged,
            placeholder = { Text("Public repozitoriy bo'yicha qidirish...") },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("repo_search_input"),
        )

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = !uiState.onlyCloudBuilderRepos,
                onClick = { onToggleCloudFilter(false) },
                label = { Text("Barcha Public") },
            )
            FilterChip(
                selected = uiState.onlyCloudBuilderRepos,
                onClick = { onToggleCloudFilter(true) },
                label = { Text("Cloud APK Builder") },
            )
        }

        when (val listState = uiState.listState) {
            ReposListState.Idle, ReposListState.Loading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator()
                        Text(
                            text = "Public repozitoriylar yuklanmoqda...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            is ReposListState.Error -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    ForgeCard(borderColor = MaterialTheme.colorScheme.error.copy(alpha = 0.5f)) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(36.dp),
                            )
                            Text(listState.message, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                            Button(onClick = onRefresh) { Text("Qayta yuklash") }
                        }
                    }
                }
            }

            is ReposListState.Success -> {
                val filtered = remember(listState.repos, uiState.searchQuery, uiState.onlyCloudBuilderRepos) {
                    listState.repos.filter { repo ->
                        val matchesQuery = uiState.searchQuery.isBlank() ||
                            repo.name.contains(uiState.searchQuery, ignoreCase = true) ||
                            repo.description.orEmpty().contains(uiState.searchQuery, ignoreCase = true)
                        val matchesFilter = !uiState.onlyCloudBuilderRepos ||
                            (repo.description?.contains("Cloud APK Builder", ignoreCase = true) == true)
                        matchesQuery && matchesFilter
                    }
                }

                if (filtered.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FolderOff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(44.dp),
                            )
                            Text("Mos Public repozitoriy topilmadi", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "Yangi build yaratganingizda Public repozitoriylar shu yerda ko'rinadi.",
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
                        items(filtered, key = { it.id }) { repo ->
                            val isDeleting = uiState.deletingRepoFullName == repo.fullName
                            val isCheckingWf = uiState.checkingWorkflowRepo == repo.fullName
                            val latestRun = uiState.latestRunsByRepo[repo.fullName]
                            val isCloudBuilderRepo = repo.description == GitHubBuildRepository.REPO_TAG_DESCRIPTION ||
                                repo.description?.contains("Cloud APK Builder", ignoreCase = true) == true

                            ForgeCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = repo.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = repo.fullName,
                                            style = MonoTextStyle,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Icon(Icons.Rounded.Public, contentDescription = null, modifier = Modifier.size(13.dp))
                                            Text("Public", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }

                                if (!repo.description.isNullOrBlank()) {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = repo.description,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }

                                if (isCloudBuilderRepo || !repo.createdAt.isNullOrBlank()) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        if (isCloudBuilderRepo) {
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = MaterialTheme.colorScheme.tertiaryContainer,
                                            ) {
                                                Text(
                                                    text = "Cloud APK Builder",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                                )
                                            }
                                        }
                                        repo.createdAt?.take(10)?.let { dt ->
                                            Text(
                                                text = "Yaratilgan: $dt",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }

                                if (latestRun != null) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 10.dp, vertical = 6.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = "Oxirgi Run #${latestRun.runNumber}: ${latestRun.conclusion ?: latestRun.status}",
                                                style = MonoTextStyle,
                                            )
                                            if (latestRun.htmlUrl.isNotBlank()) {
                                                TextButton(
                                                    onClick = {
                                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(latestRun.htmlUrl)))
                                                    },
                                                ) {
                                                    Text("Actions", fontSize = 12.sp)
                                                }
                                            }
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.height(10.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            if (repo.htmlUrl.isNotBlank()) {
                                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(repo.htmlUrl)))
                                            }
                                        },
                                        modifier = Modifier
                                            .weight(0.85f)
                                            .height(42.dp),
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 8.dp),
                                    ) {
                                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("GitHub", maxLines = 1, softWrap = false, fontSize = 12.sp)
                                    }

                                    OutlinedButton(
                                        onClick = { onCheckWorkflowStatus(repo) },
                                        enabled = !isCheckingWf,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(42.dp),
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 8.dp),
                                    ) {
                                        if (isCheckingWf) {
                                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                        } else {
                                            Icon(Icons.Rounded.PlayCircleOutline, contentDescription = null, modifier = Modifier.size(15.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Workflow", maxLines = 1, softWrap = false, fontSize = 12.sp)
                                        }
                                    }

                                    OutlinedButton(
                                        onClick = { repoPendingDelete = repo },
                                        enabled = !isDeleting,
                                        modifier = Modifier
                                            .weight(0.9f)
                                            .height(42.dp)
                                            .testTag("delete_repo_${repo.name}"),
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                        contentPadding = PaddingValues(horizontal = 8.dp),
                                    ) {
                                        if (isDeleting) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(15.dp),
                                                strokeWidth = 2.dp,
                                                color = MaterialTheme.colorScheme.error,
                                            )
                                        } else {
                                            Icon(Icons.Rounded.DeleteForever, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("O'chirish", maxLines = 1, softWrap = false, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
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

    val targetRepo = repoPendingDelete
    if (targetRepo != null) {
        var confirmTypedName by remember(targetRepo.id) { mutableStateOf("") }
        val isConfirmedMatch = confirmTypedName.trim() == targetRepo.name || confirmTypedName.trim() == targetRepo.fullName
        AlertDialog(
            onDismissRequest = { repoPendingDelete = null },
            icon = {
                Icon(Icons.Rounded.DeleteForever, contentDescription = null, tint = MaterialTheme.colorScheme.error)
            },
            title = { Text("Repozitoriyni butunlay o'chirish") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Diqqat! '${targetRepo.fullName}' Public repozitoriysi va uning barcha GitHub Actions artifactlari butunlay o'chiriladi. Tasdiqlash uchun repozitoriy nomini kiriting:",
                    )
                    OutlinedTextField(
                        value = confirmTypedName,
                        onValueChange = { confirmTypedName = it },
                        label = { Text(targetRepo.name) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("confirm_delete_name_input"),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        repoPendingDelete = null
                        onDeleteRepository(targetRepo)
                    },
                    enabled = isConfirmedMatch,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.testTag("confirm_delete_button"),
                ) {
                    Text("Ha, o'chirish")
                }
            },
            dismissButton = {
                TextButton(onClick = { repoPendingDelete = null }) {
                    Text("Bekor qilish")
                }
            },
        )
    }
}

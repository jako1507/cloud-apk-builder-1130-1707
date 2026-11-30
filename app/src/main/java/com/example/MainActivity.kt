package com.example

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.di.AppContainer
import com.example.domain.model.OutputFormat
import com.example.ui.screens.ArtifactsScreen
import com.example.ui.screens.BuildCenterScreen
import com.example.ui.screens.BuildMonitorScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.DiagnosticsScreen
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.ProjectsScreen
import com.example.ui.screens.RepositoriesScreen
import com.example.ui.screens.ResultsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.CloudApkBuilderTheme
import com.example.ui.viewmodel.ArtifactsViewModel
import com.example.ui.viewmodel.HistoryViewModel
import com.example.ui.viewmodel.HomeBuildViewModel
import com.example.ui.viewmodel.ProjectsViewModel
import com.example.ui.viewmodel.RepositoriesViewModel
import com.example.ui.viewmodel.SettingsViewModel
import java.io.File

private enum class TopDestination(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
) {
    DASHBOARD(
        route = "dashboard",
        label = "Asosiy",
        selectedIcon = Icons.Rounded.Dashboard,
        unselectedIcon = Icons.Outlined.Dashboard,
        testTag = "nav_dashboard",
    ),
    PROJECTS(
        route = "projects",
        label = "Loyihalar",
        selectedIcon = Icons.Rounded.FolderZip,
        unselectedIcon = Icons.Outlined.FolderZip,
        testTag = "nav_projects",
    ),
    BUILD_CENTER(
        route = "build_center",
        label = "Build",
        selectedIcon = Icons.Rounded.Build,
        unselectedIcon = Icons.Outlined.Build,
        testTag = "nav_build_center",
    ),
    ARTIFACTS(
        route = "artifacts",
        label = "Fayllar",
        selectedIcon = Icons.Rounded.Inventory2,
        unselectedIcon = Icons.Outlined.Inventory2,
        testTag = "nav_artifacts",
    ),
    SETTINGS(
        route = "settings",
        label = "Sozlamalar",
        selectedIcon = Icons.Rounded.Settings,
        unselectedIcon = Icons.Outlined.Settings,
        testTag = "nav_settings",
    ),
}

private const val ROUTE_BUILD_MONITOR = "build_monitor/{buildId}"
private const val ROUTE_RESULTS = "results/{buildId}"
private const val ROUTE_DIAGNOSTICS = "diagnostics/{buildId}"
private const val ROUTE_HISTORY = "history"
private const val ROUTE_REPOSITORIES = "repositories"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = AppContainer.getInstance(application as Application)
        setContent {
            CloudApkBuilderApp(container = container)
        }
    }
}

@Composable
fun CloudApkBuilderApp(container: AppContainer) {
    val homeVm: HomeBuildViewModel = viewModel(factory = container.viewModelFactory)
    val projectsVm: ProjectsViewModel = viewModel(factory = container.viewModelFactory)
    val artifactsVm: ArtifactsViewModel = viewModel(factory = container.viewModelFactory)
    val historyVm: HistoryViewModel = viewModel(factory = container.viewModelFactory)
    val reposVm: RepositoriesViewModel = viewModel(factory = container.viewModelFactory)
    val settingsVm: SettingsViewModel = viewModel(factory = container.viewModelFactory)

    val themeMode by settingsVm.themeMode.collectAsStateWithLifecycle()
    val signingSummary by settingsVm.signingSummary.collectAsStateWithLifecycle()
    val buildDefaults by settingsVm.buildDefaults.collectAsStateWithLifecycle()
    val connectedLogin by homeVm.connectedLogin.collectAsStateWithLifecycle()
    val hasToken by homeVm.hasToken.collectAsStateWithLifecycle()

    val homeState by homeVm.uiState.collectAsStateWithLifecycle()
    val projectsState by projectsVm.uiState.collectAsStateWithLifecycle()
    val savedProjects by projectsVm.projects.collectAsStateWithLifecycle()
    val artifactsState by artifactsVm.uiState.collectAsStateWithLifecycle()
    val recentBuilds by homeVm.recentBuilds.collectAsStateWithLifecycle()
    val historyState by historyVm.uiState.collectAsStateWithLifecycle()
    val reposState by reposVm.uiState.collectAsStateWithLifecycle()
    val settingsState by settingsVm.uiState.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route ?: TopDestination.DASHBOARD.route

    val context = LocalContext.current
    var pendingInstallPermissionFile by remember { mutableStateOf<File?>(null) }

    LaunchedEffect(Unit) {
        container.snackbarEvents.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    fun navigateTop(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    fun launchApkInstall(apkFile: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            pendingInstallPermissionFile = apkFile
            return
        }
        runCatching {
            val intent = container.storageManager.createInstallIntent(apkFile)
            context.startActivity(intent)
        }.onFailure { err ->
            container.emitMessage("O'rnatish oynasini ochib bo'lmadi: ${err.message}")
        }
    }

    fun shareArtifact(file: File, format: OutputFormat) {
        runCatching {
            val intent = container.storageManager.createShareIntent(file, format)
            context.startActivity(Intent.createChooser(intent, "Faylni ulashish"))
        }.onFailure { err ->
            container.emitMessage("Ulashish oynasini ochib bo'lmadi: ${err.message}")
        }
    }

    fun saveCopyToDownloads(file: File, fileName: String, format: OutputFormat) {
        val location = container.storageManager.saveCopyToDownloads(file, fileName, format)
        container.emitMessage("Saqlandi: $location")
    }

    val showTopLevelNav = TopDestination.entries.any { it.route == currentRoute }

    CloudApkBuilderTheme(themeMode = themeMode) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useNavRail = maxWidth >= 600.dp

            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                bottomBar = {
                    if (showTopLevelNav && !useNavRail) {
                        NavigationBar {
                            TopDestination.entries.forEach { dest ->
                                val selected = currentRoute == dest.route
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { navigateTop(dest.route) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                            contentDescription = dest.label,
                                        )
                                    },
                                    label = { Text(dest.label, maxLines = 1) },
                                    modifier = Modifier.testTag(dest.testTag),
                                )
                            }
                        }
                    }
                },
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    if (showTopLevelNav && useNavRail) {
                        NavigationRail(modifier = Modifier.fillMaxHeight()) {
                            TopDestination.entries.forEach { dest ->
                                val selected = currentRoute == dest.route
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { navigateTop(dest.route) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                            contentDescription = dest.label,
                                        )
                                    },
                                    label = { Text(dest.label) },
                                    modifier = Modifier.testTag(dest.testTag),
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        NavHost(
                            navController = navController,
                            startDestination = TopDestination.DASHBOARD.route,
                            modifier = Modifier
                                .fillMaxSize()
                                .widthIn(max = 720.dp),
                        ) {
                            composable(TopDestination.DASHBOARD.route) {
                                DashboardScreen(
                                    hasToken = hasToken,
                                    connectedLogin = connectedLogin,
                                    themeMode = themeMode,
                                    projects = savedProjects,
                                    recentBuilds = recentBuilds,
                                    onQuickImportZip = { uri ->
                                        projectsVm.importZipProject(uri) { imported ->
                                            homeVm.selectProject(imported)
                                            navigateTop(TopDestination.PROJECTS.route)
                                        }
                                    },
                                    onOpenProjects = { navigateTop(TopDestination.PROJECTS.route) },
                                    onOpenBuildCenter = { navigateTop(TopDestination.BUILD_CENTER.route) },
                                    onOpenProjectInBuild = { project ->
                                        homeVm.selectProject(project)
                                        navigateTop(TopDestination.BUILD_CENTER.route)
                                    },
                                    onOpenBuildMonitor = { id -> navController.navigate("build_monitor/$id") },
                                    onOpenResults = { id -> navController.navigate("results/$id") },
                                    onOpenDiagnostics = { id -> navController.navigate("diagnostics/$id") },
                                    onOpenHistory = { navController.navigate(ROUTE_HISTORY) },
                                    onOpenRepositories = { navController.navigate(ROUTE_REPOSITORIES) },
                                    onOpenArtifacts = { navigateTop(TopDestination.ARTIFACTS.route) },
                                    onNavigateToSettings = { navigateTop(TopDestination.SETTINGS.route) },
                                )
                            }

                            composable(TopDestination.PROJECTS.route) {
                                ProjectsScreen(
                                    uiState = projectsState,
                                    projects = savedProjects,
                                    themeMode = themeMode,
                                    onImportZip = { uri ->
                                        projectsVm.importZipProject(uri) { imported ->
                                            homeVm.selectProject(imported)
                                        }
                                    },
                                    onSelectProject = projectsVm::selectProject,
                                    onReanalyzeProject = projectsVm::reanalyzeProject,
                                    onDeleteProject = projectsVm::deleteProject,
                                    onSendToBuildCenter = { project ->
                                        homeVm.selectProject(project)
                                        navigateTop(TopDestination.BUILD_CENTER.route)
                                    },
                                )
                            }

                            composable(TopDestination.BUILD_CENTER.route) {
                                BuildCenterScreen(
                                    uiState = homeState,
                                    savedProjects = savedProjects,
                                    recentBuilds = recentBuilds,
                                    signingSummary = signingSummary,
                                    hasToken = hasToken,
                                    themeMode = themeMode,
                                    onSelectProject = homeVm::selectProject,
                                    onZipPicked = homeVm::onZipPicked,
                                    onSelectTargetRoot = homeVm::onSelectTargetRoot,
                                    onOutputFormatChanged = homeVm::onOutputFormatChanged,
                                    onBuildModeChanged = homeVm::onBuildModeChanged,
                                    onFlavorChanged = homeVm::onFlavorChanged,
                                    onAbiChanged = homeVm::onAbiChanged,
                                    onManualFrameworkChanged = homeVm::onManualFrameworkChanged,
                                    onCustomArgsChanged = homeVm::onCustomArgsChanged,
                                    onFirebaseAutoToggled = homeVm::onFirebaseAutoToggled,
                                    onReleaseSigningToggled = homeVm::onReleaseSigningToggled,
                                    onRepoTargetModeChanged = homeVm::onRepoTargetModeChanged,
                                    onTargetRepoNameChanged = homeVm::onTargetRepoNameChanged,
                                    onBranchNameChanged = homeVm::onBranchNameChanged,
                                    onExistingRepoSelected = homeVm::onExistingRepoSelected,
                                    onStartBuild = {
                                        homeVm.startBuild { buildId ->
                                            navController.navigate("build_monitor/$buildId")
                                        }
                                    },
                                    onOpenBuildMonitor = { buildId -> navController.navigate("build_monitor/$buildId") },
                                    onOpenHistory = { navController.navigate(ROUTE_HISTORY) },
                                    onNavigateToSettings = { navigateTop(TopDestination.SETTINGS.route) },
                                )
                            }

                            composable(TopDestination.ARTIFACTS.route) {
                                ArtifactsScreen(
                                    uiState = artifactsState,
                                    themeMode = themeMode,
                                    onFilterChanged = artifactsVm::setFormatFilter,
                                    onInstallApk = ::launchApkInstall,
                                    onSaveToDownloads = ::saveCopyToDownloads,
                                    onShareArtifact = ::shareArtifact,
                                    onRedownloadArtifact = artifactsVm::redownloadArtifact,
                                    onDeleteLocalArtifact = artifactsVm::deleteLocalArtifact,
                                    onOpenResults = { id -> navController.navigate("results/$id") },
                                )
                            }

                            composable(
                                route = ROUTE_BUILD_MONITOR,
                                arguments = listOf(navArgument("buildId") { type = NavType.StringType }),
                            ) { backStack ->
                                val buildId = backStack.arguments?.getString("buildId").orEmpty()
                                val observed by homeVm.observeBuild(buildId).collectAsStateWithLifecycle(initialValue = null)
                                BuildMonitorScreen(
                                    record = observed,
                                    themeMode = themeMode,
                                    onBack = { navController.popBackStack() },
                                    onRefresh = homeVm::refreshBuildStatus,
                                    onCancelBuild = homeVm::cancelBuild,
                                    onOpenResults = { id -> navController.navigate("results/$id") },
                                    onOpenDiagnostics = { id -> navController.navigate("diagnostics/$id") },
                                    onRetryBuild = {
                                        homeVm.retryLastBuild { newId ->
                                            navController.navigate("build_monitor/$newId")
                                        }
                                    },
                                )
                            }

                            composable(
                                route = ROUTE_RESULTS,
                                arguments = listOf(navArgument("buildId") { type = NavType.StringType }),
                            ) { backStack ->
                                val buildId = backStack.arguments?.getString("buildId").orEmpty()
                                val observed by homeVm.observeBuild(buildId).collectAsStateWithLifecycle(initialValue = null)
                                ResultsScreen(
                                    record = observed,
                                    themeMode = themeMode,
                                    onBack = { navController.popBackStack() },
                                    onInstallApk = ::launchApkInstall,
                                    onShareArtifact = ::shareArtifact,
                                    onSaveCopyToDownloads = ::saveCopyToDownloads,
                                    onCopiedSha = { container.emitMessage("SHA-256 buferga nusxalandi") },
                                )
                            }

                            composable(
                                route = ROUTE_DIAGNOSTICS,
                                arguments = listOf(navArgument("buildId") { type = NavType.StringType }),
                            ) { backStack ->
                                val buildId = backStack.arguments?.getString("buildId").orEmpty()
                                val observed by homeVm.observeBuild(buildId).collectAsStateWithLifecycle(initialValue = null)
                                DiagnosticsScreen(
                                    record = observed,
                                    themeMode = themeMode,
                                    onBack = { navController.popBackStack() },
                                    onCopyLog = { container.emitMessage("Xato jurnali buferga nusxalandi") },
                                    onRetryBuild = {
                                        homeVm.retryLastBuild { newId ->
                                            navController.navigate("build_monitor/$newId")
                                        }
                                    },
                                )
                            }

                            composable(ROUTE_HISTORY) {
                                HistoryScreen(
                                    uiState = historyState,
                                    themeMode = themeMode,
                                    onFilterChanged = historyVm::setFilter,
                                    onOpenBuildMonitor = { id -> navController.navigate("build_monitor/$id") },
                                    onOpenResults = { id -> navController.navigate("results/$id") },
                                    onOpenDiagnostics = { id -> navController.navigate("diagnostics/$id") },
                                    onDeleteRecord = historyVm::deleteBuildRecord,
                                    onBack = { navController.popBackStack() },
                                )
                            }

                            composable(ROUTE_REPOSITORIES) {
                                RepositoriesScreen(
                                    uiState = reposState,
                                    hasToken = hasToken,
                                    onRefresh = reposVm::loadRepositories,
                                    onSearchChanged = reposVm::onSearchChanged,
                                    onToggleCloudFilter = reposVm::onToggleCloudFilter,
                                    onCheckWorkflowStatus = reposVm::checkLatestWorkflow,
                                    onDeleteRepository = reposVm::deleteRepository,
                                    onNavigateToSettings = { navigateTop(TopDestination.SETTINGS.route) },
                                    onBack = { navController.popBackStack() },
                                )
                            }

                            composable(TopDestination.SETTINGS.route) {
                                LaunchedEffect(Unit) {
                                    settingsVm.refreshStorageAndSecurity()
                                }
                                SettingsScreen(
                                    uiState = settingsState,
                                    themeMode = themeMode,
                                    signingSummary = signingSummary,
                                    buildDefaults = buildDefaults,
                                    connectedLogin = connectedLogin,
                                    onTokenChanged = settingsVm::onTokenChanged,
                                    onSaveToken = settingsVm::saveToken,
                                    onVerifyConnection = settingsVm::verifyConnection,
                                    onDisconnectGitHub = settingsVm::disconnectGitHub,
                                    onKeystorePicked = settingsVm::onKeystoreFilePicked,
                                    onStorePasswordChanged = settingsVm::onStorePasswordChanged,
                                    onKeyAliasChanged = settingsVm::onKeyAliasChanged,
                                    onKeyPasswordChanged = settingsVm::onKeyPasswordChanged,
                                    onSaveSigningConfig = settingsVm::saveSigningConfig,
                                    onGenerateUploadKeystore = settingsVm::generateUploadKeystore,
                                    onClearSigningConfig = settingsVm::clearSigningConfig,
                                    onUpdateDefaults = settingsVm::updateDefaults,
                                    onThemeModeChanged = settingsVm::setThemeMode,
                                    onClearTempCache = settingsVm::clearTempCache,
                                    onClearLocalArtifacts = settingsVm::clearLocalArtifacts,
                                )
                            }
                        }
                    }
                }
            }

            if (pendingInstallPermissionFile != null) {
                AlertDialog(
                    onDismissRequest = { pendingInstallPermissionFile = null },
                    icon = {
                        Icon(
                            imageVector = Icons.Rounded.InstallMobile,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    },
                    title = { Text("O'rnatish ruxsati kerak") },
                    text = {
                        Text(
                            "Tayyor APK faylni o'rnatish uchun Android sozlamalarida 'Cloud APK Builder' ilovasiga noma'lum manbalardan ilova o'rnatishga ruxsat bering.",
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                pendingInstallPermissionFile = null
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                    val intent = Intent(
                                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                        Uri.parse("package:${context.packageName}"),
                                    )
                                    context.startActivity(intent)
                                }
                            },
                        ) {
                            Text("Sozlamalarni ochish")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { pendingInstallPermissionFile = null }) {
                            Text("Bekor qilish")
                        }
                    },
                )
            }
        }
    }
}

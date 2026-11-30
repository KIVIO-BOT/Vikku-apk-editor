package com.example

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.ui.components.DecompileProgressDialog
import com.example.ui.components.NewProjectDialog
import com.example.ui.screens.ExtractAppsScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.ImportApkPreviewDialog
import com.example.ui.screens.ProjectWorkspaceScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.ToolsScreen
import com.example.ui.theme.ApkStudioTheme
import com.example.ui.viewmodel.MainViewModel
import kotlinx.serialization.Serializable

@Serializable object ProjectsRoute
@Serializable object ToolsRoute
@Serializable object SettingsRoute
@Serializable object ExtractAppsRoute
@Serializable data class WorkspaceRoute(val projectId: String)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val mainViewModel: MainViewModel = viewModel()
            val preferences by mainViewModel.preferences.collectAsStateWithLifecycle()

            ApkStudioTheme(themePreference = preferences.themePreference) {
                ApkStudioRoot(mainViewModel = mainViewModel)
            }
        }
    }
}

@Composable
private fun ApkStudioRoot(mainViewModel: MainViewModel) {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination

    val projects by mainViewModel.projects.collectAsStateWithLifecycle()
    val signingKeys by mainViewModel.signingKeys.collectAsStateWithLifecycle()
    val preferences by mainViewModel.preferences.collectAsStateWithLifecycle()
    val stagedApk by mainViewModel.stagedApk.collectAsStateWithLifecycle()
    val isInspectingApk by mainViewModel.isInspectingApk.collectAsStateWithLifecycle()
    val decompileProgress by mainViewModel.decompileProgress.collectAsStateWithLifecycle()
    val installedApps by mainViewModel.installedApps.collectAsStateWithLifecycle()
    val isLoadingApps by mainViewModel.isLoadingApps.collectAsStateWithLifecycle()
    val toolInspectionResult by mainViewModel.toolInspectionResult.collectAsStateWithLifecycle()
    val bannerMessage by mainViewModel.bannerMessage.collectAsStateWithLifecycle()
    val errorMessage by mainViewModel.errorMessage.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(bannerMessage, errorMessage) {
        val msg = errorMessage ?: bannerMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            mainViewModel.clearMessages()
        }
    }

    var showNewProjectDialog by remember { mutableStateOf(false) }

    val apkPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let(mainViewModel::inspectSelectedApkUri)
    }

    val isTopLevelTab = currentDestination?.hasRoute<ProjectsRoute>() == true ||
        currentDestination?.hasRoute<ToolsRoute>() == true ||
        currentDestination?.hasRoute<SettingsRoute>() == true

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (isTopLevelTab) {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface
                ) {
                    val projectsSelected = currentDestination?.hasRoute<ProjectsRoute>() == true
                    val toolsSelected = currentDestination?.hasRoute<ToolsRoute>() == true
                    val settingsSelected = currentDestination?.hasRoute<SettingsRoute>() == true

                    NavigationBarItem(
                        selected = projectsSelected,
                        onClick = {
                            navController.navigate(ProjectsRoute) {
                                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = {
                            Icon(
                                imageVector = if (projectsSelected) Icons.Filled.Folder else Icons.Outlined.Folder,
                                contentDescription = "Projects"
                            )
                        },
                        label = { Text("Projects") },
                        modifier = Modifier.testTag("nav_projects")
                    )
                    NavigationBarItem(
                        selected = toolsSelected,
                        onClick = {
                            navController.navigate(ToolsRoute) {
                                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = {
                            Icon(
                                imageVector = if (toolsSelected) Icons.Filled.Build else Icons.Outlined.Build,
                                contentDescription = "Tools"
                            )
                        },
                        label = { Text("Tools") },
                        modifier = Modifier.testTag("nav_tools")
                    )
                    NavigationBarItem(
                        selected = settingsSelected,
                        onClick = {
                            navController.navigate(SettingsRoute) {
                                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = {
                            Icon(
                                imageVector = if (settingsSelected) Icons.Filled.Settings else Icons.Outlined.Settings,
                                contentDescription = "Settings"
                            )
                        },
                        label = { Text("Settings") },
                        modifier = Modifier.testTag("nav_settings")
                    )
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = ProjectsRoute,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            composable<ProjectsRoute> {
                HomeScreen(
                    projects = projects,
                    onNewProjectClick = { showNewProjectDialog = true },
                    onImportApkClick = {
                        apkPickerLauncher.launch(arrayOf("application/vnd.android.package-archive", "*/*"))
                    },
                    onExtractInstalledAppClick = {
                        mainViewModel.loadInstalledApps()
                        navController.navigate(ExtractAppsRoute)
                    },
                    onOpenRecentProjectClick = {
                        projects.firstOrNull()?.let { recent ->
                            navController.navigate(WorkspaceRoute(recent.id))
                        }
                    },
                    onOpenProject = { proj ->
                        navController.navigate(WorkspaceRoute(proj.id))
                    },
                    onDeleteProject = mainViewModel::deleteProject
                )
            }

            composable<ToolsRoute> {
                ToolsScreen(
                    signingKeys = signingKeys,
                    inspectionResult = toolInspectionResult,
                    onInspectApkUri = mainViewModel::inspectAndVerifyApkTool,
                    onClearInspection = mainViewModel::clearToolInspection,
                    onImportProjectZipUri = { uri ->
                        mainViewModel.importProjectZip(uri) { importedId ->
                            navController.navigate(WorkspaceRoute(importedId))
                        }
                    },
                    onCreateSigningKey = mainViewModel::createSigningKey,
                    onImportSigningKey = mainViewModel::importSigningKey,
                    onSetDefaultKey = mainViewModel::setDefaultSigningKey,
                    onDeleteKey = mainViewModel::deleteSigningKey
                )
            }

            composable<SettingsRoute> {
                SettingsScreen(
                    preferences = preferences,
                    projectsPathDisplay = mainViewModel.repository.workspace.projectsRootDir.absolutePath,
                    onThemeChange = mainViewModel::setThemePreference,
                    onFontSizeChange = mainViewModel::setEditorFontSize,
                    onWordWrapChange = mainViewModel::setEditorWordWrap,
                    onAutoSaveChange = mainViewModel::setAutoSaveEditor,
                    onAutoBackupChange = mainViewModel::setAutoBackupBeforeBuild,
                    onDecodeSmaliChange = mainViewModel::setDecodeSmaliOnImport
                )
            }

            composable<ExtractAppsRoute> {
                ExtractAppsScreen(
                    apps = installedApps,
                    isLoading = isLoadingApps,
                    onRefresh = { mainViewModel.loadInstalledApps(forceRefresh = true) },
                    onExtractApp = { app, projectName ->
                        mainViewModel.extractInstalledAppToProject(app, projectName) { newProjectId ->
                            navController.navigate(WorkspaceRoute(newProjectId)) {
                                popUpTo(ExtractAppsRoute) { inclusive = true }
                            }
                        }
                    },
                    onBack = { navController.popBackStack() }
                )
            }

            composable<WorkspaceRoute> { backStackEntry ->
                val route = backStackEntry.toRoute<WorkspaceRoute>()
                ProjectWorkspaceScreen(
                    projectId = route.projectId,
                    preferences = preferences,
                    mainViewModel = mainViewModel,
                    onBackToHome = { navController.popBackStack() }
                )
            }
        }
    }

    if (showNewProjectDialog) {
        NewProjectDialog(
            onDismiss = { showNewProjectDialog = false },
            onCreate = { name, pkg, verName, verCode, minSdk, targetSdk ->
                showNewProjectDialog = false
                mainViewModel.createNewBlankProject(name, pkg, verName, verCode, minSdk, targetSdk) { projectId ->
                    navController.navigate(WorkspaceRoute(projectId))
                }
            }
        )
    }

    stagedApk?.let { staged ->
        ImportApkPreviewDialog(
            metadata = staged.metadata,
            onDismiss = mainViewModel::dismissStagedApk,
            onCreateProject = { chosenName ->
                mainViewModel.importStagedApkIntoProject(chosenName) { newProjectId ->
                    navController.navigate(WorkspaceRoute(newProjectId))
                }
            }
        )
    }

    decompileProgress?.let { progress ->
        DecompileProgressDialog(
            progress = progress,
            onCancel = mainViewModel::cancelActiveDecompile,
            onDismissError = mainViewModel::dismissDecompileProgress
        )
    }

    if (isInspectingApk) {
        Surface(
            color = MaterialTheme.colorScheme.background.copy(alpha = 0.65f),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

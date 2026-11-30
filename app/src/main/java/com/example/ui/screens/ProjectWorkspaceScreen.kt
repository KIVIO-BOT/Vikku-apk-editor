package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.NoteAdd
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.local.ProjectEntity
import com.example.data.local.UserPreferences
import com.example.data.model.EditorFileType
import com.example.ui.components.StatusBadge
import com.example.ui.components.StudioCard
import com.example.ui.components.formatFileSize
import com.example.ui.components.formatTimestamp
import com.example.ui.viewmodel.FileNodeItem
import com.example.ui.viewmodel.MainViewModel
import com.example.ui.viewmodel.WorkspaceViewModel
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectWorkspaceScreen(
    projectId: String,
    preferences: UserPreferences,
    mainViewModel: MainViewModel,
    onBackToHome: () -> Unit,
    workspaceViewModel: WorkspaceViewModel = viewModel()
) {
    LaunchedEffect(projectId) {
        workspaceViewModel.loadProject(projectId)
    }

    val project by workspaceViewModel.project.collectAsStateWithLifecycle()
    val customization by workspaceViewModel.customization.collectAsStateWithLifecycle()
    val pendingIcon by workspaceViewModel.pendingIconBitmap.collectAsStateWithLifecycle()
    val browseRelPath by workspaceViewModel.currentBrowseRelativePath.collectAsStateWithLifecycle()
    val fileList by workspaceViewModel.fileList.collectAsStateWithLifecycle()
    val resources by workspaceViewModel.resources.collectAsStateWithLifecycle()
    val activeEditor by workspaceViewModel.activeEditor.collectAsStateWithLifecycle()
    val buildProgress by workspaceViewModel.buildProgress.collectAsStateWithLifecycle()
    val signingKeys by workspaceViewModel.signingKeys.collectAsStateWithLifecycle()
    val isSigning by workspaceViewModel.isSigning.collectAsStateWithLifecycle()
    val verificationResult by workspaceViewModel.verificationResult.collectAsStateWithLifecycle()
    val installStatus by workspaceViewModel.installStatus.collectAsStateWithLifecycle()
    val statusMessage by workspaceViewModel.statusMessage.collectAsStateWithLifecycle()
    val errorMessage by workspaceViewModel.errorMessage.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(statusMessage, errorMessage) {
        val msg = errorMessage ?: statusMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            workspaceViewModel.clearMessages()
        }
    }

    // If Code Editor is open, render the full-screen editor
    activeEditor?.let { doc ->
        CodeEditorScreen(
            document = doc,
            fontSizeSp = preferences.editorFontSizeSp,
            wordWrap = preferences.editorWordWrap,
            autoSaveEnabled = preferences.autoSaveEditor,
            onContentChange = workspaceViewModel::updateEditorContent,
            onSave = { workspaceViewModel.saveActiveEditorFile(silent = false) },
            onUndo = workspaceViewModel::undoEditor,
            onRedo = workspaceViewModel::redoEditor,
            onRenameFile = { newName -> workspaceViewModel.renameFileOrResource(doc.file.absolutePath, newName) },
            onBack = workspaceViewModel::closeEditor
        )
        return
    }

    var selectedTabIndex by remember { mutableIntStateOf(0) }
    var showRenameProjectDialog by remember { mutableStateOf(false) }

    BackHandler {
        if (selectedTabIndex == 2 && workspaceViewModel.navigateUpDirectory()) {
            // Navigated up inside directory tree
        } else {
            onBackToHome()
        }
    }

    val exportZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? -> uri?.let(workspaceViewModel::exportProjectZip) }

    val tabs = listOf("Overview", "Customize", "Files", "Resources", "Build & Sign")

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = project?.name ?: "Loading...",
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            project?.let { StatusBadge(it.status) }
                        }
                        project?.let {
                            Text(
                                text = "${it.packageName} · v${it.versionName}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBackToHome, modifier = Modifier.testTag("workspace_back_button")) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back to projects")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { showRenameProjectDialog = true },
                        modifier = Modifier.testTag("workspace_rename_button")
                    ) {
                        Icon(Icons.Outlined.DriveFileRenameOutline, contentDescription = "Rename project")
                    }
                    Button(
                        onClick = {
                            selectedTabIndex = 4
                            workspaceViewModel.buildApk()
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier
                            .padding(end = 8.dp)
                            .testTag("workspace_top_build_button")
                    ) {
                        Icon(Icons.Outlined.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Build APK")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            ScrollableTabRow(
                selectedTabIndex = selectedTabIndex,
                containerColor = MaterialTheme.colorScheme.surface,
                edgePadding = 12.dp
            ) {
                tabs.forEachIndexed { index, title ->
                    Tab(
                        selected = selectedTabIndex == index,
                        onClick = { selectedTabIndex = index },
                        text = { Text(title, style = MaterialTheme.typography.labelLarge) },
                        modifier = Modifier.testTag("workspace_tab_$index")
                    )
                }
            }

            val loadedProject = project
            if (loadedProject == null) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Loading project workspace...", style = MaterialTheme.typography.bodyMedium)
                }
            } else {
                when (selectedTabIndex) {
                    0 -> OverviewTabContent(
                        project = loadedProject,
                        projectDir = workspaceViewModel.repository.workspace.getProjectDir(loadedProject.folderName),
                        onOpenManifest = {
                            val manifest = File(
                                workspaceViewModel.repository.workspace.getProjectDir(loadedProject.folderName),
                                "decoded/AndroidManifest.xml"
                            )
                            workspaceViewModel.openFileInEditor(manifest.absolutePath)
                        },
                        onGoToCustomize = { selectedTabIndex = 1 },
                        onGoToBuild = {
                            selectedTabIndex = 4
                            workspaceViewModel.buildApk()
                        },
                        onCreateBackup = workspaceViewModel::createManualBackup,
                        onRestoreBackup = workspaceViewModel::restoreLatestBackup,
                        onExportZip = { exportZipLauncher.launch("${loadedProject.folderName}.zip") }
                    )
                    1 -> CustomizeTabContent(
                        state = customization,
                        iconPreview = pendingIcon,
                        onUpdateState = workspaceViewModel::updateCustomization,
                        onPickNewIcon = workspaceViewModel::selectNewIconFromUri,
                        onSaveChanges = workspaceViewModel::saveCustomizationChanges,
                        onOpenManifestInEditor = {
                            val manifest = File(
                                workspaceViewModel.repository.workspace.getProjectDir(loadedProject.folderName),
                                "decoded/AndroidManifest.xml"
                            )
                            workspaceViewModel.openFileInEditor(manifest.absolutePath)
                        },
                        onOpenStringsInEditor = {
                            val strings = File(
                                workspaceViewModel.repository.workspace.getProjectDir(loadedProject.folderName),
                                "decoded/resources/res/values/strings.xml"
                            )
                            workspaceViewModel.openFileInEditor(strings.absolutePath)
                        }
                    )
                    2 -> FilesTabContent(
                        currentRelPath = browseRelPath,
                        files = fileList,
                        onNavigateUp = { workspaceViewModel.navigateUpDirectory() },
                        onOpenFolder = workspaceViewModel::browseDirectory,
                        onOpenFile = workspaceViewModel::openFileInEditor,
                        onCreateNewFile = { name, type ->
                            workspaceViewModel.createNewFileInCurrentDir(name, type, openAfterCreate = true)
                        },
                        onRenameFile = { node, newName ->
                            workspaceViewModel.renameFileOrResource(node.absolutePath, newName)
                        }
                    )
                    3 -> ResourcesTabContent(
                        resources = resources,
                        onOpenTextResource = { item -> workspaceViewModel.openFileInEditor(item.absolutePath) },
                        onReplaceResourceUri = workspaceViewModel::replaceResourceFromUri,
                        onRenameResource = { item, newName ->
                            workspaceViewModel.renameFileOrResource(item.absolutePath, newName)
                        },
                        onCheckReferences = workspaceViewModel::findReferencesForResource,
                        onDeleteResource = workspaceViewModel::deleteResource
                    )
                    4 -> BuildAndSignTabContent(
                        project = loadedProject,
                        buildProgress = buildProgress,
                        signingKeys = signingKeys,
                        isSigning = isSigning,
                        verificationResult = verificationResult,
                        installStatus = installStatus,
                        onBuildApk = workspaceViewModel::buildApk,
                        onCancelBuild = workspaceViewModel::cancelBuild,
                        onCreateKey = { dName, alias, sPass, kPass, cn, org, yrs, rem, def ->
                            mainViewModel.createSigningKey(dName, alias, sPass, kPass, cn, org, yrs, rem, def)
                        },
                        onSignApk = workspaceViewModel::signBuiltApk,
                        onInstallApk = workspaceViewModel::installSignedApk,
                        onShareApk = workspaceViewModel::shareSignedApk,
                        onSaveApkUri = workspaceViewModel::saveSignedApkToUri
                    )
                }
            }
        }
    }

    if (showRenameProjectDialog && project != null) {
        var newName by remember(project) { mutableStateOf(project!!.name) }
        AlertDialog(
            onDismissRequest = { showRenameProjectDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Rename Project") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("Project Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    workspaceViewModel.renameProject(newName)
                    showRenameProjectDialog = false
                }) { Text("Rename") }
            },
            dismissButton = {
                TextButton(onClick = { showRenameProjectDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun OverviewTabContent(
    project: ProjectEntity,
    projectDir: File,
    onOpenManifest: () -> Unit,
    onGoToCustomize: () -> Unit,
    onGoToBuild: () -> Unit,
    onCreateBackup: () -> Unit,
    onRestoreBackup: () -> Unit,
    onExportZip: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            StudioCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Project Metadata", style = MaterialTheme.typography.titleMedium)
                    OverviewRow("Original APK", project.originalApkName)
                    OverviewRow("Package Name", project.packageName)
                    OverviewRow("Version", "${project.versionName} (${project.versionCode})")
                    OverviewRow("SDK Target", "Min ${project.minSdk} · Target ${project.targetSdk}")
                    OverviewRow("Type", project.projectType)
                    OverviewRow("Updated", formatTimestamp(project.updatedAt))
                    OverviewRow("Workspace", projectDir.name)
                }
            }
        }

        item {
            StudioCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Quick Actions", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onGoToCustomize, modifier = Modifier.weight(1f)) {
                            Text("Customize App")
                        }
                        OutlinedButton(onClick = onOpenManifest, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Outlined.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Manifest")
                        }
                    }
                    OutlinedButton(onClick = onGoToBuild, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Outlined.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Rebuild & Sign APK")
                    }
                }
            }
        }

        item {
            StudioCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Backups & Project Archive", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Original APK files in original/ are always preserved untouched.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onCreateBackup, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Outlined.Backup, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Backup")
                        }
                        OutlinedButton(onClick = onRestoreBackup, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Outlined.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Restore")
                        }
                    }
                    OutlinedButton(
                        onClick = onExportZip,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("export_project_zip_button")
                    ) {
                        Icon(Icons.Outlined.Archive, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Export Complete Project (.zip)")
                    }
                }
            }
        }
    }
}

@Composable
private fun OverviewRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Text(value, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilesTabContent(
    currentRelPath: String,
    files: List<FileNodeItem>,
    onNavigateUp: () -> Unit,
    onOpenFolder: (String) -> Unit,
    onOpenFile: (String) -> Unit,
    onCreateNewFile: (String, EditorFileType) -> Unit,
    onRenameFile: (FileNodeItem, String) -> Unit
) {
    var showNewFileDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<FileNodeItem?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                if (currentRelPath.isNotBlank()) {
                    IconButton(onClick = onNavigateUp) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Up directory")
                    }
                }
                Text(
                    text = "decoded/${currentRelPath}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Button(
                onClick = { showNewFileDialog = true },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.testTag("new_file_button")
            ) {
                Icon(Icons.Outlined.NoteAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("New File")
            }
        }

        if (files.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Folder is empty.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(files, key = { it.absolutePath }) { node ->
                    StudioCard(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            if (node.isDirectory) onOpenFolder(node.relativePath)
                            else onOpenFile(node.absolutePath)
                        }
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = if (node.isDirectory) Icons.Outlined.Folder else Icons.Outlined.InsertDriveFile,
                                contentDescription = null,
                                tint = if (node.isDirectory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(node.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (!node.isDirectory) {
                                    Text(
                                        formatFileSize(node.sizeBytes),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            if (!node.isDirectory) {
                                IconButton(onClick = { renameTarget = node }) {
                                    Icon(Icons.Outlined.DriveFileRenameOutline, contentDescription = "Rename file", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNewFileDialog) {
        var fileName by remember { mutableStateOf("") }
        var selectedType by remember { mutableStateOf(EditorFileType.XML) }
        var expanded by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showNewFileDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Create New File") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = fileName,
                        onValueChange = { fileName = it },
                        label = { Text("File name (e.g., strings.xml)") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("new_file_name_input")
                    )
                    ExposedDropdownMenuBox(
                        expanded = expanded,
                        onExpandedChange = { expanded = !expanded }
                    ) {
                        OutlinedTextField(
                            value = selectedType.displayName,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("File Type") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                            modifier = Modifier
                                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                                .fillMaxWidth()
                        )
                        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                            EditorFileType.entries.forEach { type ->
                                DropdownMenuItem(
                                    text = { Text("${type.displayName} (.${type.extensions.first()})") },
                                    onClick = {
                                        selectedType = type
                                        expanded = false
                                    }
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onCreateNewFile(fileName, selectedType)
                        showNewFileDialog = false
                    },
                    enabled = fileName.isNotBlank(),
                    modifier = Modifier.testTag("confirm_new_file_button")
                ) { Text("Create & Edit") }
            },
            dismissButton = {
                TextButton(onClick = { showNewFileDialog = false }) { Text("Cancel") }
            }
        )
    }

    renameTarget?.let { node ->
        var newName by remember(node) { mutableStateOf(node.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Rename File") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("Filename") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    onRenameFile(node, newName)
                    renameTarget = null
                }) { Text("Rename") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
            }
        )
    }
}

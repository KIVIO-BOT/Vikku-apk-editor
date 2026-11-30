package com.example.ui.viewmodel

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.ProjectEntity
import com.example.data.local.SigningKeyEntity
import com.example.data.model.BuildProgress
import com.example.data.model.CustomizationState
import com.example.data.model.EditorFileType
import com.example.data.model.ResourceFileItem
import com.example.data.model.SignatureVerificationResult
import com.example.data.repository.ProjectRepository
import com.example.engine.project.ApkInstallStatus
import com.example.engine.project.ApkInstallerHelper
import com.example.engine.signing.ApkSignerService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class FileNodeItem(
    val name: String,
    val relativePath: String,
    val absolutePath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModified: Long
)

data class EditorDocumentState(
    val file: File,
    val relativePath: String,
    val fileType: EditorFileType,
    val content: String,
    val savedContent: String,
    val undoStack: List<String> = emptyList(),
    val redoStack: List<String> = emptyList(),
    val isTooLargeForHighlighting: Boolean = false
) {
    val isDirty: Boolean get() = content != savedContent
}

class WorkspaceViewModel(application: Application) : AndroidViewModel(application) {
    val repository = ProjectRepository(application)

    val signingKeys: StateFlow<List<SigningKeyEntity>> = repository.allSigningKeys
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _project = MutableStateFlow<ProjectEntity?>(null)
    val project: StateFlow<ProjectEntity?> = _project.asStateFlow()

    private val _customization = MutableStateFlow(CustomizationState())
    val customization: StateFlow<CustomizationState> = _customization.asStateFlow()

    private val _pendingIconBitmap = MutableStateFlow<Bitmap?>(null)
    val pendingIconBitmap: StateFlow<Bitmap?> = _pendingIconBitmap.asStateFlow()

    private val _currentBrowseRelativePath = MutableStateFlow("")
    val currentBrowseRelativePath: StateFlow<String> = _currentBrowseRelativePath.asStateFlow()

    private val _fileList = MutableStateFlow<List<FileNodeItem>>(emptyList())
    val fileList: StateFlow<List<FileNodeItem>> = _fileList.asStateFlow()

    private val _resources = MutableStateFlow<List<ResourceFileItem>>(emptyList())
    val resources: StateFlow<List<ResourceFileItem>> = _resources.asStateFlow()

    private val _activeEditor = MutableStateFlow<EditorDocumentState?>(null)
    val activeEditor: StateFlow<EditorDocumentState?> = _activeEditor.asStateFlow()

    private val _buildProgress = MutableStateFlow<BuildProgress?>(null)
    val buildProgress: StateFlow<BuildProgress?> = _buildProgress.asStateFlow()

    private val _isSigning = MutableStateFlow(false)
    val isSigning: StateFlow<Boolean> = _isSigning.asStateFlow()

    private val _verificationResult = MutableStateFlow<SignatureVerificationResult?>(null)
    val verificationResult: StateFlow<SignatureVerificationResult?> = _verificationResult.asStateFlow()

    private val _installStatus = MutableStateFlow<ApkInstallStatus>(ApkInstallStatus.Idle)
    val installStatus: StateFlow<ApkInstallStatus> = _installStatus.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private var buildJob: Job? = null

    fun clearMessages() {
        _statusMessage.value = null
        _errorMessage.value = null
    }

    fun loadProject(projectId: String) {
        viewModelScope.launch {
            val loaded = repository.getProject(projectId)
            if (loaded == null) {
                _errorMessage.value = "Project could not be found."
                return@launch
            }
            _project.value = loaded
            refreshCustomization(loaded)
            browseDirectory("")
            refreshResources(loaded)
            loaded.lastSignedApkPath?.let { path ->
                val f = File(path)
                if (f.exists()) {
                    _verificationResult.value = ApkSignerService.verifyApkSignature(f).getOrNull()
                }
            }
        }
    }

    private suspend fun refreshCustomization(entity: ProjectEntity) {
        _customization.value = repository.loadCustomizationState(entity)
        _pendingIconBitmap.value = _customization.value.pendingIconPreview
    }

    fun updateCustomization(transform: (CustomizationState) -> CustomizationState) {
        _customization.value = transform(_customization.value).copy(hasUnsavedChanges = true)
    }

    fun selectNewIconFromUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                getApplication<Application>().contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream)
                } ?: throw IllegalArgumentException("Could not decode selected image.")
            }.onSuccess { bmp ->
                _pendingIconBitmap.value = bmp
                _customization.value = _customization.value.copy(
                    pendingIconPreview = bmp,
                    hasUnsavedChanges = true
                )
            }.onFailure { err ->
                _errorMessage.value = err.message ?: "Failed to load selected image."
            }
        }
    }

    fun saveCustomizationChanges() {
        val current = _project.value ?: return
        viewModelScope.launch {
            repository.saveCustomizationState(current, _customization.value, _pendingIconBitmap.value)
                .onSuccess { updated ->
                    _project.value = updated
                    _customization.value = _customization.value.copy(hasUnsavedChanges = false)
                    refreshResources(updated)
                    _statusMessage.value = "App customization saved. Tap 'Build APK' to apply changes."
                }
                .onFailure { err ->
                    _errorMessage.value = err.message ?: "Failed to save customization changes."
                }
        }
    }

    fun renameProject(newName: String) {
        val current = _project.value ?: return
        viewModelScope.launch {
            val updated = repository.renameProject(current, newName)
            _project.value = updated
            _statusMessage.value = "Renamed project to '${updated.name}'."
        }
    }

    fun browseDirectory(relativePath: String) {
        val current = _project.value ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val decodedDir = File(repository.workspace.getProjectDir(current.folderName), "decoded")
            val targetDir = if (relativePath.isBlank()) decodedDir else File(decodedDir, relativePath)
            if (!targetDir.exists() || !targetDir.isDirectory) return@launch
            if (!targetDir.canonicalPath.startsWith(decodedDir.canonicalPath)) return@launch

            val children = targetDir.listFiles().orEmpty()
                .filter { !it.name.startsWith(".") }
                .map { file ->
                    val rel = file.relativeTo(decodedDir).path.replace(File.separatorChar, '/')
                    FileNodeItem(
                        name = file.name,
                        relativePath = rel,
                        absolutePath = file.absolutePath,
                        isDirectory = file.isDirectory,
                        sizeBytes = if (file.isFile) file.length() else 0L,
                        lastModified = file.lastModified()
                    )
                }
                .sortedWith(compareBy<FileNodeItem> { !it.isDirectory }.thenBy { it.name.lowercase() })

            _currentBrowseRelativePath.value = relativePath
            _fileList.value = children
        }
    }

    fun navigateUpDirectory(): Boolean {
        val current = _currentBrowseRelativePath.value
        if (current.isBlank()) return false
        val parent = current.substringBeforeLast('/', "")
        browseDirectory(parent)
        return true
    }

    fun openFileInEditor(absolutePath: String) {
        val current = _project.value ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val file = File(absolutePath)
            if (!file.exists() || !file.isFile) {
                _errorMessage.value = "Selected file does not exist."
                return@launch
            }
            if (file.length() > 2 * 1024 * 1024L) {
                _errorMessage.value = "File is too large (> 2 MB) to edit safely in the mobile code editor."
                return@launch
            }
            val decodedDir = File(repository.workspace.getProjectDir(current.folderName), "decoded")
            val rel = runCatching { file.relativeTo(decodedDir).path.replace(File.separatorChar, '/') }
                .getOrDefault(file.name)
            val text = runCatching { file.readText() }.getOrElse {
                _errorMessage.value = "Cannot open binary or unreadable file as text."
                return@launch
            }
            val type = EditorFileType.fromFileName(file.name) ?: EditorFileType.TXT
            _activeEditor.value = EditorDocumentState(
                file = file,
                relativePath = rel,
                fileType = type,
                content = text,
                savedContent = text,
                isTooLargeForHighlighting = text.length > 80_000
            )
        }
    }

    fun updateEditorContent(newContent: String) {
        val current = _activeEditor.value ?: return
        if (newContent == current.content) return
        val newUndo = (current.undoStack + current.content).takeLast(40)
        _activeEditor.value = current.copy(
            content = newContent,
            undoStack = newUndo,
            redoStack = emptyList()
        )
    }

    fun undoEditor() {
        val current = _activeEditor.value ?: return
        if (current.undoStack.isEmpty()) return
        val previous = current.undoStack.last()
        _activeEditor.value = current.copy(
            content = previous,
            undoStack = current.undoStack.dropLast(1),
            redoStack = (current.redoStack + current.content).takeLast(40)
        )
    }

    fun redoEditor() {
        val current = _activeEditor.value ?: return
        if (current.redoStack.isEmpty()) return
        val next = current.redoStack.last()
        _activeEditor.value = current.copy(
            content = next,
            undoStack = (current.undoStack + current.content).takeLast(40),
            redoStack = current.redoStack.dropLast(1)
        )
    }

    fun saveActiveEditorFile(silent: Boolean = false) {
        val editor = _activeEditor.value ?: return
        val currentProj = _project.value ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                editor.file.writeText(editor.content)
                val projDir = repository.workspace.getProjectDir(currentProj.folderName)
                val editsDir = File(projDir, "edits").apply { mkdirs() }
                if (editor.relativePath.startsWith("smali")) {
                    File(editsDir, "smali_modified.flag").writeText("1")
                } else if (editor.relativePath.startsWith("resources/res/layout")) {
                    File(editsDir, "xml_layout_modified.flag").writeText("1")
                }
            }.onSuccess {
                _activeEditor.value = editor.copy(savedContent = editor.content)
                val updatedProj = repository.markProjectModified(currentProj)
                _project.value = updatedProj
                if (editor.relativePath.endsWith("strings.xml") || editor.relativePath.endsWith("colors.xml")) {
                    refreshCustomization(updatedProj)
                }
                refreshResources(updatedProj)
                if (!silent) {
                    _statusMessage.value = "Saved ${editor.file.name}"
                }
            }.onFailure { err ->
                _errorMessage.value = "Failed to save file: ${err.message}"
            }
        }
    }

    fun closeEditor() {
        _activeEditor.value = null
        browseDirectory(_currentBrowseRelativePath.value)
    }

    fun createNewFileInCurrentDir(fileName: String, fileType: EditorFileType, openAfterCreate: Boolean = true) {
        val currentProj = _project.value ?: return
        val cleanName = fileName.trim().replace("/", "_")
        if (cleanName.isBlank()) {
            _errorMessage.value = "Filename cannot be empty."
            return
        }
        val finalName = if ('.' in cleanName) cleanName else "$cleanName.${fileType.extensions.first()}"
        viewModelScope.launch(Dispatchers.IO) {
            val projDir = repository.workspace.getProjectDir(currentProj.folderName)
            val decodedDir = File(projDir, "decoded")
            val relDir = _currentBrowseRelativePath.value
            val parent = if (relDir.isBlank()) decodedDir else File(decodedDir, relDir)
            val targetFile = File(parent, finalName)
            if (!targetFile.canonicalPath.startsWith(decodedDir.canonicalPath)) {
                _errorMessage.value = "Invalid file path."
                return@launch
            }
            if (targetFile.exists()) {
                _errorMessage.value = "File '$finalName' already exists in this folder."
                return@launch
            }
            targetFile.parentFile?.mkdirs()
            val template = when (fileType) {
                EditorFileType.XML -> "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n\n</resources>\n"
                EditorFileType.JSON -> "{\n  \n}\n"
                EditorFileType.HTML -> "<!DOCTYPE html>\n<html>\n<head><meta charset=\"utf-8\"></head>\n<body>\n\n</body>\n</html>\n"
                EditorFileType.SMALI -> ".class public Lcom/example/NewClass;\n.super Ljava/lang/Object;\n"
                else -> ""
            }
            targetFile.writeText(template)
            browseDirectory(relDir)
            refreshResources(currentProj)
            if (openAfterCreate) {
                openFileInEditor(targetFile.absolutePath)
            }
        }
    }

    fun renameFileOrResource(absolutePath: String, newName: String) {
        val currentProj = _project.value ?: return
        val cleanName = newName.trim().replace("/", "_")
        if (cleanName.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val src = File(absolutePath)
            if (!src.exists()) return@launch
            val dest = File(src.parentFile, cleanName)
            if (dest.exists()) {
                _errorMessage.value = "A file named '$cleanName' already exists."
                return@launch
            }
            if (src.renameTo(dest)) {
                if (_activeEditor.value?.file?.absolutePath == src.absolutePath) {
                    val decodedDir = File(repository.workspace.getProjectDir(currentProj.folderName), "decoded")
                    val rel = dest.relativeTo(decodedDir).path.replace(File.separatorChar, '/')
                    _activeEditor.value = _activeEditor.value?.copy(
                        file = dest,
                        relativePath = rel,
                        fileType = EditorFileType.fromFileName(dest.name) ?: EditorFileType.TXT
                    )
                }
                browseDirectory(_currentBrowseRelativePath.value)
                refreshResources(currentProj)
                _statusMessage.value = "Renamed to '$cleanName'."
            } else {
                _errorMessage.value = "Could not rename '${src.name}'."
            }
        }
    }

    fun replaceResourceFromUri(item: ResourceFileItem, uri: Uri) {
        val currentProj = _project.value ?: return
        viewModelScope.launch(Dispatchers.IO) {
            repository.workspace.copyUriToFile(uri, File(item.absolutePath))
                .onSuccess {
                    val updated = repository.markProjectModified(currentProj)
                    _project.value = updated
                    refreshResources(updated)
                    _statusMessage.value = "Replaced '${item.name}'."
                }
                .onFailure { err ->
                    _errorMessage.value = "Failed to replace resource: ${err.message}"
                }
        }
    }

    suspend fun findReferencesForResource(item: ResourceFileItem): List<String> {
        val currentProj = _project.value ?: return emptyList()
        return repository.findResourceReferences(currentProj, item)
    }

    fun deleteResource(item: ResourceFileItem) {
        val currentProj = _project.value ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val file = File(item.absolutePath)
            if (file.delete()) {
                val updated = repository.markProjectModified(currentProj)
                _project.value = updated
                refreshResources(updated)
                browseDirectory(_currentBrowseRelativePath.value)
                _statusMessage.value = "Deleted '${item.name}'."
            } else {
                _errorMessage.value = "Failed to delete '${item.name}'."
            }
        }
    }

    private suspend fun refreshResources(entity: ProjectEntity) {
        _resources.value = repository.listProjectResources(entity)
    }

    fun createManualBackup() {
        val currentProj = _project.value ?: return
        viewModelScope.launch {
            val dir = repository.workspace.getProjectDir(currentProj.folderName)
            repository.workspace.createBackupSnapshot(dir)
                .onSuccess { _statusMessage.value = "Backup snapshot saved (${it.name})." }
                .onFailure { _errorMessage.value = "Backup failed: ${it.message}" }
        }
    }

    fun restoreLatestBackup() {
        val currentProj = _project.value ?: return
        viewModelScope.launch {
            val dir = repository.workspace.getProjectDir(currentProj.folderName)
            repository.workspace.restoreLatestBackup(dir)
                .onSuccess { name ->
                    refreshCustomization(currentProj)
                    browseDirectory("")
                    refreshResources(currentProj)
                    _statusMessage.value = "Restored project files from $name."
                }
                .onFailure { err ->
                    _errorMessage.value = err.message ?: "No backup available."
                }
        }
    }

    fun exportProjectZip(destUri: Uri) {
        val currentProj = _project.value ?: return
        viewModelScope.launch {
            val dir = repository.workspace.getProjectDir(currentProj.folderName)
            repository.workspace.exportProjectToZip(dir, destUri)
                .onSuccess { bytes ->
                    _statusMessage.value = "Exported project ZIP (${bytes / 1024} KB)."
                }
                .onFailure { err ->
                    _errorMessage.value = "Export failed: ${err.message}"
                }
        }
    }

    fun buildApk() {
        val currentProj = _project.value ?: return
        if (_activeEditor.value?.isDirty == true) {
            saveActiveEditorFile(silent = true)
        }
        buildJob?.cancel()
        buildJob = viewModelScope.launch {
            _buildProgress.value = BuildProgress("Starting build", "Initializing...", 0)
            repository.buildProjectApk(currentProj, _customization.value) { progress ->
                _buildProgress.value = progress
            }.onSuccess { (updatedProj, finalProgress) ->
                _project.value = updatedProj
                _buildProgress.value = finalProgress
            }.onFailure { err ->
                val currentLogs = _buildProgress.value?.logs.orEmpty()
                _buildProgress.value = BuildProgress(
                    stage = "Build failed",
                    detail = err.message ?: "Build failed.",
                    percent = 0,
                    logs = currentLogs + "ERROR: ${err.message}",
                    isComplete = false,
                    errorMessage = err.message ?: "Build failed."
                )
            }
        }
    }

    fun cancelBuild() {
        buildJob?.cancel()
        _buildProgress.value = null
    }

    fun signBuiltApk(key: SigningKeyEntity, storePassword: String?, keyPassword: String?) {
        val currentProj = _project.value ?: return
        viewModelScope.launch {
            _isSigning.value = true
            _installStatus.value = ApkInstallStatus.Idle
            repository.signBuiltApk(currentProj, key, storePassword, keyPassword)
                .onSuccess { (updatedProj, verification) ->
                    _project.value = updatedProj
                    _verificationResult.value = verification
                    _statusMessage.value = "APK signed and verified (${verification.sha256Fingerprint.take(17)}...)."
                }
                .onFailure { err ->
                    _errorMessage.value = err.message ?: "APK signing failed."
                }
            _isSigning.value = false
        }
    }

    fun installSignedApk() {
        val path = _project.value?.lastSignedApkPath ?: return
        val file = File(path)
        ApkInstallerHelper.installApkWithConfirmation(getApplication(), file) { status ->
            _installStatus.value = status
        }
    }

    fun shareSignedApk() {
        val path = _project.value?.lastSignedApkPath ?: return
        runCatching {
            ApkInstallerHelper.shareApk(getApplication(), File(path))
        }.onFailure { err ->
            _errorMessage.value = "Could not share APK: ${err.message}"
        }
    }

    fun saveSignedApkToUri(destUri: Uri) {
        val path = _project.value?.lastSignedApkPath ?: return
        viewModelScope.launch {
            ApkInstallerHelper.saveApkToUri(getApplication(), File(path), destUri)
                .onSuccess { size ->
                    _statusMessage.value = "Saved signed APK (${size / 1024} KB)."
                }
                .onFailure { err ->
                    _errorMessage.value = "Save failed: ${err.message}"
                }
        }
    }
}

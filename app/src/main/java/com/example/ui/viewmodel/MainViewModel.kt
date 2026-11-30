package com.example.ui.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.ProjectEntity
import com.example.data.local.SigningKeyEntity
import com.example.data.local.UserPreferences
import com.example.data.model.ApkMetadata
import com.example.data.model.DecompileProgress
import com.example.data.model.InstalledAppInfo
import com.example.data.model.SignatureVerificationResult
import com.example.data.repository.ProjectRepository
import com.example.engine.apps.InstalledAppExtractor
import com.example.engine.signing.ApkSignerService
import com.example.ui.theme.ThemePreference
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

data class StagedApkUiState(
    val stagedFile: File,
    val metadata: ApkMetadata
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    val repository = ProjectRepository(application)

    val projects: StateFlow<List<ProjectEntity>> = repository.allProjects
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val signingKeys: StateFlow<List<SigningKeyEntity>> = repository.allSigningKeys
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val preferences: StateFlow<UserPreferences> = repository.preferences.preferencesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserPreferences())

    private val _stagedApk = MutableStateFlow<StagedApkUiState?>(null)
    val stagedApk: StateFlow<StagedApkUiState?> = _stagedApk.asStateFlow()

    private val _isInspectingApk = MutableStateFlow(false)
    val isInspectingApk: StateFlow<Boolean> = _isInspectingApk.asStateFlow()

    private val _decompileProgress = MutableStateFlow<DecompileProgress?>(null)
    val decompileProgress: StateFlow<DecompileProgress?> = _decompileProgress.asStateFlow()

    private val _installedApps = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    val installedApps: StateFlow<List<InstalledAppInfo>> = _installedApps.asStateFlow()

    private val _isLoadingApps = MutableStateFlow(false)
    val isLoadingApps: StateFlow<Boolean> = _isLoadingApps.asStateFlow()

    private val _toolInspectionResult = MutableStateFlow<Pair<ApkMetadata, SignatureVerificationResult?>?>(null)
    val toolInspectionResult: StateFlow<Pair<ApkMetadata, SignatureVerificationResult?>?> =
        _toolInspectionResult.asStateFlow()

    private val _bannerMessage = MutableStateFlow<String?>(null)
    val bannerMessage: StateFlow<String?> = _bannerMessage.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private var activeDecompileJob: Job? = null

    fun clearMessages() {
        _bannerMessage.value = null
        _errorMessage.value = null
    }

    fun inspectSelectedApkUri(uri: Uri) {
        viewModelScope.launch {
            _isInspectingApk.value = true
            _errorMessage.value = null
            repository.stageAndInspectApkUri(uri)
                .onSuccess { (file, meta) ->
                    _stagedApk.value = StagedApkUiState(file, meta)
                }
                .onFailure { err ->
                    _errorMessage.value = err.message ?: "Failed to validate selected APK."
                }
            _isInspectingApk.value = false
        }
    }

    fun dismissStagedApk() {
        _stagedApk.value?.stagedFile?.delete()
        _stagedApk.value = null
    }

    fun importStagedApkIntoProject(projectName: String, onCreated: (String) -> Unit) {
        val staged = _stagedApk.value ?: return
        activeDecompileJob?.cancel()
        activeDecompileJob = viewModelScope.launch {
            _decompileProgress.value = DecompileProgress("Starting import", "Preparing workspace...", 0)
            repository.createProjectFromStagedApk(
                projectName = projectName,
                stagedApkFile = staged.stagedFile,
                metadata = staged.metadata
            ) { progress ->
                _decompileProgress.value = progress
            }.onSuccess { entity ->
                _stagedApk.value = null
                _decompileProgress.value = null
                onCreated(entity.id)
            }.onFailure { err ->
                _decompileProgress.value = DecompileProgress(
                    stage = "Decompilation failed",
                    detail = err.message ?: "Could not decode APK.",
                    percent = 0,
                    isComplete = false,
                    errorMessage = err.message ?: "Could not decode APK."
                )
            }
        }
    }

    fun cancelActiveDecompile() {
        activeDecompileJob?.cancel()
        _decompileProgress.value = null
    }

    fun dismissDecompileProgress() {
        _decompileProgress.value = null
    }

    fun createNewBlankProject(
        name: String,
        packageName: String,
        versionName: String,
        versionCode: Long,
        minSdk: Int,
        targetSdk: Int,
        onCreated: (String) -> Unit
    ) {
        viewModelScope.launch {
            repository.createBlankProject(
                projectName = name,
                packageName = packageName,
                versionName = versionName,
                versionCode = versionCode,
                minSdk = minSdk,
                targetSdk = targetSdk
            ).onSuccess { entity ->
                onCreated(entity.id)
            }.onFailure { err ->
                _errorMessage.value = err.message ?: "Failed to create project."
            }
        }
    }

    fun loadInstalledApps(forceRefresh: Boolean = false) {
        if (!forceRefresh && _installedApps.value.isNotEmpty()) return
        viewModelScope.launch {
            _isLoadingApps.value = true
            runCatching {
                InstalledAppExtractor.queryInstalledLaunchableApps(getApplication())
            }.onSuccess { list ->
                _installedApps.value = list
            }.onFailure { err ->
                _errorMessage.value = err.message ?: "Unable to query installed applications."
            }
            _isLoadingApps.value = false
        }
    }

    fun extractInstalledAppToProject(
        app: InstalledAppInfo,
        projectName: String,
        onCreated: (String) -> Unit
    ) {
        activeDecompileJob?.cancel()
        activeDecompileJob = viewModelScope.launch {
            _decompileProgress.value = DecompileProgress("Exporting installed APK", "Copying ${app.appName}...", 5)
            repository.createProjectFromInstalledApp(app, projectName) { progress ->
                _decompileProgress.value = progress
            }.onSuccess { entity ->
                _decompileProgress.value = null
                onCreated(entity.id)
            }.onFailure { err ->
                _decompileProgress.value = DecompileProgress(
                    stage = "Extraction failed",
                    detail = err.message ?: "Could not extract APK.",
                    percent = 0,
                    errorMessage = err.message ?: "Could not extract APK."
                )
            }
        }
    }

    fun deleteProject(project: ProjectEntity) {
        viewModelScope.launch {
            repository.deleteProject(project)
            _bannerMessage.value = "Deleted project '${project.name}'."
        }
    }

    fun importProjectZip(uri: Uri, onImported: (String) -> Unit) {
        viewModelScope.launch {
            repository.importProjectZip(uri)
                .onSuccess { entity ->
                    _bannerMessage.value = "Imported project '${entity.name}'."
                    onImported(entity.id)
                }
                .onFailure { err ->
                    _errorMessage.value = err.message ?: "Invalid project archive."
                }
        }
    }

    fun inspectAndVerifyApkTool(uri: Uri) {
        viewModelScope.launch {
            _isInspectingApk.value = true
            repository.stageAndInspectApkUri(uri)
                .onSuccess { (file, meta) ->
                    val sig = ApkSignerService.verifyApkSignature(file).getOrNull()
                    _toolInspectionResult.value = meta to sig
                    file.delete()
                }
                .onFailure { err ->
                    _errorMessage.value = err.message ?: "Failed to inspect APK."
                }
            _isInspectingApk.value = false
        }
    }

    fun clearToolInspection() {
        _toolInspectionResult.value = null
    }

    fun createSigningKey(
        displayName: String,
        alias: String,
        storePassword: String,
        keyPassword: String,
        commonName: String,
        organization: String,
        validityYears: Int,
        rememberPassword: Boolean,
        setAsDefault: Boolean
    ) {
        viewModelScope.launch {
            repository.createSigningKey(
                displayName = displayName,
                alias = alias,
                storePassword = storePassword,
                keyPassword = keyPassword,
                commonName = commonName,
                organization = organization,
                validityYears = validityYears,
                rememberPassword = rememberPassword,
                setAsDefault = setAsDefault
            ).onSuccess {
                _bannerMessage.value = "Created signing key '${it.displayName}'."
            }.onFailure { err ->
                _errorMessage.value = err.message ?: "Failed to create signing key."
            }
        }
    }

    fun importSigningKey(
        uri: Uri,
        displayName: String,
        alias: String?,
        storePassword: String,
        keyPassword: String,
        rememberPassword: Boolean,
        setAsDefault: Boolean
    ) {
        viewModelScope.launch {
            repository.importSigningKey(
                uri = uri,
                displayName = displayName,
                alias = alias,
                storePassword = storePassword,
                keyPassword = keyPassword,
                rememberPassword = rememberPassword,
                setAsDefault = setAsDefault
            ).onSuccess {
                _bannerMessage.value = "Imported keystore '${it.displayName}'."
            }.onFailure { err ->
                _errorMessage.value = err.message ?: "Failed to import keystore."
            }
        }
    }

    fun setDefaultSigningKey(id: String) {
        viewModelScope.launch { repository.setDefaultSigningKey(id) }
    }

    fun deleteSigningKey(key: SigningKeyEntity) {
        viewModelScope.launch {
            repository.deleteSigningKey(key)
            _bannerMessage.value = "Removed signing key '${key.displayName}'."
        }
    }

    fun setThemePreference(theme: ThemePreference) {
        viewModelScope.launch { repository.preferences.setThemePreference(theme) }
    }

    fun setEditorFontSize(sizeSp: Int) {
        viewModelScope.launch { repository.preferences.setEditorFontSize(sizeSp) }
    }

    fun setEditorWordWrap(enabled: Boolean) {
        viewModelScope.launch { repository.preferences.setEditorWordWrap(enabled) }
    }

    fun setAutoSaveEditor(enabled: Boolean) {
        viewModelScope.launch { repository.preferences.setAutoSaveEditor(enabled) }
    }

    fun setAutoBackupBeforeBuild(enabled: Boolean) {
        viewModelScope.launch { repository.preferences.setAutoBackupBeforeBuild(enabled) }
    }

    fun setDecodeSmaliOnImport(enabled: Boolean) {
        viewModelScope.launch { repository.preferences.setDecodeSmaliOnImport(enabled) }
    }
}

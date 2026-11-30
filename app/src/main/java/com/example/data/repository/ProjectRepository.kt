package com.example.data.repository

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.example.data.local.ApkStudioDatabase
import com.example.data.local.AppPreferences
import com.example.data.local.ProjectEntity
import com.example.data.local.SigningKeyEntity
import com.example.data.model.ApkMetadata
import com.example.data.model.BuildProgress
import com.example.data.model.CustomizationState
import com.example.data.model.DecompileProgress
import com.example.data.model.EditableColorEntry
import com.example.data.model.EditableStringEntry
import com.example.data.model.InstalledAppInfo
import com.example.data.model.ProjectJsonMetadata
import com.example.data.model.ProjectStatus
import com.example.data.model.ProjectType
import com.example.data.model.ResourceFileItem
import com.example.data.model.SignatureVerificationResult
import com.example.engine.apk.ApkBuilder
import com.example.engine.apk.ApkDecompiler
import com.example.engine.apk.ApkInspector
import com.example.engine.apk.ArscParser
import com.example.engine.apk.BinaryApkPatcher
import com.example.engine.apk.BinaryXmlDecoder
import com.example.engine.apps.InstalledAppExtractor
import com.example.engine.project.ProjectWorkspaceManager
import com.example.engine.signing.ApkSignerService
import com.example.engine.signing.KeystoreManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile

class ProjectRepository(private val context: Context) {
    private val db = ApkStudioDatabase.getInstance(context)
    private val dao = db.projectDao()
    val preferences = AppPreferences(context)
    val workspace = ProjectWorkspaceManager(context)
    val keystoreManager = KeystoreManager(context)

    val allProjects: Flow<List<ProjectEntity>> = dao.observeAllProjects()
    val allSigningKeys: Flow<List<SigningKeyEntity>> = dao.observeAllSigningKeys()

    fun observeProject(id: String): Flow<ProjectEntity?> = dao.observeProjectById(id)

    suspend fun getProject(id: String): ProjectEntity? = dao.getProjectById(id)

    suspend fun getMostRecentProject(): ProjectEntity? = dao.getMostRecentProject()

    suspend fun stageAndInspectApkUri(uri: Uri): Result<Pair<File, ApkMetadata>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val tempDir = File(context.cacheDir, "staged_apks").apply { mkdirs() }
                tempDir.listFiles()?.forEach { it.delete() }
                val displayName = workspace.resolveDisplayName(uri) ?: "imported.apk"
                val stagedFile = File(tempDir, "staged_${System.currentTimeMillis()}.apk")
                workspace.copyUriToFile(uri, stagedFile).getOrThrow()
                val metadata = ApkInspector.validateAndInspect(context, stagedFile, displayName).getOrThrow()
                stagedFile to metadata
            }
        }

    suspend fun createProjectFromStagedApk(
        projectName: String,
        stagedApkFile: File,
        metadata: ApkMetadata,
        projectType: ProjectType = ProjectType.STANDARD_APK,
        isSplitApk: Boolean = false,
        splitPaths: List<String> = emptyList(),
        onProgress: (DecompileProgress) -> Unit
    ): Result<ProjectEntity> = withContext(Dispatchers.IO) {
        val folderName = workspace.createSanitizedFolderName(projectName)
        val projectDir = workspace.initializeProjectDirectories(folderName)
        val projectId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()

        val origApk = File(projectDir, "original/base.apk")
        stagedApkFile.inputStream().use { input ->
            origApk.outputStream().use { output -> input.copyTo(output) }
        }
        if (stagedApkFile.parentFile?.name == "staged_apks") {
            stagedApkFile.delete()
        }

        metadata.iconBitmap?.let { workspace.saveProjectIconPreview(projectDir, it) }

        var entity = ProjectEntity(
            id = projectId,
            name = projectName.trim().ifBlank { metadata.appLabel },
            folderName = folderName,
            originalApkName = metadata.fileName,
            packageName = metadata.packageName,
            versionName = metadata.versionName,
            versionCode = metadata.versionCode,
            minSdk = metadata.minSdk,
            targetSdk = metadata.targetSdk,
            projectType = projectType.name,
            status = ProjectStatus.IMPORTED.name,
            apkSizeBytes = origApk.length(),
            hasIcon = metadata.iconBitmap != null,
            isSplitApk = isSplitApk,
            splitCount = splitPaths.size,
            createdAt = now,
            updatedAt = now
        )
        dao.insertProject(entity)
        syncProjectJson(projectDir, entity, splitPaths.map { File(it).name })

        val prefs = preferences.preferencesFlow.first()
        val decompileResult = ApkDecompiler.decompileApk(
            apkFile = origApk,
            decodedDir = File(projectDir, "decoded"),
            decodeSmali = prefs.decodeSmaliOnImport,
            onProgress = onProgress
        )

        entity = if (decompileResult.isSuccess) {
            entity.copy(
                status = ProjectStatus.DECODED.name,
                updatedAt = System.currentTimeMillis()
            )
        } else {
            entity.copy(
                status = ProjectStatus.DECODE_FAILED.name,
                lastError = decompileResult.exceptionOrNull()?.message ?: "Decompilation failed.",
                updatedAt = System.currentTimeMillis()
            )
        }
        dao.updateProject(entity)
        syncProjectJson(projectDir, entity, splitPaths.map { File(it).name })

        if (decompileResult.isFailure) {
            return@withContext Result.failure(
                decompileResult.exceptionOrNull() ?: IllegalStateException("Decompilation failed")
            )
        }
        Result.success(entity)
    }

    suspend fun createBlankProject(
        projectName: String,
        packageName: String,
        versionName: String,
        versionCode: Long,
        minSdk: Int,
        targetSdk: Int
    ): Result<ProjectEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanName = projectName.trim().ifBlank { "My New App" }
            val cleanPkg = packageName.trim().ifBlank { "com.apkstudio.newapp" }
            val folderName = workspace.createSanitizedFolderName(cleanName)
            val projectDir = workspace.initializeProjectDirectories(folderName)
            val decodedDir = File(projectDir, "decoded")
            val smaliPkgPath = cleanPkg.replace('.', '/')

            // Generate real starter AndroidManifest.xml + MainActivity.smali + values/strings.xml
            val manifestBin = BinaryApkPatcher.buildMinimalBinaryManifest(
                packageName = cleanPkg,
                appName = cleanName,
                versionName = versionName,
                versionCode = versionCode.toInt(),
                minSdk = minSdk,
                targetSdk = targetSdk
            )
            File(decodedDir, "AndroidManifest.xml").writeText(BinaryXmlDecoder.decodeToXml(manifestBin))

            val valuesDir = File(decodedDir, "resources/res/values").apply { mkdirs() }
            File(valuesDir, "strings.xml").writeText(
                """<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="app_name">$cleanName</string>
</resources>
"""
            )
            File(valuesDir, "colors.xml").writeText(
                """<?xml version="1.0" encoding="utf-8"?>
<resources>
    <color name="colorPrimary">#FF84CC16</color>
</resources>
"""
            )
            val smaliDir = File(decodedDir, "smali/$smaliPkgPath").apply { mkdirs() }
            File(smaliDir, "MainActivity.smali").writeText(
                BinaryApkPatcher.generateStarterActivitySmali(cleanPkg, cleanName)
            )
            File(decodedDir, "assets/readme.txt").apply {
                parentFile?.mkdirs()
                writeText("Created with APK Studio\nPackage: $cleanPkg\n")
            }

            val now = System.currentTimeMillis()
            val entity = ProjectEntity(
                id = UUID.randomUUID().toString(),
                name = cleanName,
                folderName = folderName,
                originalApkName = "Blank Template",
                packageName = cleanPkg,
                versionName = versionName,
                versionCode = versionCode,
                minSdk = minSdk,
                targetSdk = targetSdk,
                projectType = ProjectType.NEW_PROJECT.name,
                status = ProjectStatus.DECODED.name,
                createdAt = now,
                updatedAt = now
            )
            dao.insertProject(entity)
            syncProjectJson(projectDir, entity, emptyList())
            entity
        }
    }

    suspend fun createProjectFromInstalledApp(
        app: InstalledAppInfo,
        projectName: String,
        onProgress: (DecompileProgress) -> Unit
    ): Result<ProjectEntity> = withContext(Dispatchers.IO) {
        val folderName = workspace.createSanitizedFolderName(projectName)
        val projectDir = workspace.initializeProjectDirectories(folderName)
        val originalDir = File(projectDir, "original")

        val extracted = InstalledAppExtractor.exportAppApks(app, originalDir)
            .getOrElse { return@withContext Result.failure(it) }

        val iconBmp = InstalledAppExtractor.loadAppIconBitmap(context, app.packageName)
        if (iconBmp != null) {
            workspace.saveProjectIconPreview(projectDir, iconBmp)
        }

        val inspected = ApkInspector.validateAndInspect(context, extracted.baseApkFile, "${app.packageName}.apk")
            .getOrElse { return@withContext Result.failure(it) }

        val projectId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        var entity = ProjectEntity(
            id = projectId,
            name = projectName.trim().ifBlank { app.appName },
            folderName = folderName,
            originalApkName = if (app.isSplitApk) "base.apk (+${app.splitApkPaths.size} splits)" else "base.apk",
            packageName = inspected.packageName,
            versionName = inspected.versionName,
            versionCode = inspected.versionCode,
            minSdk = inspected.minSdk,
            targetSdk = inspected.targetSdk,
            projectType = if (app.isSplitApk) ProjectType.SPLIT_APK.name else ProjectType.EXTRACTED_APP.name,
            status = ProjectStatus.IMPORTED.name,
            apkSizeBytes = extracted.baseApkFile.length(),
            hasIcon = iconBmp != null || inspected.iconBitmap != null,
            isSplitApk = app.isSplitApk,
            splitCount = extracted.splitApkFiles.size,
            createdAt = now,
            updatedAt = now
        )
        dao.insertProject(entity)
        syncProjectJson(projectDir, entity, extracted.splitApkFiles.map { it.name })

        val prefs = preferences.preferencesFlow.first()
        val decompileRes = ApkDecompiler.decompileApk(
            apkFile = extracted.baseApkFile,
            decodedDir = File(projectDir, "decoded"),
            decodeSmali = prefs.decodeSmaliOnImport
        ) { progress ->
            val mergedWarnings = (extracted.warnings + progress.warnings).distinct()
            onProgress(progress.copy(warnings = mergedWarnings))
        }

        entity = if (decompileRes.isSuccess) {
            entity.copy(status = ProjectStatus.DECODED.name, updatedAt = System.currentTimeMillis())
        } else {
            entity.copy(
                status = ProjectStatus.DECODE_FAILED.name,
                lastError = decompileRes.exceptionOrNull()?.message,
                updatedAt = System.currentTimeMillis()
            )
        }
        dao.updateProject(entity)
        syncProjectJson(projectDir, entity, extracted.splitApkFiles.map { it.name })
        if (decompileRes.isFailure) {
            return@withContext Result.failure(decompileRes.exceptionOrNull()!!)
        }
        Result.success(entity)
    }

    suspend fun renameProject(project: ProjectEntity, newName: String): ProjectEntity {
        val trimmed = newName.trim().ifBlank { return project }
        val updated = project.copy(name = trimmed, updatedAt = System.currentTimeMillis())
        dao.updateProject(updated)
        val dir = workspace.getProjectDir(updated.folderName)
        val existingJson = workspace.readProjectJson(dir)
        syncProjectJson(dir, updated, existingJson?.splitFiles.orEmpty())
        return updated
    }

    suspend fun deleteProject(project: ProjectEntity) {
        dao.deleteProjectById(project.id)
        withContext(Dispatchers.IO) {
            workspace.deleteProjectDirectory(project.folderName)
        }
    }

    suspend fun markProjectModified(project: ProjectEntity): ProjectEntity {
        val updated = project.copy(
            status = ProjectStatus.MODIFIED.name,
            updatedAt = System.currentTimeMillis()
        )
        dao.updateProject(updated)
        return updated
    }

    suspend fun loadCustomizationState(project: ProjectEntity): CustomizationState =
        withContext(Dispatchers.IO) {
            val dir = workspace.getProjectDir(project.folderName)
            val originalApk = File(dir, "original/base.apk")
            val decodedDir = File(dir, "decoded")

            var strings = emptyList<EditableStringEntry>()
            var colors = emptyList<EditableColorEntry>()
            var resolvedAppName = project.name

            if (originalApk.exists()) {
                runCatching {
                    ZipFile(originalApk).use { zip ->
                        val arscEntry = zip.getEntry("resources.arsc")
                        val table = arscEntry?.let { zip.getInputStream(it).use { s -> ArscParser.parse(s.readBytes()) } }
                        if (table != null) {
                            strings = table.getAllStrings().map {
                                EditableStringEntry(
                                    name = it.entryName,
                                    value = it.stringValue.orEmpty(),
                                    resourceIdHex = "0x${it.resId.toUInt().toString(16).padStart(8, '0')}"
                                )
                            }
                            colors = table.getAllColors().map {
                                EditableColorEntry(
                                    name = it.entryName,
                                    hexValue = "#${it.data.toUInt().toString(16).padStart(8, '0').uppercase()}",
                                    resourceIdHex = "0x${it.resId.toUInt().toString(16).padStart(8, '0')}"
                                )
                            }
                        }
                    }
                }
            }

            // Override with any edited values in decoded/resources/res/values/strings.xml & colors.xml
            val stringsXml = File(decodedDir, "resources/res/values/strings.xml")
            if (stringsXml.exists()) {
                val parsed = ApkBuilder.parseSimpleValuesXml(stringsXml.readText(), "string")
                if (parsed.isNotEmpty()) {
                    val existingMap = strings.associateBy { it.name }.toMutableMap()
                    for ((k, v) in parsed) {
                        val prev = existingMap[k]
                        existingMap[k] = EditableStringEntry(k, v, prev?.resourceIdHex ?: "custom")
                    }
                    strings = existingMap.values.sortedBy { it.name }
                    parsed["app_name"]?.let { resolvedAppName = it }
                }
            }
            val colorsXml = File(decodedDir, "resources/res/values/colors.xml")
            if (colorsXml.exists()) {
                val parsed = ApkBuilder.parseSimpleValuesXml(colorsXml.readText(), "color")
                if (parsed.isNotEmpty()) {
                    val existingMap = colors.associateBy { it.name }.toMutableMap()
                    for ((k, v) in parsed) {
                        val prev = existingMap[k]
                        existingMap[k] = EditableColorEntry(k, v.uppercase(), prev?.resourceIdHex ?: "custom")
                    }
                    colors = existingMap.values.sortedBy { it.name }
                }
            }

            val customIconFile = File(dir, "edits/custom_icon.png")
            val iconPreviewFile = File(dir, "edits/icon_preview.png")
            val iconPath = when {
                customIconFile.exists() -> customIconFile.absolutePath
                iconPreviewFile.exists() -> iconPreviewFile.absolutePath
                else -> null
            }

            CustomizationState(
                appName = resolvedAppName,
                packageName = project.packageName,
                versionName = project.versionName,
                versionCode = project.versionCode.toString(),
                minSdk = project.minSdk.toString(),
                targetSdk = project.targetSdk.toString(),
                appDescription = "",
                strings = strings,
                colors = colors,
                currentIconPath = iconPath,
                pendingIconPreview = workspace.loadProjectIconPreview(dir),
                hasUnsavedChanges = false
            )
        }

    suspend fun saveCustomizationState(
        project: ProjectEntity,
        state: CustomizationState,
        newIconBitmap: Bitmap?
    ): Result<ProjectEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = workspace.getProjectDir(project.folderName)
            val decodedDir = File(dir, "decoded")
            val valuesDir = File(decodedDir, "resources/res/values").apply { mkdirs() }

            // Persist strings.xml
            val updatedStrings = state.strings.toMutableList()
            val appNameIdx = updatedStrings.indexOfFirst { it.name == "app_name" }
            if (appNameIdx >= 0) {
                updatedStrings[appNameIdx] = updatedStrings[appNameIdx].copy(value = state.appName)
            } else if (state.appName.isNotBlank()) {
                updatedStrings.add(0, EditableStringEntry("app_name", state.appName, "custom"))
            }

            val stringsXml = buildString {
                append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n")
                for (entry in updatedStrings) {
                    val esc = entry.value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                    append("    <string name=\"${entry.name}\">$esc</string>\n")
                }
                append("</resources>\n")
            }
            File(valuesDir, "strings.xml").writeText(stringsXml)

            // Persist colors.xml
            if (state.colors.isNotEmpty()) {
                val colorsXml = buildString {
                    append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n")
                    for (entry in state.colors) {
                        append("    <color name=\"${entry.name}\">${entry.hexValue}</color>\n")
                    }
                    append("</resources>\n")
                }
                File(valuesDir, "colors.xml").writeText(colorsXml)
            }

            // Persist custom icon if changed
            if (newIconBitmap != null) {
                val editsDir = File(dir, "edits").apply { mkdirs() }
                File(editsDir, "custom_icon.png").outputStream().use { out ->
                    newIconBitmap.compress(Bitmap.CompressFormat.PNG, 95, out)
                }
                workspace.saveProjectIconPreview(dir, newIconBitmap)
            }

            val updatedProject = project.copy(
                packageName = state.packageName.ifBlank { project.packageName },
                versionName = state.versionName.ifBlank { project.versionName },
                versionCode = state.versionCode.toLongOrNull() ?: project.versionCode,
                minSdk = state.minSdk.toIntOrNull() ?: project.minSdk,
                targetSdk = state.targetSdk.toIntOrNull() ?: project.targetSdk,
                hasIcon = project.hasIcon || newIconBitmap != null,
                status = ProjectStatus.MODIFIED.name,
                updatedAt = System.currentTimeMillis()
            )
            dao.updateProject(updatedProject)
            syncProjectJson(dir, updatedProject, emptyList())
            updatedProject
        }
    }

    suspend fun buildProjectApk(
        project: ProjectEntity,
        customization: CustomizationState?,
        onProgress: (BuildProgress) -> Unit
    ): Result<Pair<ProjectEntity, BuildProgress>> = withContext(Dispatchers.IO) {
        val dir = workspace.getProjectDir(project.folderName)
        val prefs = preferences.preferencesFlow.first()
        if (prefs.autoBackupBeforeBuild) {
            workspace.createBackupSnapshot(dir)
        }

        val smaliModified = File(dir, "edits/smali_modified.flag").exists()
        val isBlank = project.projectType == ProjectType.NEW_PROJECT.name

        val result = ApkBuilder.buildApk(
            projectDir = dir,
            customization = customization,
            smaliModified = smaliModified,
            isBlankProject = isBlank,
            onProgress = onProgress
        )

        if (result.isSuccess) {
            val progress = result.getOrThrow()
            val updated = project.copy(
                status = ProjectStatus.BUILT.name,
                lastBuiltApkPath = progress.outputApkPath,
                lastError = null,
                updatedAt = System.currentTimeMillis()
            )
            dao.updateProject(updated)
            syncProjectJson(dir, updated, emptyList())
            Result.success(updated to progress)
        } else {
            val err = result.exceptionOrNull()
            val updated = project.copy(
                status = ProjectStatus.BUILD_FAILED.name,
                lastError = err?.message ?: "Build failed.",
                updatedAt = System.currentTimeMillis()
            )
            dao.updateProject(updated)
            Result.failure(err ?: IllegalStateException("Build failed."))
        }
    }

    suspend fun signBuiltApk(
        project: ProjectEntity,
        signingKey: SigningKeyEntity,
        storePassword: String?,
        keyPassword: String?
    ): Result<Pair<ProjectEntity, SignatureVerificationResult>> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = workspace.getProjectDir(project.folderName)
            val builtPath = project.lastBuiltApkPath
                ?: File(dir, "build/unsigned-aligned.apk").absolutePath
            val alignedApk = File(builtPath)
            if (!alignedApk.exists()) {
                throw IllegalStateException("No built APK found. Run 'Build APK' first.")
            }

            val material = keystoreManager.loadSigningMaterial(signingKey, storePassword, keyPassword)
                .getOrThrow()

            val safeName = project.name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "app" }
            val signedApk = File(dir, "build/${safeName}_signed.apk")
            val verification = ApkSignerService.signApk(
                alignedInputApk = alignedApk,
                signedOutputApk = signedApk,
                alias = signingKey.alias,
                material = material,
                minSdkVersion = project.minSdk
            ).getOrThrow()

            val updated = project.copy(
                status = ProjectStatus.SIGNED.name,
                lastSignedApkPath = signedApk.absolutePath,
                updatedAt = System.currentTimeMillis()
            )
            dao.updateProject(updated)
            syncProjectJson(dir, updated, emptyList())
            updated to verification
        }
    }

    suspend fun createSigningKey(
        displayName: String,
        alias: String,
        storePassword: String,
        keyPassword: String,
        commonName: String,
        organization: String,
        validityYears: Int,
        rememberPassword: Boolean,
        setAsDefault: Boolean
    ): Result<SigningKeyEntity> {
        val created = keystoreManager.createNewKeystore(
            displayName = displayName,
            alias = alias,
            storePassword = storePassword,
            keyPassword = keyPassword,
            commonName = commonName,
            organization = organization,
            validityYears = validityYears,
            rememberPassword = rememberPassword
        )
        return created.onSuccess { entity ->
            dao.insertSigningKey(entity)
            if (setAsDefault) dao.setDefaultSigningKey(entity.id)
        }
    }

    suspend fun importSigningKey(
        uri: Uri,
        displayName: String,
        alias: String?,
        storePassword: String,
        keyPassword: String,
        rememberPassword: Boolean,
        setAsDefault: Boolean
    ): Result<SigningKeyEntity> {
        val imported = keystoreManager.importExistingKeystore(
            sourceUri = uri,
            displayName = displayName,
            aliasInput = alias,
            storePassword = storePassword,
            keyPassword = keyPassword,
            rememberPassword = rememberPassword
        )
        return imported.onSuccess { entity ->
            dao.insertSigningKey(entity)
            if (setAsDefault) dao.setDefaultSigningKey(entity.id)
        }
    }

    suspend fun setDefaultSigningKey(id: String) {
        dao.setDefaultSigningKey(id)
    }

    suspend fun deleteSigningKey(key: SigningKeyEntity) {
        dao.deleteSigningKeyById(key.id)
        withContext(Dispatchers.IO) {
            keystoreManager.deleteKeystoreFiles(key)
        }
    }

    suspend fun importProjectZip(uri: Uri): Result<ProjectEntity> = withContext(Dispatchers.IO) {
        workspace.importProjectFromZip(uri).mapCatching { meta ->
            val entity = ProjectEntity(
                id = meta.id,
                name = meta.name,
                folderName = meta.folderName,
                originalApkName = meta.originalApkName,
                packageName = meta.packageName,
                versionName = meta.versionName,
                versionCode = meta.versionCode,
                minSdk = meta.minSdk,
                targetSdk = meta.targetSdk,
                projectType = meta.projectType,
                status = meta.status,
                isSplitApk = meta.isSplitApk,
                splitCount = meta.splitFiles.size,
                createdAt = meta.createdAt,
                updatedAt = System.currentTimeMillis()
            )
            dao.insertProject(entity)
            entity
        }
    }

    suspend fun listProjectResources(project: ProjectEntity): List<ResourceFileItem> {
        return workspace.listResources(workspace.getProjectDir(project.folderName))
    }

    suspend fun findResourceReferences(project: ProjectEntity, item: ResourceFileItem): List<String> {
        return workspace.findReferencingFiles(workspace.getProjectDir(project.folderName), item)
    }

    private fun syncProjectJson(dir: File, entity: ProjectEntity, splitFiles: List<String>) {
        val prevSplits = workspace.readProjectJson(dir)?.splitFiles.orEmpty()
        workspace.writeProjectJson(
            dir,
            ProjectJsonMetadata(
                id = entity.id,
                name = entity.name,
                folderName = entity.folderName,
                originalApkName = entity.originalApkName,
                packageName = entity.packageName,
                versionName = entity.versionName,
                versionCode = entity.versionCode,
                minSdk = entity.minSdk,
                targetSdk = entity.targetSdk,
                projectType = entity.projectType,
                status = entity.status,
                isSplitApk = entity.isSplitApk,
                splitFiles = if (splitFiles.isNotEmpty()) splitFiles else prevSplits,
                createdAt = entity.createdAt,
                updatedAt = entity.updatedAt
            )
        )
    }
}

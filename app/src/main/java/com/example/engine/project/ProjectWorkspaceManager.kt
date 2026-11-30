package com.example.engine.project

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import com.example.data.model.ProjectJsonMetadata
import com.example.data.model.ResourceCategory
import com.example.data.model.ResourceFileItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class ProjectWorkspaceManager(private val context: Context) {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    val projectsRootDir: File
        get() {
            val base = context.getExternalFilesDir(null) ?: context.filesDir
            return File(base, "APK Studio Projects").apply { mkdirs() }
        }

    fun getProjectDir(folderName: String): File = File(projectsRootDir, folderName)

    fun createSanitizedFolderName(projectName: String): String {
        val base = projectName.trim()
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('_')
            .ifBlank { "APK_Project" }
            .take(40)
        var candidate = base
        var idx = 2
        while (File(projectsRootDir, candidate).exists()) {
            candidate = "${base}_$idx"
            idx++
        }
        return candidate
    }

    fun initializeProjectDirectories(folderName: String): File {
        val root = getProjectDir(folderName).apply { mkdirs() }
        File(root, "original").mkdirs()
        File(root, "decoded/resources").mkdirs()
        File(root, "decoded/smali").mkdirs()
        File(root, "decoded/assets").mkdirs()
        File(root, "edits").mkdirs()
        File(root, "backups").mkdirs()
        File(root, "build").mkdirs()
        return root
    }

    fun writeProjectJson(projectDir: File, meta: ProjectJsonMetadata) {
        File(projectDir, "project.json").writeText(json.encodeToString(meta))
    }

    fun readProjectJson(projectDir: File): ProjectJsonMetadata? {
        val file = File(projectDir, "project.json")
        if (!file.exists()) return null
        return runCatching { json.decodeFromString<ProjectJsonMetadata>(file.readText()) }.getOrNull()
    }

    suspend fun copyUriToFile(uri: Uri, destFile: File): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            destFile.parentFile?.mkdirs()
            val displayName = resolveDisplayName(uri) ?: destFile.name
            context.contentResolver.openInputStream(uri)?.use { input ->
                destFile.outputStream().use { output -> input.copyTo(output) }
            } ?: throw IllegalArgumentException("Could not read selected file URI.")
            displayName
        }
    }

    fun resolveDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
    }

    suspend fun saveProjectIconPreview(projectDir: File, bitmap: Bitmap) = withContext(Dispatchers.IO) {
        val editsDir = File(projectDir, "edits").apply { mkdirs() }
        File(editsDir, "icon_preview.png").outputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 95, out)
        }
    }

    fun loadProjectIconPreview(projectDir: File): Bitmap? {
        val custom = File(projectDir, "edits/custom_icon.png")
        if (custom.exists()) return BitmapFactory.decodeFile(custom.absolutePath)
        val preview = File(projectDir, "edits/icon_preview.png")
        if (preview.exists()) return BitmapFactory.decodeFile(preview.absolutePath)
        return null
    }

    suspend fun createBackupSnapshot(projectDir: File): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val backupsDir = File(projectDir, "backups").apply { mkdirs() }
            val existing = backupsDir.listFiles()?.sortedByDescending { it.lastModified() }.orEmpty()
            // Keep max 3 rolling backups to prevent unbounded storage growth
            existing.drop(2).forEach { it.delete() }

            val backupZip = File(backupsDir, "backup_${System.currentTimeMillis()}.zip")
            val decodedDir = File(projectDir, "decoded")
            val editsDir = File(projectDir, "edits")
            ZipOutputStream(backupZip.outputStream().buffered()).use { zos ->
                addDirToZip(decodedDir, "decoded", zos)
                addDirToZip(editsDir, "edits", zos)
                val pj = File(projectDir, "project.json")
                if (pj.exists()) {
                    zos.putNextEntry(ZipEntry("project.json"))
                    pj.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
            backupZip
        }
    }

    suspend fun restoreLatestBackup(projectDir: File): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val backupsDir = File(projectDir, "backups")
            val latest = backupsDir.listFiles { f -> f.extension == "zip" }
                ?.maxByOrNull { it.lastModified() }
                ?: throw IllegalStateException("No backup snapshot exists for this project.")

            val decodedDir = File(projectDir, "decoded")
            val editsDir = File(projectDir, "edits")
            decodedDir.deleteRecursively()
            editsDir.deleteRecursively()

            ZipFile(latest).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.isDirectory) continue
                    if (entry.name.contains("..") || entry.name.startsWith("/")) continue
                    val target = File(projectDir, entry.name)
                    if (!target.canonicalPath.startsWith(projectDir.canonicalPath)) continue
                    target.parentFile?.mkdirs()
                    zip.getInputStream(entry).use { input ->
                        target.outputStream().use { output -> input.copyTo(output) }
                    }
                }
            }
            latest.name
        }
    }

    suspend fun listResources(projectDir: File): List<ResourceFileItem> = withContext(Dispatchers.IO) {
        val decodedDir = File(projectDir, "decoded")
        if (!decodedDir.exists()) return@withContext emptyList()
        val items = mutableListOf<ResourceFileItem>()

        decodedDir.walkTopDown()
            .filter { it.isFile && !it.path.contains("${File.separator}smali") }
            .forEach { file ->
                val rel = file.relativeTo(decodedDir).path.replace(File.separatorChar, '/')
                val ext = file.extension.lowercase()
                val isImg = ext in setOf("png", "jpg", "jpeg", "webp")
                val category = classifyResource(rel, ext)
                val isText = ext in setOf("xml", "txt", "json", "html", "css", "js", "properties", "pro")
                items.add(
                    ResourceFileItem(
                        name = file.name,
                        relativePath = rel,
                        absolutePath = file.absolutePath,
                        sizeBytes = file.length(),
                        category = category,
                        isEditableText = isText,
                        isImage = isImg,
                        lastModified = file.lastModified()
                    )
                )
            }
        items.sortedWith(compareBy({ it.category.ordinal }, { it.relativePath }))
    }

    suspend fun findReferencingFiles(projectDir: File, resourceFile: ResourceFileItem): List<String> =
        withContext(Dispatchers.IO) {
            val decodedDir = File(projectDir, "decoded")
            val baseName = resourceFile.name.substringBeforeLast('.')
            if (baseName.length < 2) return@withContext emptyList()

            val resTypeDir = resourceFile.relativePath
                .substringAfter("resources/res/", "")
                .substringBefore("/")
                .substringBefore("-")
            val refPattern = if (resTypeDir.isNotEmpty()) "@$resTypeDir/$baseName" else baseName

            val matches = mutableListOf<String>()
            decodedDir.walkTopDown()
                .filter {
                    it.isFile &&
                        it.absolutePath != resourceFile.absolutePath &&
                        it.length() < 512_000L &&
                        it.extension.lowercase() in setOf("xml", "smali", "json", "html", "js", "java", "kt")
                }
                .forEach { candidate ->
                    val content = runCatching { candidate.readText() }.getOrNull() ?: return@forEach
                    if (content.contains(refPattern) || content.contains(resourceFile.name)) {
                        matches.add(candidate.relativeTo(decodedDir).path.replace(File.separatorChar, '/'))
                    }
                    if (matches.size >= 15) return@forEach
                }
            matches
        }

    suspend fun exportProjectToZip(projectDir: File, destUri: Uri): Result<Long> =
        withContext(Dispatchers.IO) {
            runCatching {
                val tempZip = File(context.cacheDir, "export_${System.currentTimeMillis()}.zip")
                try {
                    ZipOutputStream(tempZip.outputStream().buffered()).use { zos ->
                        addDirToZip(projectDir, projectDir.name, zos)
                    }
                    context.contentResolver.openOutputStream(destUri)?.use { out ->
                        tempZip.inputStream().use { it.copyTo(out) }
                    } ?: throw IllegalStateException("Could not open destination URI for writing.")
                    tempZip.length()
                } finally {
                    tempZip.delete()
                }
            }
        }

    suspend fun importProjectFromZip(zipUri: Uri): Result<ProjectJsonMetadata> =
        withContext(Dispatchers.IO) {
            runCatching {
                val tempZip = File(context.cacheDir, "import_proj_${System.currentTimeMillis()}.zip")
                try {
                    context.contentResolver.openInputStream(zipUri)?.use { input ->
                        tempZip.outputStream().use { it.write(input.readBytes()) }
                    } ?: throw IllegalArgumentException("Unable to read selected ZIP archive.")

                    ZipFile(tempZip).use { zip ->
                        val entries = zip.entries().asSequence().toList()
                        if (entries.isEmpty()) {
                            throw IllegalArgumentException("Selected ZIP archive is empty.")
                        }
                        val hasAndroidApkRoot = entries.any { it.name == "AndroidManifest.xml" }
                        val projectJsonEntry = entries.firstOrNull {
                            it.name == "project.json" || it.name.endsWith("/project.json")
                        }
                        if (projectJsonEntry == null) {
                            if (hasAndroidApkRoot) {
                                throw IllegalArgumentException(
                                    "This file is a compiled APK package, not an APK Studio project ZIP. Use 'Import APK' on the Home screen instead."
                                )
                            }
                            throw IllegalArgumentException(
                                "Invalid APK Studio project archive: missing project.json."
                            )
                        }

                        val rootPrefix = projectJsonEntry.name.removeSuffix("project.json")
                        val rawJson = zip.getInputStream(projectJsonEntry).use { it.readBytes().decodeToString() }
                        val parsedMeta = json.decodeFromString<ProjectJsonMetadata>(rawJson)
                        val newFolderName = createSanitizedFolderName(parsedMeta.name)
                        val targetDir = initializeProjectDirectories(newFolderName)

                        for (entry in entries) {
                            if (entry.isDirectory) continue
                            val rel = entry.name.removePrefix(rootPrefix)
                            if (rel.isEmpty() || rel.contains("..") || rel.startsWith("/")) continue
                            val outFile = File(targetDir, rel)
                            if (!outFile.canonicalPath.startsWith(targetDir.canonicalPath)) continue
                            outFile.parentFile?.mkdirs()
                            zip.getInputStream(entry).use { input ->
                                outFile.outputStream().use { output -> input.copyTo(output) }
                            }
                        }

                        val updatedMeta = parsedMeta.copy(
                            id = java.util.UUID.randomUUID().toString(),
                            folderName = newFolderName,
                            updatedAt = System.currentTimeMillis()
                        )
                        writeProjectJson(targetDir, updatedMeta)
                        updatedMeta
                    }
                } finally {
                    tempZip.delete()
                }
            }
        }

    fun deleteProjectDirectory(folderName: String) {
        val dir = getProjectDir(folderName)
        if (dir.exists()) dir.deleteRecursively()
    }

    private fun addDirToZip(dir: File, prefix: String, zos: ZipOutputStream) {
        if (!dir.exists()) return
        dir.walkTopDown().filter { it.isFile }.forEach { file ->
            val rel = file.relativeTo(dir).path.replace(File.separatorChar, '/')
            zos.putNextEntry(ZipEntry("$prefix/$rel"))
            file.inputStream().use { it.copyTo(zos) }
            zos.closeEntry()
        }
    }

    private fun classifyResource(relativePath: String, ext: String): ResourceCategory {
        val lower = relativePath.lowercase()
        return when {
            lower.startsWith("assets/") -> ResourceCategory.ASSETS
            "mipmap" in lower || ("ic_launcher" in lower && ext in setOf("png", "webp", "xml")) -> ResourceCategory.ICONS
            "/layout" in lower -> ResourceCategory.LAYOUTS
            "/values" in lower -> ResourceCategory.VALUES
            ext in setOf("png", "jpg", "jpeg", "webp") -> ResourceCategory.IMAGES
            ext == "xml" -> ResourceCategory.XML
            else -> ResourceCategory.OTHER
        }
    }
}

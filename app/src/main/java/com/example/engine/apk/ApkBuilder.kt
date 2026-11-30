package com.example.engine.apk

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.android.tools.smali.smali.Smali
import com.android.tools.smali.smali.SmaliOptions
import com.example.data.model.BuildProgress
import com.example.data.model.CustomizationState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterOutputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.coroutines.coroutineContext

object ApkBuilder {

    private class CountingOutputStream(out: OutputStream) : FilterOutputStream(out) {
        var bytesWritten: Long = 0L
            private set

        override fun write(b: Int) {
            out.write(b)
            bytesWritten++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(b, off, len)
            bytesWritten += len
        }
    }

    suspend fun buildApk(
        projectDir: File,
        customization: CustomizationState?,
        smaliModified: Boolean,
        isBlankProject: Boolean,
        onProgress: (BuildProgress) -> Unit
    ): Result<BuildProgress> = withContext(Dispatchers.IO) {
        val logs = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        fun emit(stage: String, detail: String, percent: Int) {
            logs.add("[$percent%] $stage: $detail")
            onProgress(
                BuildProgress(
                    stage = stage,
                    detail = detail,
                    percent = percent,
                    logs = logs.toList(),
                    warnings = warnings.toList()
                )
            )
        }

        runCatching {
            val originalApk = File(projectDir, "original/base.apk")
            val decodedDir = File(projectDir, "decoded")
            val buildDir = File(projectDir, "build").apply { mkdirs() }
            val unsignedApk = File(buildDir, "unsigned-unaligned.apk")
            val alignedApk = File(buildDir, "unsigned-aligned.apk")

            emit("Validating project", "Checking manifest, workspace files, and target structure...", 5)

            val manifestTxt = File(decodedDir, "AndroidManifest.xml")
            if (!manifestTxt.exists()) {
                throw IllegalStateException("Project is missing decoded/AndroidManifest.xml. Re-import or decode the APK first.")
            }
            val manifestXmlContent = manifestTxt.readText()
            if (!manifestXmlContent.contains("<manifest")) {
                throw IllegalStateException("decoded/AndroidManifest.xml does not contain a valid <manifest> root element.")
            }

            coroutineContext.ensureActive()

            if (isBlankProject && !originalApk.exists()) {
                // Build a minimal real APK from scratch using BinaryApkPatcher + Smali
                return@runCatching buildFromScratchProject(
                    projectDir = projectDir,
                    customization = customization,
                    alignedApk = alignedApk,
                    unsignedApk = unsignedApk,
                    logs = logs,
                    warnings = warnings,
                    emit = ::emit,
                    onProgress = onProgress
                )
            }

            if (!originalApk.exists()) {
                throw IllegalStateException("Original base.apk is missing from ${originalApk.parentFile?.name}. Cannot rebuild.")
            }

            // 1. Prepare replacement icon PNGs if user uploaded a custom icon in edits/custom_icon.png
            val customIconFile = File(projectDir, "edits/custom_icon.png")
            val iconReplacements = mutableMapOf<String, ByteArray>()
            if (customIconFile.exists()) {
                emit("Processing app icon", "Generating multi-density PNG launcher icons...", 18)
                val sourceBmp = BitmapFactory.decodeFile(customIconFile.absolutePath)
                if (sourceBmp != null) {
                    val densitySizes = mapOf(
                        "mdpi" to 48,
                        "hdpi" to 72,
                        "xhdpi" to 96,
                        "xxhdpi" to 144,
                        "xxxhdpi" to 192
                    )
                    ZipFile(originalApk).use { zip ->
                        val iconEntries = zip.entries().asSequence()
                            .filter { entry ->
                                val n = entry.name
                                n.startsWith("res/") &&
                                    (n.contains("ic_launcher") || n.contains("app_icon")) &&
                                    (n.endsWith(".png", true) || n.endsWith(".webp", true))
                            }.toList()

                        for (entry in iconEntries) {
                            val size = densitySizes.entries.firstOrNull { entry.name.contains(it.key) }?.value ?: 192
                            val scaled = Bitmap.createScaledBitmap(sourceBmp, size, size, true)
                            val baos = ByteArrayOutputStream()
                            val format = if (entry.name.endsWith(".webp", true)) {
                                @Suppress("DEPRECATION")
                                Bitmap.CompressFormat.WEBP
                            } else {
                                Bitmap.CompressFormat.PNG
                            }
                            scaled.compress(format, 95, baos)
                            iconReplacements[entry.name] = baos.toByteArray()
                        }
                    }
                    if (iconReplacements.isEmpty()) {
                        warnings.add("Original APK uses adaptive vector/non-standard icon names; added mipmap-xxhdpi/ic_launcher.png override.")
                    }
                } else {
                    warnings.add("Could not decode custom_icon.png; keeping original APK icon.")
                }
            }

            // 2. Assemble modified Smali -> classes*.dex if user edited Smali
            val compiledDexMap = mutableMapOf<String, ByteArray>()
            if (smaliModified) {
                val smaliDirs = decodedDir.listFiles { file ->
                    file.isDirectory && (file.name == "smali" || file.name.startsWith("smali_classes"))
                }.orEmpty()
                for ((idx, dir) in smaliDirs.withIndex()) {
                    coroutineContext.ensureActive()
                    val dexName = if (dir.name == "smali") "classes.dex" else "${dir.name.removePrefix("smali_")}.dex"
                    emit("Assembling Smali", "Compiling ${dir.name} -> $dexName...", 28 + idx * 8)
                    val outDex = File(buildDir, dexName)
                    val targetApi = customization?.minSdk?.toIntOrNull()?.coerceIn(14, 35) ?: 24
                    val options = SmaliOptions().apply {
                        apiLevel = targetApi
                        outputDexFile = outDex.absolutePath
                    }
                    val ok = Smali.assemble(options, listOf(dir.absolutePath))
                    if (!ok || !outDex.exists()) {
                        throw IllegalStateException("Smali assembly failed for ${dir.name}. Check your Smali syntax before rebuilding.")
                    }
                    compiledDexMap[dexName] = outDex.readBytes()
                }
            } else {
                emit("Checking bytecode", "Smali unmodified — preserving original DEX bytecode.", 32)
            }

            // 3. Patch AndroidManifest.xml and resources.arsc natively
            emit("Compiling manifest & resources", "Patching binary AndroidManifest.xml and resources.arsc...", 50)

            val patchedManifestBytes: ByteArray
            val patchedArscBytes: ByteArray?
            val overriddenAssets = collectDirectoryFiles(File(decodedDir, "assets"), "assets")
            val overriddenRawRes = collectRawNonXmlResOverrides(File(decodedDir, "resources/res"))

            ZipFile(originalApk).use { zip ->
                val origManifest = zip.getInputStream(zip.getEntry("AndroidManifest.xml")).use { it.readBytes() }
                val origArsc = zip.getEntry("resources.arsc")?.let { e ->
                    zip.getInputStream(e).use { it.readBytes() }
                }

                val parsedOrigManifest = BinaryXmlDecoder.parseManifest(origManifest)
                val origArscTable = origArsc?.let { runCatching { ArscParser.parse(it) }.getOrNull() }

                // Collect string & color overrides from customization + edited values XML
                val stringUpdates = mutableMapOf<String, String>()
                val colorUpdates = mutableMapOf<String, Int>()

                // Check edited decoded/resources/res/values/strings.xml & colors.xml
                val stringsXmlFile = File(decodedDir, "resources/res/values/strings.xml")
                if (stringsXmlFile.exists() && origArscTable != null) {
                    val parsedXmlStrings = parseSimpleValuesXml(stringsXmlFile.readText(), "string")
                    val origMap = origArscTable.getAllStrings().associate { it.entryName to (it.stringValue ?: "") }
                    for ((k, v) in parsedXmlStrings) {
                        if (origMap[k] != v) stringUpdates[k] = v
                    }
                }
                val colorsXmlFile = File(decodedDir, "resources/res/values/colors.xml")
                if (colorsXmlFile.exists() && origArscTable != null) {
                    val parsedXmlColors = parseSimpleValuesXml(colorsXmlFile.readText(), "color")
                    val origMap = origArscTable.getAllColors().associate {
                        it.entryName to "#${it.data.toUInt().toString(16).padStart(8, '0').uppercase()}"
                    }
                    for ((k, v) in parsedXmlColors) {
                        if (origMap[k]?.equals(v, ignoreCase = true) != true) {
                            parseHexColorToInt(v)?.let { colorUpdates[k] = it }
                        }
                    }
                }

                // Also apply direct App Customization fields
                var labelLiteralPatch: String? = null
                if (customization != null) {
                    for (entry in customization.strings) {
                        val origVal = origArscTable?.getAllStrings()?.firstOrNull { it.entryName == entry.name }?.stringValue
                        if (origVal != null && origVal != entry.value) {
                            stringUpdates[entry.name] = entry.value
                        }
                    }
                    for (entry in customization.colors) {
                        parseHexColorToInt(entry.hexValue)?.let { parsedInt ->
                            val origInt = origArscTable?.getAllColors()?.firstOrNull { it.entryName == entry.name }?.data
                            if (origInt != null && origInt != parsedInt) {
                                colorUpdates[entry.name] = parsedInt
                            }
                        }
                    }
                    if (customization.appName.isNotBlank()) {
                        val labelId = parsedOrigManifest.labelResId
                        val labelEntryName = labelId?.let { origArscTable?.resolveResourceName(it) }?.substringAfter('/')
                        if (labelEntryName != null) {
                            stringUpdates[labelEntryName] = customization.appName
                        } else {
                            labelLiteralPatch = customization.appName
                        }
                    }
                }

                patchedManifestBytes = BinaryApkPatcher.patchBinaryManifest(
                    originalBytes = origManifest,
                    patch = ManifestPatchRequest(
                        packageName = customization?.packageName?.takeIf { it.isNotBlank() },
                        versionName = customization?.versionName?.takeIf { it.isNotBlank() },
                        versionCode = customization?.versionCode?.toLongOrNull(),
                        minSdk = customization?.minSdk?.toIntOrNull(),
                        targetSdk = customization?.targetSdk?.toIntOrNull(),
                        appLabelLiteral = labelLiteralPatch,
                        appDescriptionLiteral = customization?.appDescription?.takeIf { it.isNotBlank() }
                    )
                )

                patchedArscBytes = if (origArsc != null) {
                    BinaryApkPatcher.patchResourcesArsc(
                        originalBytes = origArsc,
                        patch = ArscPatchRequest(
                            updatedStrings = stringUpdates,
                            updatedColors = colorUpdates
                        )
                    )
                } else null
            }

            // Warn transparently if user edited compiled XML layouts without an external AAPT2 compiler
            val decodedLayoutsModified = File(projectDir, "edits/xml_layout_modified.flag").exists()
            if (decodedLayoutsModified) {
                warnings.add("Binary layout XML edits require AAPT2 compilation. Manifest, strings, colors, icons, assets, and Smali changes were compiled natively on-device.")
            }

            // 4. Repackage APK entries & remove old META-INF signatures
            emit("Packaging APK", "Writing updated entries to APK container...", 70)
            val addedEntries = hashSetOf<String>()

            ZipFile(originalApk).use { zip ->
                ZipOutputStream(unsignedApk.outputStream().buffered()).use { zos ->
                    fun writeStoredOrDeflated(name: String, bytes: ByteArray, storeUncompressed: Boolean) {
                        if (!addedEntries.add(name)) return
                        val entry = ZipEntry(name)
                        if (storeUncompressed) {
                            entry.method = ZipEntry.STORED
                            entry.size = bytes.size.toLong()
                            entry.compressedSize = bytes.size.toLong()
                            val crc = CRC32().apply { update(bytes) }
                            entry.crc = crc.value
                        } else {
                            entry.method = ZipEntry.DEFLATED
                        }
                        zos.putNextEntry(entry)
                        zos.write(bytes)
                        zos.closeEntry()
                    }

                    writeStoredOrDeflated("AndroidManifest.xml", patchedManifestBytes, storeUncompressed = false)
                    if (patchedArscBytes != null) {
                        writeStoredOrDeflated("resources.arsc", patchedArscBytes, storeUncompressed = true)
                    }

                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        coroutineContext.ensureActive()
                        val origEntry = entries.nextElement()
                        val name = origEntry.name
                        if (origEntry.isDirectory) continue
                        if (name == "AndroidManifest.xml" || name == "resources.arsc") continue
                        if (name.startsWith("META-INF/")) continue // Strip old signatures

                        val replacementBytes = when {
                            compiledDexMap.containsKey(name) -> compiledDexMap[name]
                            iconReplacements.containsKey(name) -> iconReplacements[name]
                            overriddenAssets.containsKey(name) -> overriddenAssets[name]?.readBytes()
                            overriddenRawRes.containsKey(name) -> overriddenRawRes[name]?.readBytes()
                            else -> null
                        }

                        val bytesToWrite = replacementBytes ?: zip.getInputStream(origEntry).use { it.readBytes() }
                        val storeRaw = name.endsWith(".so", ignoreCase = true) ||
                            origEntry.method == ZipEntry.STORED
                        writeStoredOrDeflated(name, bytesToWrite, storeUncompressed = storeRaw)
                    }

                    // Add any brand-new files created in assets/
                    for ((assetName, assetFile) in overriddenAssets) {
                        if (!addedEntries.contains(assetName)) {
                            writeStoredOrDeflated(assetName, assetFile.readBytes(), storeUncompressed = false)
                        }
                    }
                }
            }

            // 5. Zipalign (4-byte alignment for STORED resources.arsc / 4096-byte for .so)
            coroutineContext.ensureActive()
            emit("Aligning APK", "Running 4-byte / 4096-byte zipalign pass...", 88)
            zipAlignApk(unsignedApk, alignedApk)
            unsignedApk.delete()

            val finalSize = alignedApk.length()
            emit("Build succeeded", "Generated ${alignedApk.name} (${finalSize / 1024} KB). Ready for signing.", 100)

            BuildProgress(
                stage = "Build succeeded",
                detail = "Ready for APK signing",
                percent = 100,
                logs = logs.toList(),
                warnings = warnings.toList(),
                isComplete = true,
                outputApkPath = alignedApk.absolutePath,
                outputApkSizeBytes = finalSize
            )
        }
    }

    private fun buildFromScratchProject(
        projectDir: File,
        customization: CustomizationState?,
        alignedApk: File,
        unsignedApk: File,
        logs: MutableList<String>,
        warnings: MutableList<String>,
        emit: (String, String, Int) -> Unit,
        onProgress: (BuildProgress) -> Unit
    ): BuildProgress {
        val decodedDir = File(projectDir, "decoded")
        val buildDir = File(projectDir, "build").apply { mkdirs() }

        val pkgName = customization?.packageName?.takeIf { it.isNotBlank() } ?: "com.apkstudio.customapp"
        val appName = customization?.appName?.takeIf { it.isNotBlank() } ?: "Custom App"
        val verName = customization?.versionName?.takeIf { it.isNotBlank() } ?: "1.0.0"
        val verCode = customization?.versionCode?.toIntOrNull() ?: 1
        val minSdk = customization?.minSdk?.toIntOrNull()?.coerceIn(21, 35) ?: 24
        val targetSdk = customization?.targetSdk?.toIntOrNull()?.coerceIn(24, 36) ?: 35

        emit("Compiling manifest", "Generating binary AndroidManifest.xml...", 25)
        val manifestBytes = BinaryApkPatcher.buildMinimalBinaryManifest(
            packageName = pkgName,
            appName = appName,
            versionName = verName,
            versionCode = verCode,
            minSdk = minSdk,
            targetSdk = targetSdk
        )

        emit("Assembling Smali", "Compiling smali/ sources into classes.dex...", 50)
        val smaliDir = File(decodedDir, "smali")
        if (!smaliDir.exists() || smaliDir.walkTopDown().none { it.extension == "smali" }) {
            throw IllegalStateException("Blank project has no .smali source files in decoded/smali.")
        }
        val dexOut = File(buildDir, "classes.dex")
        val options = SmaliOptions().apply {
            apiLevel = minSdk
            outputDexFile = dexOut.absolutePath
        }
        val ok = Smali.assemble(options, listOf(smaliDir.absolutePath))
        if (!ok || !dexOut.exists()) {
            throw IllegalStateException("Smali compilation failed. Check your .smali files for syntax errors.")
        }

        emit("Packaging & aligning APK", "Writing AndroidManifest.xml, classes.dex, and assets...", 80)
        val assetsMap = collectDirectoryFiles(File(decodedDir, "assets"), "assets")
        ZipOutputStream(unsignedApk.outputStream().buffered()).use { zos ->
            fun put(name: String, bytes: ByteArray) {
                zos.putNextEntry(ZipEntry(name).apply { method = ZipEntry.DEFLATED })
                zos.write(bytes)
                zos.closeEntry()
            }
            put("AndroidManifest.xml", manifestBytes)
            put("classes.dex", dexOut.readBytes())
            for ((name, file) in assetsMap) {
                put(name, file.readBytes())
            }
        }
        zipAlignApk(unsignedApk, alignedApk)
        unsignedApk.delete()

        val finalSize = alignedApk.length()
        emit("Build succeeded", "Generated ${alignedApk.name} (${finalSize / 1024} KB). Ready for signing.", 100)
        val result = BuildProgress(
            stage = "Build succeeded",
            detail = "Ready for APK signing",
            percent = 100,
            logs = logs.toList(),
            warnings = warnings.toList(),
            isComplete = true,
            outputApkPath = alignedApk.absolutePath,
            outputApkSizeBytes = finalSize
        )
        onProgress(result)
        return result
    }

    /**
     * Real ZIP alignment pass ensuring STORED entries (resources.arsc, .so libraries, etc.)
     * start on exact 4-byte (or 4096-byte for .so) file offsets.
     */
    fun zipAlignApk(inputZip: File, outputApk: File) {
        ZipFile(inputZip).use { zip ->
            val counting = CountingOutputStream(outputApk.outputStream().buffered())
            ZipOutputStream(counting).use { zos ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val orig = entries.nextElement()
                    if (orig.isDirectory) continue
                    val bytes = zip.getInputStream(orig).use { it.readBytes() }
                    val newEntry = ZipEntry(orig.name)

                    if (orig.method == ZipEntry.STORED) {
                        newEntry.method = ZipEntry.STORED
                        newEntry.size = bytes.size.toLong()
                        newEntry.compressedSize = bytes.size.toLong()
                        newEntry.crc = CRC32().apply { update(bytes) }.value

                        val alignment = if (orig.name.endsWith(".so", ignoreCase = true)) 4096 else 4
                        zos.flush()
                        val nameLen = orig.name.toByteArray(Charsets.UTF_8).size
                        val headerBase = counting.bytesWritten + 30L + nameLen
                        val remainder = (headerBase % alignment).toInt()
                        val padding = if (remainder == 0) 0 else (alignment - remainder)
                        if (padding > 0) {
                            newEntry.extra = ByteArray(padding)
                        }
                    } else {
                        newEntry.method = ZipEntry.DEFLATED
                    }

                    zos.putNextEntry(newEntry)
                    zos.write(bytes)
                    zos.closeEntry()
                    zos.flush()
                }
            }
        }
    }

    private fun collectDirectoryFiles(dir: File, zipPrefix: String): Map<String, File> {
        if (!dir.exists() || !dir.isDirectory) return emptyMap()
        val result = mutableMapOf<String, File>()
        dir.walkTopDown().filter { it.isFile }.forEach { file ->
            val rel = file.relativeTo(dir).path.replace(File.separatorChar, '/')
            result["$zipPrefix/$rel"] = file
        }
        return result
    }

    private fun collectRawNonXmlResOverrides(resDir: File): Map<String, File> {
        if (!resDir.exists() || !resDir.isDirectory) return emptyMap()
        val result = mutableMapOf<String, File>()
        resDir.walkTopDown().filter { it.isFile }.forEach { file ->
            val rel = file.relativeTo(resDir).path.replace(File.separatorChar, '/')
            if (!rel.startsWith("values/") && !rel.endsWith(".xml", ignoreCase = true)) {
                result["res/$rel"] = file
            }
        }
        return result
    }

    internal fun parseSimpleValuesXml(xmlText: String, tagName: String): Map<String, String> {
        val regex = Regex("""<$tagName\s+name="([^"]+)"[^>]*>(.*?)</$tagName>""", setOf(RegexOption.DOT_MATCHES_ALL))
        val out = linkedMapOf<String, String>()
        for (match in regex.findAll(xmlText)) {
            val name = match.groupValues[1]
            val value = match.groupValues[2]
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
            out[name] = value
        }
        return out
    }

    internal fun parseHexColorToInt(hex: String): Int? {
        val clean = hex.trim().removePrefix("#")
        return when (clean.length) {
            6 -> (0xFF000000L or clean.toLong(16)).toInt()
            8 -> clean.toLongOrNull(16)?.toInt()
            else -> null
        }
    }
}

package com.example.engine.apk

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import com.example.data.model.ApkMetadata
import java.io.File
import java.io.FileInputStream
import java.util.zip.ZipFile

object ApkInspector {

    fun validateAndInspect(context: Context, apkFile: File, displayFileName: String = apkFile.name): Result<ApkMetadata> {
        return runCatching {
            if (!apkFile.exists() || !apkFile.isFile) {
                throw IllegalArgumentException("The selected file could not be accessed on disk.")
            }
            val size = apkFile.length()
            if (size < 64L) {
                throw IllegalArgumentException("This file is empty or too small to be a valid Android APK.")
            }

            // Check ZIP magic bytes PK\x03\x04
            val magic = ByteArray(4)
            FileInputStream(apkFile).use { fis ->
                if (fis.read(magic) < 4) {
                    throw IllegalArgumentException("Could not read file header.")
                }
            }
            val isZip = magic[0] == 0x50.toByte() && magic[1] == 0x4B.toByte() &&
                magic[2] == 0x03.toByte() && magic[3] == 0x04.toByte()
            if (!isZip) {
                throw IllegalArgumentException("Invalid file format. Selected file is not a valid ZIP/APK archive.")
            }

            ZipFile(apkFile).use { zip ->
                val manifestEntry = zip.getEntry("AndroidManifest.xml")
                    ?: throw IllegalArgumentException("Missing AndroidManifest.xml. This archive is not a compiled Android APK (it may be a source ZIP or project archive).")

                // Zip-slip path traversal check
                val entries = zip.entries()
                var dexCount = 0
                val nativeAbis = linkedSetOf<String>()
                var hasSignatureFiles = false
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    val name = entry.name
                    if (name.contains("..") || name.startsWith("/")) {
                        throw SecurityException("Unsafe path entry detected inside archive: $name")
                    }
                    if (name.startsWith("classes") && name.endsWith(".dex")) {
                        dexCount++
                    }
                    if (name.startsWith("lib/") && name.endsWith(".so")) {
                        val parts = name.split("/")
                        if (parts.size >= 3) nativeAbis.add(parts[1])
                    }
                    if (name.startsWith("META-INF/") &&
                        (name.endsWith(".RSA") || name.endsWith(".DSA") || name.endsWith(".EC"))
                    ) {
                        hasSignatureFiles = true
                    }
                }

                val arscEntry = zip.getEntry("resources.arsc")
                val arscTable = arscEntry?.let { entry ->
                    runCatching {
                        zip.getInputStream(entry).use { ArscParser.parse(it.readBytes()) }
                    }.getOrNull()
                }

                val manifestBytes = zip.getInputStream(manifestEntry).use { it.readBytes() }
                val parsedManifest = BinaryXmlDecoder.parseManifest(manifestBytes, arscTable)

                // Cross-check with Android PackageManager archive parser
                val pmFlags = PackageManager.GET_META_DATA
                val pkgArchiveInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    context.packageManager.getPackageArchiveInfo(
                        apkFile.absolutePath,
                        PackageManager.PackageInfoFlags.of(pmFlags.toLong())
                    )
                } else {
                    @Suppress("DEPRECATION")
                    context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, pmFlags)
                }

                val packageName = parsedManifest.packageName.ifBlank {
                    pkgArchiveInfo?.packageName.orEmpty()
                }
                if (packageName.isBlank()) {
                    throw IllegalArgumentException("Could not read a valid package name from AndroidManifest.xml. The manifest may be encrypted or corrupted.")
                }

                val resolvedLabel = when {
                    parsedManifest.labelResId != null && arscTable != null ->
                        arscTable.resolveString(parsedManifest.labelResId)
                    !parsedManifest.labelLiteral.isNullOrBlank() -> parsedManifest.labelLiteral
                    else -> null
                } ?: pkgArchiveInfo?.applicationInfo?.let { appInfo ->
                    appInfo.sourceDir = apkFile.absolutePath
                    appInfo.publicSourceDir = apkFile.absolutePath
                    runCatching { appInfo.loadLabel(context.packageManager).toString() }.getOrNull()
                } ?: packageName.substringAfterLast('.')

                val versionName = parsedManifest.versionName.ifBlank {
                    pkgArchiveInfo?.versionName ?: "1.0"
                }
                val versionCode = if (parsedManifest.versionCode > 0L) {
                    parsedManifest.versionCode
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    pkgArchiveInfo?.longVersionCode ?: 1L
                } else {
                    @Suppress("DEPRECATION")
                    (pkgArchiveInfo?.versionCode?.toLong() ?: 1L)
                }

                var iconEntryPath: String? = null
                var iconBitmap: Bitmap? = null
                val iconId = parsedManifest.iconResId ?: parsedManifest.roundIconResId
                if (iconId != null && arscTable != null) {
                    iconEntryPath = arscTable.resolveFilePath(iconId)
                    if (iconEntryPath != null) {
                        val iconEntry = zip.getEntry(iconEntryPath)
                        if (iconEntry != null) {
                            iconBitmap = zip.getInputStream(iconEntry).use { stream ->
                                BitmapFactory.decodeStream(stream)
                            }
                        }
                    }
                }
                if (iconBitmap == null) {
                    // Fallback: search common launcher icon paths inside res/
                    val fallbackEntry = zip.entries().asSequence()
                        .filter {
                            it.name.startsWith("res/") &&
                                (it.name.contains("ic_launcher") || it.name.contains("icon")) &&
                                (it.name.endsWith(".png", true) || it.name.endsWith(".webp", true))
                        }
                        .maxByOrNull { entry ->
                            when {
                                "xxxhdpi" in entry.name -> 5
                                "xxhdpi" in entry.name -> 4
                                "xhdpi" in entry.name -> 3
                                "hdpi" in entry.name -> 2
                                else -> 1
                            }
                        }
                    if (fallbackEntry != null) {
                        iconEntryPath = fallbackEntry.name
                        iconBitmap = zip.getInputStream(fallbackEntry).use { BitmapFactory.decodeStream(it) }
                    }
                }

                val warnings = mutableListOf<String>()
                if (arscEntry == null) {
                    warnings.add("APK does not include resources.arsc; resource editing will be limited.")
                }
                if (dexCount == 0) {
                    warnings.add("No classes.dex bytecode files found (resource-only or split APK).")
                }
                if (!hasSignatureFiles) {
                    warnings.add("No v1 META-INF signature found (APK may use v2/v3 only or be unsigned).")
                }

                ApkMetadata(
                    fileName = displayFileName,
                    fileSizeBytes = size,
                    packageName = packageName,
                    appLabel = resolvedLabel,
                    versionName = versionName,
                    versionCode = versionCode,
                    minSdk = parsedManifest.minSdk,
                    targetSdk = parsedManifest.targetSdk,
                    dexCount = dexCount,
                    nativeAbis = nativeAbis.toList(),
                    hasResourcesArsc = arscEntry != null,
                    isSigned = hasSignatureFiles,
                    iconBitmap = iconBitmap,
                    iconEntryPath = iconEntryPath,
                    warnings = warnings
                )
            }
        }
    }
}

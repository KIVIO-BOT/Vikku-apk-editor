package com.example.data.model

import android.graphics.Bitmap
import kotlinx.serialization.Serializable

enum class ProjectStatus(val label: String) {
    IMPORTED("Imported"),
    DECODED("Decoded"),
    MODIFIED("Modified"),
    BUILT("Built"),
    SIGNED("Signed"),
    DECODE_FAILED("Decode Failed"),
    BUILD_FAILED("Build Failed")
}

enum class ProjectType(val label: String) {
    STANDARD_APK("Standard APK"),
    SPLIT_APK("Split APK Package"),
    EXTRACTED_APP("Extracted App"),
    NEW_PROJECT("New Project")
}

@Serializable
data class ProjectJsonMetadata(
    val id: String,
    val name: String,
    val folderName: String,
    val originalApkName: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val minSdk: Int,
    val targetSdk: Int,
    val projectType: String,
    val status: String,
    val isSplitApk: Boolean = false,
    val splitFiles: List<String> = emptyList(),
    val createdAt: Long,
    val updatedAt: Long
)

data class ApkMetadata(
    val fileName: String,
    val fileSizeBytes: Long,
    val packageName: String,
    val appLabel: String,
    val versionName: String,
    val versionCode: Long,
    val minSdk: Int,
    val targetSdk: Int,
    val dexCount: Int,
    val nativeAbis: List<String>,
    val hasResourcesArsc: Boolean,
    val isSigned: Boolean,
    val iconBitmap: Bitmap? = null,
    val iconEntryPath: String? = null,
    val warnings: List<String> = emptyList()
)

data class DecompileProgress(
    val stage: String,
    val detail: String,
    val percent: Int,
    val warnings: List<String> = emptyList(),
    val isComplete: Boolean = false,
    val errorMessage: String? = null
)

data class BuildProgress(
    val stage: String,
    val detail: String,
    val percent: Int,
    val logs: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val isComplete: Boolean = false,
    val errorMessage: String? = null,
    val outputApkPath: String? = null,
    val outputApkSizeBytes: Long = 0L
)

data class SignatureVerificationResult(
    val isVerified: Boolean,
    val v1Verified: Boolean,
    val v2Verified: Boolean,
    val v3Verified: Boolean,
    val signerSubject: String,
    val sha256Fingerprint: String,
    val errors: List<String>,
    val warnings: List<String>
)

data class InstalledAppInfo(
    val appName: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val sourceApkPath: String,
    val splitApkPaths: List<String>,
    val isSplitApk: Boolean,
    val isSystemApp: Boolean,
    val totalSizeBytes: Long
)

enum class ResourceCategory(val label: String) {
    ALL("All"),
    IMAGES("Images"),
    ICONS("Icons"),
    LAYOUTS("Layouts"),
    VALUES("Values"),
    XML("XML Files"),
    ASSETS("Assets"),
    OTHER("Other")
}

data class ResourceFileItem(
    val name: String,
    val relativePath: String,
    val absolutePath: String,
    val sizeBytes: Long,
    val category: ResourceCategory,
    val isEditableText: Boolean,
    val isImage: Boolean,
    val lastModified: Long
)

enum class EditorFileType(val displayName: String, val extensions: List<String>) {
    XML("XML", listOf("xml")),
    SMALI("Smali", listOf("smali")),
    JAVA("Java", listOf("java")),
    KOTLIN("Kotlin", listOf("kt", "kts")),
    JSON("JSON", listOf("json")),
    TXT("Text", listOf("txt", "md", "log")),
    HTML("HTML", listOf("html", "htm")),
    CSS("CSS", listOf("css")),
    JAVASCRIPT("JavaScript", listOf("js", "mjs")),
    PROPERTIES("Properties", listOf("properties", "pro", "cfg", "conf"));

    companion object {
        fun fromFileName(fileName: String): EditorFileType? {
            val ext = fileName.substringAfterLast('.', "").lowercase()
            return entries.firstOrNull { ext in it.extensions }
        }
    }
}

data class EditableStringEntry(
    val name: String,
    val value: String,
    val resourceIdHex: String
)

data class EditableColorEntry(
    val name: String,
    val hexValue: String,
    val resourceIdHex: String
)

data class CustomizationState(
    val appName: String = "",
    val packageName: String = "",
    val versionName: String = "",
    val versionCode: String = "",
    val minSdk: String = "",
    val targetSdk: String = "",
    val appDescription: String = "",
    val strings: List<EditableStringEntry> = emptyList(),
    val colors: List<EditableColorEntry> = emptyList(),
    val currentIconPath: String? = null,
    val pendingIconPreview: Bitmap? = null,
    val hasUnsavedChanges: Boolean = false
)

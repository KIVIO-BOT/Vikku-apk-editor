package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.data.model.ProjectStatus
import com.example.data.model.ProjectType

@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey val id: String,
    val name: String,
    val folderName: String,
    val originalApkName: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val minSdk: Int,
    val targetSdk: Int,
    val projectType: String = ProjectType.STANDARD_APK.name,
    val status: String = ProjectStatus.IMPORTED.name,
    val apkSizeBytes: Long = 0L,
    val hasIcon: Boolean = false,
    val isSplitApk: Boolean = false,
    val splitCount: Int = 0,
    val lastBuiltApkPath: String? = null,
    val lastSignedApkPath: String? = null,
    val lastError: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "signing_keys")
data class SigningKeyEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val alias: String,
    val keystoreFileName: String,
    val keystoreType: String,
    val organization: String,
    val validityYears: Int,
    val sha256Fingerprint: String,
    val hasStoredCredentials: Boolean = false,
    val isDefault: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

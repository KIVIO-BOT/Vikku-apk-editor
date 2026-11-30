package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [ProjectEntity::class, SigningKeyEntity::class],
    version = 1,
    exportSchema = false
)
abstract class ApkStudioDatabase : RoomDatabase() {
    abstract fun projectDao(): ProjectDao

    companion object {
        @Volatile
        private var INSTANCE: ApkStudioDatabase? = null

        fun getInstance(context: Context): ApkStudioDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    ApkStudioDatabase::class.java,
                    "apk_studio_db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}

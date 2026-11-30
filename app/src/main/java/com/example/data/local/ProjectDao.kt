package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ProjectDao {
    @Query("SELECT * FROM projects ORDER BY updatedAt DESC")
    fun observeAllProjects(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM projects WHERE id = :id")
    fun observeProjectById(id: String): Flow<ProjectEntity?>

    @Query("SELECT * FROM projects WHERE id = :id")
    suspend fun getProjectById(id: String): ProjectEntity?

    @Query("SELECT * FROM projects ORDER BY updatedAt DESC LIMIT 1")
    suspend fun getMostRecentProject(): ProjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProject(project: ProjectEntity)

    @Update
    suspend fun updateProject(project: ProjectEntity)

    @Query("DELETE FROM projects WHERE id = :id")
    suspend fun deleteProjectById(id: String)

    @Query("SELECT * FROM signing_keys ORDER BY isDefault DESC, createdAt DESC")
    fun observeAllSigningKeys(): Flow<List<SigningKeyEntity>>

    @Query("SELECT * FROM signing_keys WHERE id = :id")
    suspend fun getSigningKeyById(id: String): SigningKeyEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSigningKey(key: SigningKeyEntity)

    @Query("UPDATE signing_keys SET isDefault = (id = :id)")
    suspend fun setDefaultSigningKey(id: String)

    @Query("DELETE FROM signing_keys WHERE id = :id")
    suspend fun deleteSigningKeyById(id: String)
}

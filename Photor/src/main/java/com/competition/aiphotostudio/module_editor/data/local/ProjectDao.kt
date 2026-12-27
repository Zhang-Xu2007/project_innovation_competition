package com.competition.aiphotostudio.module_editor.data.local

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface ProjectDao {
    @Query("SELECT * FROM drafts ORDER BY updatedAt DESC")
    fun observe():Flow<List<ProjectEntity>>
    @Query("SELECT * FROM drafts WHERE projectId=:id")
    suspend fun load(id:String):ProjectEntity?
    @Upsert suspend fun save(project:ProjectEntity)
    @Query("DELETE FROM drafts WHERE projectId=:id")
    suspend fun delete(id:String)
}

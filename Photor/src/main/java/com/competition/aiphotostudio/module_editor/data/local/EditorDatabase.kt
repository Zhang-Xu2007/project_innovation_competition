package com.competition.aiphotostudio.module_editor.data.local

import android.content.Context
import androidx.room.*

@Database(entities=[ProjectEntity::class],version=1,exportSchema=false)
abstract class EditorDatabase:RoomDatabase() {
    abstract fun projects():ProjectDao
    companion object {
        @Volatile private var instance:EditorDatabase?=null
        fun open(context:Context)=instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext,
                EditorDatabase::class.java,"editor-b.db").build().also { instance=it }
        }
    }
}

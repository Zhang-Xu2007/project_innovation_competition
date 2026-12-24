package com.competition.aiphotostudio.module_editor.data.local

import com.competition.aiphotostudio.module_editor.model.TargetPlatform
import androidx.room.*
import java.util.UUID

@Entity(tableName="drafts")
data class ProjectEntity(
    @PrimaryKey val projectId:String=UUID.randomUUID().toString(),
    val title:String,val anchorId:String?=null,val platform:TargetPlatform,
    val candidatePhotosJson:String="[]",val selectedPhotoIdsJson:String="[]",
    val slotReasonsJson:String="{}",val discardedPhotosJson:String="[]",
    val captionTitle:String="",val captionBody:String="",val hashtagsJson:String="[]",
    val bgmId:String="",val planJson:String?=null,val updatedAt:Long=System.currentTimeMillis()
)


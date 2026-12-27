package com.competition.aiphotostudio.module_editor.contract

import com.competition.aiphotostudio.module_editor.model.*
import kotlinx.coroutines.flow.Flow

interface EditorServices {
    val drafts:Flow<List<Project>>
    suspend fun save(project:Project)
    suspend fun delete(id:String)
    suspend fun arrange(input:Project,progress:(String)->Unit):Project
    suspend fun rewrite(input:Project,tone:Tone):Copy
    fun play(track:Track,onEnd:()->Unit):Boolean
    fun stop()
}
// 社区提供已审核的纯数据模板。编辑器不执行模板脚本，也不传出照片。
fun interface TemplateSource { fun observe():Flow<List<Paper>> }
object EditorBindings {
    var services:EditorServices?=null
    var community:TemplateSource?=null
}
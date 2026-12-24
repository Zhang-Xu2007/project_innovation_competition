package com.competition.aiphotostudio.module_editor.ui

import com.competition.aiphotostudio.module_editor.model.Photo
import com.competition.aiphotostudio.module_editor.model.Project
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import java.util.UUID
import java.time.LocalDate
import kotlinx.coroutines.*

import com.google.gson.Gson
import androidx.activity.compose.BackHandler
import com.competition.aiphotostudio.module_editor.model.Platform
import com.competition.aiphotostudio.module_editor.model.papers

data class Memory(val id:String,val title:String,val place:String,val mood:String,val day:String,val photos:List<String>){
    fun createProject():Project {
        require(photos.isNotEmpty() && photos.all { it.startsWith("content://") })
        return Project(title=title,anchorId=id,emotion=mood,platform=Platform.JOURNAL,paper=papers[1],
            photos=photos.distinct().map { Photo(it,it,date=day,location=place) })
    }
}

@Composable fun Memories(v:EditorViewModel) {
    val c=LocalContext.current
    val prefs=remember { c.getSharedPreferences("photor_anchors_v1",0) }
    val gson=remember { Gson() }
    var rows by remember { mutableStateOf(prefs.all.values.mapNotNull {
        runCatching { gson.fromJson(it as String,Memory::class.java) }.getOrNull()
    }.sortedByDescending { it.day }) }
    var title by rememberSaveable { mutableStateOf("") }
    var mood by rememberSaveable { mutableStateOf("") }
    var place by rememberSaveable { mutableStateOf("") }
    var day by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var photos by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf("") }
    var remove by remember { mutableStateOf(false) }
    var recap by rememberSaveable { mutableStateOf(false) }
    val anchor=rows.find { it.id==selected }
    BackHandler(creating || anchor!=null) { creating=false;selected="" }
    val pick=rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { list ->
        if(list.isNotEmpty()){
            photos=ArrayList(list.distinct().filter { it.scheme=="content" }.take(15).map {
                runCatching { c.contentResolver.takePersistableUriPermission(it,Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                    .onFailure { v.note("照片授权可能临时有效") }
                it.toString()
            })
        }
    }
    Text("手动记忆",fontSize=28.sp,fontWeight=FontWeight.Bold)
    if(creating){
        TextButton({creating=false}){Text("返回记忆流")}
        Panel {
            OutlinedTextField(title,{title=it.take(48)},Modifier.fillMaxWidth(),label={Text("事件名称")})
            OutlinedTextField(day,{day=it.take(10)},Modifier.fillMaxWidth(),label={Text("日期 YYYY-MM-DD")})
            OutlinedTextField(place,{place=it.take(36)},Modifier.fillMaxWidth(),label={Text("地点（手账成图可见）")})
            OutlinedTextField(mood,{mood=it.take(24)},Modifier.fillMaxWidth(),label={Text("心情")})
            Rail { listOf("治愈","轻快","复古","极简").forEach { tag -> FilterChip(mood==tag,{mood=tag},{Text(tag)}) } }
            OutlinedButton({pick.launch(arrayOf("image/*"))}){Text("选择照片 · ${photos.size} / 15")}
            val valid=runCatching { LocalDate.parse(day) }.isSuccess
            if(!valid) Hint("日期示例 2026-12-17")
            MainButton("保存到本机",title.isNotBlank() && valid && photos.isNotEmpty()){
                val item=Memory(UUID.randomUUID().toString(),title.trim(),place.trim(),mood.trim(),day,photos)
                prefs.edit().putString(item.id,gson.toJson(item)).apply()
                rows=(listOf(item)+rows).sortedByDescending { it.day }
                creating=false;selected=item.id;photos=arrayListOf();title="";place="";mood=""
            }
        }
    } else if(anchor!=null) {
        TextButton({selected=""}){Text("返回记忆流")}
        Panel {
            Heading(anchor.title)
            Hint(listOf(anchor.day,anchor.place,anchor.mood).filter{it.isNotBlank()}.joinToString(" · "))
            Rail { anchor.createProject().photos.forEach { Thumb(it,Modifier.size(178.dp).clip(Round)) } }
            MainButton("用这些照片创作"){ v.open(anchor.createProject()) }
            TextButton({remove=true}){Text("删除记忆")}
        }
        if(remove) AlertDialog(onDismissRequest={remove=false},title={Text("删除记录并保留原照片与草稿？")},
            confirmButton={TextButton({
                prefs.edit().remove(anchor.id).apply()
                rows=rows.filterNot { it.id==anchor.id };selected="";remove=false
            }) {Text("删除")}},dismissButton={TextButton({remove=false}){Text("取消")}})
    } else {
        Hint("把照片、时间和心情收进一段记忆。记录仅保存在本机。")
        MainButton("＋  新建记忆"){ creating=true }
        Rail {
            FilterChip(!recap,{recap=false},{Text("记忆流")})
            FilterChip(recap,{recap=true},{Text("行程回顾")})
        }
        if(rows.isEmpty()) Hint("选择一组照片，记录第一段回忆。")
        val groups=if(recap) rows.groupBy { it.place.ifBlank { "未标记地点" } } else mapOf("" to rows)
        groups.forEach { (where,items) ->
            if(recap) Heading(where+" · "+items.size+" 段")
            (if(recap) items.reversed() else items).forEach { item ->
                Panel {
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                        Thumb(item.createProject().photos.first(),Modifier.size(82.dp).clip(Round))
                        Column(Modifier.weight(1f)){
                            Heading(item.title)
                            Hint(item.day+"  ·  "+item.photos.size+" 张")
                            Hint(listOf(item.place,item.mood).filter { it.isNotBlank() }.joinToString(" · "))
                        }
                    }
                    TextButton({selected=item.id}) {Text("查看记忆 →")}
                }
            }
        }
    }
}

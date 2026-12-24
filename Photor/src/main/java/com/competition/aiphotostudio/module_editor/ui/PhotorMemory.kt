package com.competition.aiphotostudio.module_editor.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.competition.aiphotostudio.module_editor.integration.EditorApp
import com.competition.aiphotostudio.module_editor.model.*
import com.swc.memoryanchor.contract.*
import com.swc.memoryanchor.feature.MemoryAnchorRoot

import java.time.*
import kotlinx.coroutines.*

internal fun memoryProject(id:String,title:String,photos:List<AnchorPhoto>):Project {
    val selected=photos.filter { it.uri.startsWith("content://") }.distinctBy { it.uri }.take(15)
    require(selected.isNotEmpty())
    return Project(anchorId=id,title=title.ifBlank { "记忆手账" },platform=Platform.JOURNAL,paper=papers[1],
        emotion=selected.firstNotNullOfOrNull { it.annotation?.moodTone }.orEmpty(),
        photos=selected.map { photo ->
            val zone=runCatching { ZoneId.of(photo.zoneId) }.getOrDefault(ZoneId.systemDefault())
            val date=photo.takenAtEpochMs?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDateTime().toString() }.orEmpty()
            Photo(photo.uri,photo.uri,date=date,location=photo.location?.city.orEmpty(),note=photo.selectedReason)
        })
}

internal fun glassProject(pkg:com.photor.anchor.contract.MemoryAnchorPackage):Project {
    require(pkg.dataOrigin==com.photor.anchor.contract.DataOriginTag.REAL_ALBUM)
    val photos=pkg.photos.distinctBy { it.uri }.mapNotNull { source ->
        val uri=source.uri?.takeIf { it.startsWith("content://") } ?: return@mapNotNull null
        val zone=runCatching { ZoneId.of(source.zoneId.orEmpty()) }.getOrDefault(ZoneId.systemDefault())
        val date=source.takenAtEpochMs?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDateTime().toString() }.orEmpty()
        Photo(uri,uri,date=date,location=source.location?.city.orEmpty(),note=source.caption.orEmpty())
    }.take(15)
    require(photos.isNotEmpty())
    val tags=pkg.tags.map { it.trim().removePrefix("#") }.filter { it.isNotEmpty() }
    return Project(anchorId=pkg.eventId,title=pkg.title.ifBlank { "记忆手账" },
        platform=Platform.JOURNAL,paper=papers[1],photos=photos,
        copy=if(pkg.description.isBlank()) Copy() else Copy(pkg.title,pkg.description,tags.joinToString(" ") { "#$it" }))
}

@Composable fun PhotorMemory(v:EditorViewModel){
    val context=LocalContext.current
    val app=context.applicationContext as EditorApp
    val graph=app.memory
    val model=androidx.lifecycle.viewmodel.compose.viewModel<com.photor.anchor.sandbox.MemoryModel>()
    var archive by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var legacy by remember { mutableStateOf(false) }
    var pending by remember {mutableStateOf<MemoryAnchorPackage?>(null)}
    val scope=rememberCoroutineScope()
    val save=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")){ uri ->
        val pkg=pending
        pending=null
        if(uri!=null && pkg!=null) scope.launch {
            try {
                withContext(Dispatchers.IO){
                    requireNotNull(context.contentResolver.openOutputStream(uri,"wt")).bufferedWriter().use { it.write(PackageCodec.encodePackage(pkg)) }
                }
                v.note("已保存记忆数据包")
            } catch(e:Exception){ v.note("导出未完成") }
        }
    }
    if(!archive) {
        com.photor.anchor.sandbox.GlassPrototype(model,{archive=true}) { pkg ->
            runCatching { glassProject(pkg) }.onSuccess {
                if(it.photos.size<pkg.photos.size) v.note("带入前 15 张有效且不重复的照片")
                v.open(it)
            }.onFailure { v.note("暂无可用照片，请重新导入") }
        }
    } else if(legacy) {
        BackHandler { legacy=false }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
            TextButton({legacy=false}){Text("‹ 返回记忆流")}
            Memories(v)
        }
    } else {
        BackHandler { archive=false }
        Column(Modifier.fillMaxSize().padding(horizontal=12.dp)){
        TextButton({archive=false}) { Text("‹ 返回新版记忆") }
        Box(Modifier.weight(1f)) {
        MemoryAnchorRoot(graph,onLegacy={legacy=true},onExit={archive=false},onExport={
            pending=it
            save.launch("Photor-memory.json")
        },onCreateProject={id,title,photos->
            runCatching { memoryProject(id,title,photos) }.onSuccess {
                if(photos.size!=it.photos.size) v.note("带入前 15 张有效且不重复的照片")
                v.open(it)
            }.onFailure {v.note("暂无可用照片，请重新导入")}
        })
        } }
    }
}

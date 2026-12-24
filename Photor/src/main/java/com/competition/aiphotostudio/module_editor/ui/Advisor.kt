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

import com.competition.aiphotostudio.module_editor.domain.PrivacyDesensitizeUseCase
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import androidx.core.content.FileProvider
import java.io.File
import java.io.ByteArrayOutputStream
import photography.advisor.api.*
import photography.advisor.model.*
import photography.advisor.llm.VisionLlmConfig
import coil.compose.AsyncImage

@Composable fun rememberCapture(v:EditorViewModel,onPhoto:(String)->Unit):()->Boolean {
    val c=LocalContext.current
    var pending by rememberSaveable { mutableStateOf("") }
    val launcher=rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()){ ok ->
        if(pending.isNotEmpty()){
            val f=File(c.filesDir,"captures/$pending")
            if(ok && f.length()>0) onPhoto(FileProvider.getUriForFile(c,c.packageName+".captures",f).toString())
            else f.delete()
            pending=""
        }
    }
    return {
        val folder=File(c.filesDir,"captures")
        folder.mkdirs()
        pending=UUID.randomUUID().toString()+".jpg"
        try {
            launcher.launch(FileProvider.getUriForFile(c,c.packageName+".captures",File(folder,pending)))
            true
        } catch(e:Exception){ pending="";v.note("系统相机不可用，请从相册选取");false }
    }
}

private class Mask(private val tool:PrivacyDesensitizeUseCase):PrivacyProcessor {
    override suspend fun process(payload:EncodedImagePayload):PrivacyProcessResult=withContext(Dispatchers.Default){
        val bytes=payload.jpegBytes
        val photo=requireNotNull(BitmapFactory.decodeByteArray(bytes,0,bytes.size,
            BitmapFactory.Options().apply{inMutable=true;inPreferredConfig=Bitmap.Config.ARGB_8888}))
        try {
            tool.maskSensitiveRegions(photo)
            val out=ByteArrayOutputStream()
            check(photo.compress(Bitmap.CompressFormat.JPEG,82,out))
            PrivacyProcessResult(payload.copy(jpegBytes=out.toByteArray()),true)
        } finally {photo.recycle()}
    }
}

@Composable fun Advisor(s:EditorUiState,v:EditorViewModel) {
    val c=LocalContext.current
    val scope=rememberCoroutineScope()
    var uri by rememberSaveable { mutableStateOf("") }
    var grade by rememberSaveable {mutableIntStateOf(0)}
    var fx by rememberSaveable {mutableIntStateOf(0)}
    val look=com.competition.aiphotostudio.module_editor.model.papers.first().copy(grade=grade,fx=fx)
    var goal by rememberSaveable { mutableStateOf("") }
    var online by remember { mutableStateOf(false) }
    var outcome by remember {mutableStateOf<PhotoAnalysisOutcome?>(null)}
    var busy by remember {mutableStateOf(false)}
    fun select(value:String){uri=value;outcome=null}
    val take=rememberCapture(v,::select)
    val pick=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){ u ->
        if(u!=null && u.scheme=="content"){
            runCatching { c.contentResolver.takePersistableUriPermission(u,Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                .onFailure { v.note("授权为临时，重开后可能需要重选") }
            select(u.toString())
        }
    }
    if(uri.isBlank()) CoverPhoto(com.competition.aiphotostudio.editorab.R.drawable.city,
        "摄影指导","拍照或选图，查看光线、构图与后期建议")
    else Heading("摄影指导")
    if(uri.isNotBlank()){
        if(grade==0 && fx==0) AsyncImage(uri,"待点评照片",Modifier.fillMaxWidth().height(260.dp).clip(Round))
        else Thumb(Photo(uri,uri),Modifier.fillMaxWidth().height(300.dp).clip(Round),look)
        StyleControls(look,false){grade=it.grade;fx=it.fx}
        Hint("点评基于原片。滤镜和特效将带入创作，可在编辑时更换。")
    }
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        Button({take()},Modifier.weight(1f),enabled=!busy){Text("拍照")}
        OutlinedButton({pick.launch(arrayOf("image/*"))},Modifier.weight(1f),enabled=!busy){Text("从相册选择")}
    }
    Panel {
    Heading("你想拍出什么效果？")
    Rail { listOf("人像更显自然","逆光也能看清脸","夜景更通透","突出风景层次").forEach { text ->
        FilterChip(goal==text,{goal=if(goal==text) "" else text;outcome=null},{Text(text)},enabled=!busy)
    } }
    OutlinedTextField(goal,{goal=it.take(100)},Modifier.fillMaxWidth(),label={Text("也可以自己描述，例如让天空更蓝")},enabled=!busy)
    if(s.connected) Row(verticalAlignment=Alignment.CenterVertically){
        Checkbox(online,{online=it},enabled=!busy)
        Text("发送处理后的照片和你的拍摄目标至已配置的模型。遮挡可能漏检。")
    } else Hint("离线演示使用实测像素指标和预设建议。可在「我的」配置视觉模型。")
    }
    MainButton(if(busy)"正在分析…" else if(online)"请求模型点评" else "本机分析",uri.isNotBlank() && !busy){
        busy=true; outcome=null
        scope.launch {
            try {
                val config=if(online) requireNotNull(v.advisorConfig) else VisionLlmConfig("https://example.invalid/v1","offline","offline")
                val service=PhotographyAdvisorFactory.create(c,AdvisorHostBridge.of(online,!online,true),
                    config,Mask(PrivacyDesensitizeUseCase(c)))
                outcome=withContext(Dispatchers.IO){service.analyze(AnalysisRequest(uri,userIntent=goal.ifBlank { null }))}
            } catch(e:CancellationException){throw e}
            catch(e:Exception){v.note("分析未完成，请检查图片或在本机重试")}
            finally {busy=false}
        }
    }
    when(val out=outcome){
        is PhotoAnalysisOutcome.Success -> {
            val a=out.result
            val m=a.objectiveMetrics
            Panel {
                Hint(if(a.source==AnalysisSource.OFFLINE_DEMO)"离线演示 · 本地像素指标" else "视觉模型点评")
                Heading(a.summary)
                Text("平均亮度 ${(m.meanLuminance*100).toInt()}%   高光 ${(m.brightPixelRatio*100).toInt()}%   暗部 ${(m.darkPixelRatio*100).toInt()}%")
                a.strengths.forEach { Text("•  $it") }
            }
            a.issues.forEach { Panel {Heading(it.title);Hint(it.evidence);Text(it.suggestion)} }
            Panel {
                Heading("拍摄与后期")
                a.shootingSuggestions.forEach { Text("•  $it") }
                a.editingAdjustments.forEach { Hint(it.reason) }
                a.recommendedFilters.forEach { Text(it.displayName+" · "+it.reason,color=Pine) }
            }
        }
        is PhotoAnalysisOutcome.Failure -> Hint(out.userMessage)
        is PhotoAnalysisOutcome.PrivacyBlocked -> Hint(out.userMessage)
        null -> Unit
    }
    if(uri.isNotBlank()) OutlinedButton({
        val a=(outcome as? PhotoAnalysisOutcome.Success)?.result
        v.open(Project(paper=look,title=goal.ifBlank { "摄影手记" },photos=listOf(Photo(uri,uri,
            scene=a?.sceneType?.name ?: "OTHER",note=a?.summary.orEmpty()))))
    },Modifier.fillMaxWidth(),enabled=!busy){Text("用这张照片创作")}
}

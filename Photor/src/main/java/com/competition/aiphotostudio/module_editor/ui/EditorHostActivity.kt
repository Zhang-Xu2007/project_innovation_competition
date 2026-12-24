package com.competition.aiphotostudio.module_editor.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import com.competition.aiphotostudio.module_editor.model.*
import com.competition.aiphotostudio.module_editor.demo.*
import com.competition.aiphotostudio.module_editor.contract.*
import com.competition.aiphotostudio.module_editor.export.*

import android.os.Bundle
import androidx.core.view.WindowCompat
import android.content.ActivityNotFoundException
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.*
import androidx.activity.viewModels
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack

class EditorHostActivity:ComponentActivity() {
    private val editor by viewModels<EditorViewModel>()
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.getInsetsController(window,window.decorView).apply {
            isAppearanceLightStatusBars=true
            isAppearanceLightNavigationBars=true
        }
        val v=editor
        v.start(intent)
        setContent {
            val s by v.ui.collectAsStateWithLifecycle()
            val launcher=rememberLauncherForActivityResult(CameraRetakeContract()) { photo ->
                if(photo!=null) v.add(photo)
            }
            val addFromAlbum=rememberLauncherForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
            ) { uri ->
                if(uri?.scheme=="content") {
                    runCatching { contentResolver.takePersistableUriPermission(uri,android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                        .onFailure { v.note("此照片可能需要重新授权") }
                    v.add(Photo(uri.toString(),uri.toString(),note="从相册添加"))
                }
            }
            val take=rememberCapture(v) { uri -> v.add(Photo(uri,uri,note="现场补拍")) }
            LaunchedEffect(v) {
                v.notices.collect { Toast.makeText(this@EditorHostActivity,it,Toast.LENGTH_LONG).show() }
            }
            BackHandler(s.page!=Page.HUB || s.tab!=1){ if(s.page==Page.HUB) v.tab(1) else v.back() }
            val glass=androidx.lifecycle.viewmodel.compose.viewModel<com.photor.anchor.sandbox.MemoryModel>()
            CompositionLocalProvider(ReduceGlass provides glass.opaque) {
            EditorTheme {
                StudioScene {
                Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                    if(s.page!=Page.HUB) Row(Modifier.padding(horizontal=12.dp,vertical=6.dp).fillMaxWidth().frost().heightIn(min=54.dp),verticalAlignment=Alignment.CenterVertically) {
                        IconButton({v.back()}){Icon(Icons.AutoMirrored.Filled.ArrowBack,"返回")}
                        Text(when(s.page) {
                            Page.IMPORT -> "导入素材"
                            Page.WORKBENCH -> "图文编排工作台"
                            else -> "发布预览"
                        },Modifier.weight(1f),fontSize=18.sp,fontWeight=FontWeight.Bold)
                        if(s.page==Page.WORKBENCH) TextButton({v.save()}){Text("存草稿")}
                    }
                    key(s.page,s.tab) {
                        if(s.page==Page.HUB && s.tab==3) {
                            Box(Modifier.weight(1f).fillMaxWidth()) { PhotorMemory(v) }
                        } else Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=14.dp,vertical=12.dp),
                            verticalArrangement=Arrangement.spacedBy(14.dp)) {
                            when(s.page) {
                                Page.HUB -> when(s.tab){0 -> CommunityFeed(s,v); 2 -> Profile(s,v);4 -> Advisor(s,v);else -> ProjectHubScreen(s,v)}
                                Page.IMPORT -> AssetImportScreen(s,v)
                                Page.WORKBENCH -> EditorWorkbenchScreen(s,v) {
                                    try { launcher.launch(CameraRetakeRequest()) }
                                    catch(e:ActivityNotFoundException) {
                                        if(!take()) addFromAlbum.launch(arrayOf("image/*"))
                                    }
                                }
                                Page.EXPORT -> ExportShareScreen(s,v)
                            }
                        }
                    }
                    if(s.page==Page.HUB) BottomTabs(s,v)
                }
                }
                if(s.confirmExit) AlertDialog(onDismissRequest={v.cancelExit()},
                    title={Text("要保存这次修改吗？")},
                    text={Text("保存后，可以从最近草稿继续编辑。")},
                    confirmButton={TextButton({v.save(leave=true)}){Text("保存并返回")}},
                    dismissButton={
                        Row {
                            TextButton({v.discardAndLeave()}){Text("不保存")}
                            TextButton({v.cancelExit()}){Text("继续编辑")}
                        }
                    })
                if(s.busy.isNotBlank()) Dialog({},properties=DialogProperties(dismissOnBackPress=false,dismissOnClickOutside=false)) {
                    Panel { Heading(s.busy);LinearProgressIndicator(Modifier.fillMaxWidth()) }
                }
            }
        }
    }
    }
    override fun onStop(){ editor.stop();super.onStop() }
}
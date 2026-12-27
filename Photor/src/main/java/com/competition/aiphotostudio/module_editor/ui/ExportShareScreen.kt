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

import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import android.widget.Toast

@Composable fun ExportShareScreen(s:EditorUiState,v:EditorViewModel) {
    val p=s.project
    val journal=p.platform==Platform.JOURNAL
    val c=LocalContext.current
    val lifecycle=androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    fun send(share:Boolean) {
        v.export { project,files ->
            if(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                val msg=ExportAndShareManager.publish(c,project,files,share)
                Toast.makeText(c,msg,Toast.LENGTH_LONG).show()
            } else v.note("已保存，请回到应用后再次点击分享")
        }
    }
    Heading("${p.platform.label}  /  ${p.order.size} 张")
    Rail { p.selected().forEachIndexed { index,photo ->
        Column {
            Thumb(photo,Modifier.width(234.dp).aspectRatio(if(journal) 1080f/1260f else 1f),p.paper,journal)
            Hint("第 ${index+1} 张")
        }
    } }
    Panel {
        Heading(p.copy.title)
        Text(p.copy.body)
        Text(p.copy.tags,color=Clay)
        HorizontalDivider()
        Hint("配乐建议 · "+(p.tracks.find { it.id==p.music }?.title?:"无")+"（图片不含音轨）")
        Hint(if(journal) "1080 × 1260  ·  JPEG" else "1080 × 1080  ·  JPEG")
    }
    Hint(if(s.exports.isEmpty()) "图片将按编号存入 Pictures/Photor，文案自动复制。请在目标应用确认发布。" else "已保存 ${s.exports.size} 张，再次分享将复用本次图片。")
    PublishButton(s,v)
    MainButton("存图、复制文案并打开${p.platform.app}"){ send(false) }
    OutlinedButton({send(true)},Modifier.fillMaxWidth()){Text("通过系统分享")}
}
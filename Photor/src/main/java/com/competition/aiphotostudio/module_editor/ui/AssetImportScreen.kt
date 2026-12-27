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

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Shield

@Composable fun AssetImportScreen(s:EditorUiState,v:EditorViewModel) {
    val p=s.project
    val c=LocalContext.current
    val picker=rememberLauncherForActivityResult(PickMultipleVisualMedia(15)) { list ->
        if(list.isNotEmpty()) {
            val photos=list.distinct().take(15).map { uri ->
                runCatching { c.contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                    .onFailure { v.note("部分照片仅临时可读，重开草稿时可能需要重选") }
                Photo(uri.toString(),uri.toString())
            }
            v.edit(p.copy(photos=photos,order=emptyList(),reasons=emptyMap(),report=""))
        }
    }
    OutlinedTextField(p.title,{v.edit(p.copy(title=it))},Modifier.fillMaxWidth(),singleLine=true,
        label={Text("项目名称")},shape=Round)
    Panel {
        Heading("创作素材  ·  ${p.photos.size} 张")
        if(p.photos.isNotEmpty()) p.photos.chunked(4).forEach { row ->
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                row.forEach { Thumb(it,Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(8.dp))) }
                repeat(4-row.size){Spacer(Modifier.weight(1f))}
            }
        }
        OutlinedButton({ picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) },Modifier.fillMaxWidth()) {
            Text("从相册选取  ·  最多 15 张")
        }
        TextButton({ v.edit(p.copy(title="秋日西湖漫步",photos=album().photos,order=emptyList())) }) { Text("载入秋日西湖示例图集（10 张）") }
    }
    Panel {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Icon(Icons.Outlined.Shield,null,tint=Pine)
            Text("  分析副本隐私保护",Modifier.weight(1f),color=Pine,fontWeight=FontWeight.Bold)
            Switch(p.privacy,{v.edit(p.copy(privacy=it))})
        }
        Hint(when {
            !p.privacy -> "仅本机编排，跳过人脸和文字检测，不请求模型。"
            s.connected -> "编排会发送处理后的缩略图与主题偏好。自动遮挡可能漏检。"
            else -> "本机检测人脸和敏感文字。分析副本不上传。"
        })
        Hint("导出和社区成图不自动打码，请检查画面。")
    }
    if(p.targetCount>0) Hint("同款创作 · 目标 ${p.targetCount} 张，使用自己的照片")
    Heading("准备发布到哪里？")
    Platforms(p.platform){v.edit(p.copy(platform=it,targetCount=0))}
    MainButton("筛选照片并排版",p.photos.isNotEmpty() && p.title.isNotBlank()){v.arrange()}
}

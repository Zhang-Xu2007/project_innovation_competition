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

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import java.time.*
import java.time.format.DateTimeFormatter

@Composable fun ProjectHubScreen(s:EditorUiState,v:EditorViewModel) {
    var removing by remember { mutableStateOf<Project?>(null) }
    Row(Modifier.fillMaxWidth().frost(.76f).padding(16.dp),verticalAlignment=Alignment.CenterVertically) {
        Text("图文创作",Modifier.weight(1f),fontSize=22.sp,fontWeight=FontWeight.Bold)
        Hint(if(s.connected) s.modelLabel else "Photor")
    }
    CoverPhoto(com.competition.aiphotostudio.editorab.R.drawable.beach,"海岸漫游","打开示例图集  ·  6 张照片   ↗",
        Modifier.clip(Round).clickable { v.open(coastAlbum()) })
    MainButton("＋   新建图文项目"){ v.open(s.project) }
    Panel {
    Heading("从版式开始")
    Rail { papers.drop(4).forEachIndexed { i,style ->
        Column(Modifier.width(116.dp).clickable {v.open(Project(paper=style))}) {
            Thumb(coastSample((i+1)%6),Modifier.size(116.dp).clip(Round),style)
            Text(style.label,Modifier.padding(vertical=6.dp),fontWeight=FontWeight.Medium)
        }
    } }
    }
    Heading("最近草稿   ${s.drafts.size}")
    if(s.drafts.isEmpty()) Panel {
        Icon(Icons.Outlined.PhotoLibrary,null,tint=Clay)
        Hint("第一份作品从上方的「新建图文项目」开始。")
    }
    s.drafts.forEach { item ->
        Row(Modifier.fillMaxWidth().frost().clickable { v.open(item,item.resumePage()) }
            .padding(12.dp),verticalAlignment=Alignment.CenterVertically) {
            (item.selected().firstOrNull() ?: item.photos.firstOrNull())?.let { Thumb(it,Modifier.size(68.dp).clip(Round)) }
            Column(Modifier.weight(1f).padding(horizontal=12.dp)) {
                Text(item.title,fontWeight=FontWeight.Bold,maxLines=2)
                Hint("${item.platform.label} · ${if(item.order.isEmpty()) item.photos.size else item.order.size} 张")
                Hint(Instant.ofEpochMilli(item.updated).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("MM.dd  HH:mm")))
            }
            IconButton({removing=item}){Icon(Icons.Outlined.Delete,"删除草稿",tint=Muted)}
        }
    }
    removing?.let { draft ->
        AlertDialog(onDismissRequest={removing=null},title={Text("删除「${draft.title}」？")},
            text={Text("仅删除草稿，原照片会保留。")},
            confirmButton={TextButton({v.delete(draft.id); removing=null}){Text("删除")}},
            dismissButton={TextButton({removing=null}){Text("取消")}})
    }
}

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

import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.animation.core.*

@Composable fun EditorWorkbenchScreen(s:EditorUiState,v:EditorViewModel,retake:()->Unit) {
    val p=s.project
    val grid=p.platform==Platform.WECHAT_GRID
    val journal=p.platform==Platform.JOURNAL
    val photos=p.selected()
    Text(if(p.report.contains("演示")) "已选 ${p.order.size} / ${p.photos.size} 张" else p.report,Modifier.fillMaxWidth().background(Color(0xffdeeeff),Round).padding(12.dp),color=Pine,fontSize=13.sp)
    Platforms(p.platform){ v.arrange(it) }
    if(s.previous!=null) TextButton({ v.undoOrder() }) { Text("撤销上次排版操作") }
    @Composable fun slot(i:Int,m:Modifier) {
        val photo=photos.getOrNull(i)
        val shape=RoundedCornerShape(9.dp)
        Box(m.clip(shape).background(Color(0xffe0ecf6))
            .border(if(s.selected==i) 3.dp else 0.dp,if(s.selected==i) Clay else Color.Transparent,shape)
            .clickable { if(photo==null) retake() else v.select(i) },contentAlignment=Alignment.Center) {
            if(photo==null) Text("＋ 添加",color=Clay)
            else {
                Thumb(photo,Modifier.fillMaxSize(),p.paper,journal)
                val focus=if(grid) i==4 else i==0
                val label=when {
                    grid && focus -> "#5  C 位"
                    grid || journal -> "#${i+1}"
                    focus -> "高光封面"
                    else -> "第 ${i+1} 幕"
                }
                Text(label,Modifier.align(Alignment.TopStart).padding(6.dp)
                    .background(if(focus) Clay else Ink.copy(alpha=.65f),RoundedCornerShape(6.dp))
                    .padding(horizontal=7.dp,vertical=2.dp),color=Color.White,fontSize=11.sp)
            }
        }
    }
    if(grid) Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
        repeat(3) { r -> Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
            repeat(3) { col -> slot(r*3+col,Modifier.weight(1f).aspectRatio(1f)) }
        } }
    } else Rail {
        val size=Modifier.width(196.dp).aspectRatio(if(journal) 1080f/1260f else 1f)
        photos.indices.forEach { slot(it,size) }
        if(photos.size<(if(journal) 6 else 9)) slot(photos.size,size)
    }
    val id=s.selected?.let { p.order.getOrNull(it) }
    Text(if(id==null) "点照片查看理由，再点另一张互换位置。" else
        "选图理由  ·  "+(p.reasons[id]?:"手动选入")+"。再点原图取消选择。",
        Modifier.fillMaxWidth().background(Color(0xfff8e7da),Round).padding(12.dp),color=Color(0xff924122),fontSize=13.sp)
    val extra=p.photos.filterNot { it.id in p.order }
    if(extra.isNotEmpty()) {
        Hint("备选照片  ·  先选画布位置，再点下方照片替换")
        Rail { extra.forEach { item ->
            Column(Modifier.width(100.dp).clickable { v.replace(item.id) }) {
                Thumb(item,Modifier.fillMaxWidth().height(84.dp).clip(Round))
                Hint(p.reasons[item.id]?:"备选")
            }
        } }
    }
    Panel {
        var tab by rememberSaveable { mutableIntStateOf(0) }
        TabRow(tab) {
            listOf("设计","文案","音乐").forEachIndexed { i,label ->
                Tab(tab==i,{ v.stop(); tab=i },text={Text(label)})
            }
        }
        when(tab) {
            0 -> {
                Rail { (papers+s.templates).forEach { paper ->
                    FilterChip(p.paper.id==paper.id,{ v.edit(p.copy(paper=paper)) },
                        {Text(paper.label+if(paper.author.isBlank()) "" else " · "+paper.author)},
                        leadingIcon={ Box(Modifier.size(15.dp).background(Color(paper.color),Round).border(1.dp,Muted,Round)) })
                } }
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    photos.firstOrNull()?.let { Thumb(it,Modifier.size(94.dp).clip(Round),p.paper,journal) }
                    Column(Modifier.weight(1f).padding(start=14.dp)){
                        Text(p.paper.label,fontWeight=FontWeight.Bold)
                        Hint(layouts[p.paper.layout]+" · "+grades[p.paper.grade]+" · "+effects[p.paper.fx])
                        TextButton({v.edit(p.copy(paper=papers.first()))}){Text("恢复原片")}
                    }
                }
                StyleControls(p.paper){v.edit(p.copy(paper=it))}
                Hint("边距  ${p.paper.inset} px"+if(journal) "   ·   手账最小留白 42 px" else "")
                Slider(p.paper.inset.toFloat(),{v.edit(p.copy(paper=p.paper.copy(inset=it.toInt())))},valueRange=0f..140f)
                Hint("照片圆角  ${p.paper.radius} px")
                Slider(p.paper.radius.toFloat(),{v.edit(p.copy(paper=p.paper.copy(radius=it.toInt())))},valueRange=0f..160f)
            }
            1 -> {
                Hint(if(s.connected && p.privacy) "切换风格将发送当前文案与主题，失败时使用本地模板。" else "使用本地文案模板。切换风格会重新生成文案。")
                Rail { Tone.entries.forEach { t -> FilterChip(p.tone==t,{v.rewrite(t)},{Text(t.label)}) } }
                OutlinedTextField(p.copy.title,{v.edit(p.copy(copy=p.copy.copy(title=it)))},Modifier.fillMaxWidth(),label={Text("标题")})
                OutlinedTextField(p.copy.body,{v.edit(p.copy(copy=p.copy.copy(body=it)))},Modifier.fillMaxWidth(),label={Text("正文")},minLines=3)
                OutlinedTextField(p.copy.tags,{v.edit(p.copy(copy=p.copy.copy(tags=it)))},Modifier.fillMaxWidth(),label={Text("话题")})
            }
            else -> {
                val track=p.tracks.find { it.id==p.music }
                if(track!=null) {
                    Heading(track.title)
                    Hint(track.mood+"  /  公版乐曲选段 · 静态图片不含音轨")
                    OutlinedButton({v.listen(track)}) { Text(if(s.playing) "停止试听" else "试听") }
                    p.tracks.forEach { t ->
                        Row(Modifier.fillMaxWidth().clickable {v.stop();v.edit(p.copy(music=t.id))}.padding(vertical=6.dp),
                            verticalAlignment=Alignment.CenterVertically) {
                            RadioButton(t.id==p.music,null)
                            Text(t.title,Modifier.weight(1f).padding(start=10.dp),fontSize=14.sp)
                            Hint(t.mood)
                        }
                    }
                } else Hint("暂无推荐音乐")
            }
        }
    }
    MainButton("预览成图  ·  ${p.platform.app}",photos.isNotEmpty()){ v.open(p,Page.EXPORT) }
}

@Composable fun StyleControls(style:Paper,layoutsOn:Boolean=true,change:(Paper)->Unit) {
    if(layoutsOn) {
        Hint("版式")
        Rail { layouts.forEachIndexed { i,n -> FilterChip(style.layout==i,{change(style.copy(layout=i))},{Text(n)}) } }
    }
    Hint("滤镜")
    Rail { grades.forEachIndexed { i,n -> FilterChip(style.grade==i,{change(style.copy(grade=i))},{Text(n)}) } }
    Hint("特效")
    Rail { effects.forEachIndexed { i,n -> FilterChip(style.fx==i,{change(style.copy(fx=i))},{Text(n)}) } }
}

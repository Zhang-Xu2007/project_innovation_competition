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

import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.*
import coil.compose.AsyncImage

val Clay=Color(0xff005bc4)
val Ink=Color(0xff081e35)
val Muted=Color(0xff405066)
val Pine=Color(0xff006778)
val Cream=Color(0xfff7fbff)
val Round=RoundedCornerShape(18.dp)
@Composable fun EditorTheme(content:@Composable ()->Unit) {
    MaterialTheme(colorScheme=com.photor.anchor.sandbox.palette) {
        CompositionLocalProvider(LocalContentColor provides Ink) { content() }
    }
}
@Composable fun Panel(content:@Composable ColumnScope.()->Unit) {
    Column(Modifier.fillMaxWidth().frost().padding(16.dp),
        verticalArrangement=Arrangement.spacedBy(10.dp),content=content)
}
@Composable fun MainButton(label:String,enabled:Boolean=true,action:()->Unit) {
    Button(action,Modifier.fillMaxWidth().heightIn(min=52.dp),enabled=enabled,shape=RoundedCornerShape(26.dp)) {
        Text(label,fontWeight=FontWeight.Bold)
    }
}
@Composable fun Heading(text:String) { Text(text,fontWeight=FontWeight.Bold,fontSize=19.sp) }
@Composable fun Hint(text:String) { Text(text,color=Muted,fontSize=13.sp,lineHeight=19.sp) }
@Composable fun Rail(content:@Composable RowScope.()->Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically,content=content)
}
@Composable fun Platforms(current:Platform,select:(Platform)->Unit) {
    Rail { Platform.entries.forEach { FilterChip(current==it,{ if(it!=current) select(it) },{Text(it.label)}) } }
}
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
private val previewPool=Dispatchers.IO.limitedParallelism(2)
@Composable fun Thumb(photo:Photo,modifier:Modifier,paper:Paper?=null,journal:Boolean=false) {
    val c=LocalContext.current
    if(paper==null && photo.sample==null) {
        AsyncImage(photo.uri,"素材",modifier,contentScale=ContentScale.Crop)
        return
    }
    val bitmap by produceState<android.graphics.Bitmap?>(null,photo,paper,journal) {
        value=null
        value=withContext(previewPool) {
            runCatching { TemplateCanvasRenderer.render(c,photo,paper?:papers.first(),journal,432) }.getOrNull()
        }
    }
    Box(modifier.background(Color(0xffd8eaff)),contentAlignment=Alignment.Center) {
        val b=bitmap
        if(b!=null) Image(b.asImageBitmap(),"成图预览",Modifier.fillMaxSize(),contentScale=ContentScale.Fit)
        else Hint("素材加载中或不可用")
    }
}
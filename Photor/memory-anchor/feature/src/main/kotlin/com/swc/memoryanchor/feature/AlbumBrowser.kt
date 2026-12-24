package com.swc.memoryanchor.feature

import android.provider.MediaStore
import android.content.ContentUris
import androidx.compose.runtime.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import kotlinx.coroutines.*

@Composable internal fun AlbumBrowser(close:()->Unit,accept:(List<String>)->Unit) {
    val c=LocalContext.current
    var page by remember {mutableIntStateOf(0)}
    var chosen by remember {mutableStateOf(listOf<String>())}
    var photos by remember {mutableStateOf<List<String>?>(null)}
    var error by remember {mutableStateOf("")}
    LaunchedEffect(page) {
        photos=null;error=""
        try {
            photos=withContext(Dispatchers.IO){
                val uri=MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                val cursor=c.contentResolver.query(uri,arrayOf("_id"),"is_pending=0",null,"date_added DESC, _id DESC")
                    ?:kotlin.error("无法读取相册")
                cursor.use { cur ->
                    buildList {
                        if(cur.moveToPosition(page*90)) do {
                            add(ContentUris.withAppendedId(uri,cur.getLong(0)).toString())
                        } while(size<91 && cur.moveToNext())
                    }
                }
            }
        }catch(e:CancellationException){throw e}
        catch(e:Exception){error="相册不可用，请返回后使用系统选图。";photos=emptyList()}
    }
    Dialog(close,DialogProperties(usePlatformDefaultWidth=false)){
        Surface(Modifier.fillMaxSize()){
            Column(Modifier.safeDrawingPadding().padding(16.dp)){
                Row(verticalAlignment=Alignment.CenterVertically){
                    TextButton(close){Text("返回")}
                    Text("已授权照片",Modifier.weight(1f))
                    Button({accept(chosen)},enabled=chosen.isNotEmpty()){Text("导入 ${chosen.size}/20")}
                }
                if(photos==null) LinearProgressIndicator()
                if(photos?.isEmpty()==true) Text(error.ifBlank{"没有可见照片，请使用系统选图或调整授权。"})
                LazyVerticalGrid(GridCells.Fixed(3),Modifier.weight(1f)){
                    items(photos.orEmpty().take(90),key={it}){url->
                        val n=chosen.indexOf(url)
                        Box(Modifier.padding(2.dp).aspectRatio(1f).clickable {
                            if(n>=0) chosen=chosen-url else if(chosen.size<20) chosen=chosen+url
                        }){
                            AsyncImage(url,"照片",Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
                            if(n>=0) Text(" ${n+1} ",Modifier.background(MaterialTheme.colorScheme.primary).padding(6.dp),color=Color.White)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                    TextButton({page--},enabled=page>0&&photos!=null){Text("上一页")}
                    Text("第 ${page+1} 页")
                    TextButton({page++},enabled=photos.orEmpty().size>90){Text("下一页")}
                }
            }
        }
    }
}

package com.competition.aiphotostudio.module_editor.ui

import com.competition.aiphotostudio.module_editor.community.*
import com.competition.aiphotostudio.module_editor.data.remote.MultimodalLlmClient
import com.competition.aiphotostudio.module_editor.model.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import kotlinx.coroutines.*

@Composable fun BottomTabs(s:EditorUiState,v:EditorViewModel) {
    NavigationBar(modifier=Modifier.padding(horizontal=12.dp,vertical=6.dp).frost(.86f),containerColor=Color.Transparent,windowInsets=WindowInsets(0,0,0,0)) {
        val icons=listOf(Icons.Outlined.Collections,Icons.Outlined.Edit,Icons.Outlined.Person,Icons.Outlined.History,Icons.Outlined.CameraAlt)
        val labels=listOf("社区","创作","我的","记忆","摄影")
        listOf(3,4,1,0,2).forEach { i ->
            val label=labels[i]
            NavigationBarItem(selected=s.tab==i,onClick={v.tab(i)},
                icon={Icon(icons[i],label)},label={Text(label)},
                colors=NavigationBarItemDefaults.colors(indicatorColor=Clay,selectedIconColor=Color.White,selectedTextColor=Clay,unselectedIconColor=Muted,unselectedTextColor=Muted))
        }
    }
}

@Composable private fun Frame(ref:String,remote:Boolean,v:EditorViewModel,mod:Modifier) {
    var data by remember(ref,remote){mutableStateOf<Any?>(null)}
    var failed by remember(ref,remote){mutableStateOf(false)}
    var full by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(ref,remote,attempt) {
        failed=false
        try { data=withContext(Dispatchers.IO){v.gallery.picture(ref,remote)} }
        catch(e:CancellationException){throw e}
        catch(e:Exception){failed=true}
    }
    Box(mod.clip(Round).background(Cream).clickable {
        if(failed) attempt++ else if(data!=null) full=true
    },contentAlignment=Alignment.Center) {
        if(failed) Hint("点此重试") else if(data==null) CircularProgressIndicator(Modifier.size(22.dp))
        else AsyncImage(data,"作品图片",Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
    }
    if(full) Dialog({full=false}) {
        AsyncImage(data,"查看大图",Modifier.fillMaxWidth().clickable { full=false },contentScale=ContentScale.Fit)
    }
}

private val scopes=linkedMapOf("private" to "仅自己","friends" to "好友可见","public" to "公开")
@Composable fun CommunityFeed(s:EditorUiState,v:EditorViewModel) {
    Row(Modifier.fillMaxWidth().frost(.76f).padding(horizontal=14.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(if(s.profile.isEmpty()) "摄影社区" else "个人空间",Modifier.weight(1f),fontSize=26.sp,fontWeight=FontWeight.Bold)
        IconButton({v.feed(s.filter,profile=s.profile)}){Icon(Icons.Outlined.Refresh,"刷新")}
        FilledIconButton({v.open(Project())}){Icon(Icons.Outlined.Add,"发图文")}
    }
    if(s.profile.isNotBlank()){
        androidx.activity.compose.BackHandler {v.feed(0)}
        TextButton({v.feed(0)}) {Text("‹ 返回动态   ·   @"+s.profile)}
    }else{
        Rail {
            listOf(0 to "最新",3 to "好友",4 to "模板",2 to "我的",1 to "收藏").forEach { (i,label) ->
                Text(label,Modifier.clickable {v.feed(i)}.padding(vertical=8.dp,horizontal=5.dp),
                    color=if(s.filter==i) Clay else Muted,fontWeight=if(s.filter==i) FontWeight.Bold else FontWeight.Normal)
            }
        }
        if(s.user.isBlank()) TextButton({v.tab(2)}){Text("访客浏览 · 登录或注册社区账号 →")}
        if(s.filter==4) {
            Heading("图文模板")
            Rail { papers.drop(4).forEachIndexed { i,style ->
                Column(Modifier.width(128.dp).clickable {v.open(Project(paper=style))}) {
                    Thumb(com.competition.aiphotostudio.module_editor.demo.coastSample(i%6),Modifier.size(128.dp).clip(Round),style)
                    Text(style.label,Modifier.padding(vertical=6.dp))
                }
            } }
            Hint("下方作品允许复用样式、张数和版式")
        }
        if(s.filter==3 && s.user.isNotEmpty())TextButton({v.tab(2)}){Text("管理联系人 →")}
    }
    if(s.message.isNotBlank()) Hint(s.message)
    HorizontalDivider()
    s.posts.forEach { p -> key(p.id,s.user) { PostCard(p,v.gallery.online,v) } }
    if(v.gallery.online && s.posts.size>=20 && s.message.isBlank()) OutlinedButton({v.feed(more=true,profile=s.profile)}) { Text("查看更多") }
}

@Composable private fun PostCard(p:Post,remote:Boolean,v:EditorViewModel) {
    var comments by remember { mutableStateOf(false) }
    var reply by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    val mode=Platform.entries.firstOrNull { it.name==p.layout }
    Row(Modifier.fillMaxWidth().frost(.91f).padding(14.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(39.dp).background(if(p.mine) Clay else Pine,androidx.compose.foundation.shape.CircleShape)
            .clickable(enabled=!p.account.isNullOrBlank()){v.feed(0,profile=p.account.orEmpty())},contentAlignment=Alignment.Center){
            Text(p.name.take(1),color=Color.White,fontWeight=FontWeight.Bold)
        }
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(7.dp)){
        Row(verticalAlignment=Alignment.CenterVertically){
            Text(p.name,Modifier.weight(1f).clickable(enabled=!p.account.isNullOrBlank()){v.feed(0,profile=p.account.orEmpty())},
                fontWeight=FontWeight.Bold,maxLines=1)
            Hint(scopes[p.scope] ?: if(p.id<0)"示例" else "仅本机")
        }
        Hint(listOfNotNull(p.account?.takeIf{it.isNotBlank()}?.let{"@$it"},p.created?.take(10),mode?.label).joinToString("  ·  "))
        Text(p.title,fontSize=17.sp,fontWeight=FontWeight.SemiBold)
        Text(p.body,lineHeight=22.sp)
        if(mode==Platform.WECHAT_GRID && p.frames.size>1) {
            p.frames.chunked(3).forEach { line ->
                Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){
                    line.forEach { Frame(it,remote,v,Modifier.weight(1f).aspectRatio(1f)) }
                    repeat(3-line.size){Spacer(Modifier.weight(1f))}
                }
            }
        } else LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            items(p.frames){Frame(it,remote,v,Modifier.fillParentMaxWidth(if(p.frames.size==1)1f else .86f).aspectRatio(if(mode==Platform.JOURNAL) .86f else 1f))}
        }
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween){
            TextButton({comments=!comments}){Icon(Icons.Outlined.ChatBubbleOutline,"评论",Modifier.size(18.dp));Text(" "+p.comments.size)}
            TextButton({v.interact(p,"like")}){Icon(if(p.liked) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,"喜欢",Modifier.size(19.dp),tint=if(p.liked)Clay else Muted);Text(" "+p.likes)}
            IconButton({v.interact(p,"save")}){Icon(if(p.saved)Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder,"收藏",tint=if(p.saved) Clay else Muted)}
            IconButton({confirm=true}){Icon(if(p.mine)Icons.Outlined.Delete else Icons.Outlined.MoreHoriz,"管理作品")}
        }
        if(comments) {
            p.comments.forEach { Text(it,fontSize=14.sp) }
            OutlinedTextField(reply,{reply=it.take(180)},Modifier.fillMaxWidth(),label={Text("写评论")})
            TextButton({v.interact(p,"comment",reply);reply=""},enabled=reply.isNotBlank()){Text("发送")}
        }
        if(p.reuse && mode!=null) OutlinedButton({v.open(p.template())},Modifier.fillMaxWidth()) { Text("用我的照片做同款") }
    }
    }
    HorizontalDivider()
    if(confirm) AlertDialog(onDismissRequest={confirm=false},
        title={Text(if(p.mine)"删除作品及所有互动？" else if(remote)"举报并对自己隐藏？" else "隐藏这条动态？")},
        confirmButton={TextButton({confirm=false;v.interact(p,if(p.mine)"delete" else "report")}){Text("确定")}},
        dismissButton={TextButton({confirm=false}){Text("取消")}})
}

@Composable fun PublishButton(s:EditorUiState,v:EditorViewModel) {
    var show by remember {mutableStateOf(false)}
    var scope by remember {mutableStateOf("private")}
    var reuse by remember {mutableStateOf(false)}
    MainButton("发布到个人空间"){scope="private";reuse=false;show=true}
    if(show) AlertDialog(onDismissRequest={show=false},title={Text("谁可以看？")},text={
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("《"+s.project.copy.title.ifBlank { s.project.title }+"》 · "+s.project.order.size+" 张")
            if(s.user.isEmpty()) Hint("访客只能保存到本机。登录后可选择好友或公开。")
            else Hint(if(v.gallery.online)"成图、标题、正文和话题将保存到社区服务器。" else "仅在这台手机的本机账号之间可见。")
            scopes.forEach { (key,label) ->
                val enabled=key=="private"||s.user.isNotEmpty()
                Row(Modifier.fillMaxWidth().clickable(enabled=enabled){scope=key},verticalAlignment=Alignment.CenterVertically){
                    RadioButton(scope==key,{scope=key},enabled=enabled);Text(label)
                }
            }
            Row(verticalAlignment=Alignment.CenterVertically){
                Checkbox(reuse,{reuse=it});Text("允许复用图文模板")
            }
            Text("成图不会自动打码，请检查人脸、文字与地点。",color=Clay)
        }
    },confirmButton={TextButton({show=false;v.publish(scope,reuse)}){Text("确认发布")}},
        dismissButton={TextButton({show=false}){Text("取消")}})
}

@Composable fun Profile(s:EditorUiState,v:EditorViewModel) {
    var url by remember {mutableStateOf(MultimodalLlmClient.LOCAL_URL)}
    var key by remember {mutableStateOf("")}
    var model by remember {mutableStateOf(MultimodalLlmClient.QWEN)}
    var consent by remember {mutableStateOf(false)}
    var expand by remember {mutableStateOf(false)}
    CoverPhoto(com.competition.aiphotostudio.editorab.R.drawable.dusk,
        if(s.user.isBlank()) "个人空间" else v.gallery.nickname,
        if(s.user.isBlank()) "登录后建立自己的摄影主页" else "@"+s.user)
    key(s.user){AccountPanel(s,v)}
    Rail {
        TextButton({v.tab(1)}){Text("草稿 · "+s.drafts.size)}
        TextButton({v.tab(0,2)}){Text("我的作品")}
        TextButton({v.tab(0,1)}){Text("我的收藏")}
    }
    Hint("账号管理社区身份。照片、图文草稿和记忆仍属于本机工作室，切换账号不会隔离这些本机资料。")
    Panel {
        Heading("图片分析")
        Hint(if(s.connected)"${s.modelLabel}已启用 · 失败时使用本机模板" else "默认本机处理 · 文案由本地模板生成")
        if(s.connected) MainButton("断开模型"){v.model();consent=false}
        else {
            Hint("从相册导入照片后，编排会把处理过的缩略图、主题和偏好发到电脑。重写会发送文案。自动遮挡可能漏检。示例图集仍用模板选图。")
            MainButton("同意并本次启用本地千问 4B"){
                v.model(MultimodalLlmClient.LOCAL_URL,"ollama",MultimodalLlmClient.QWEN)
            }
            TextButton({expand=!expand}){Text(if(expand)"收起设置" else "配置可选视觉模型")}
            if(expand){
                Hint("默认地址需电脑运行 Ollama 并转发 11434。也可填可信的 HTTPS 兼容接口。")
                OutlinedTextField(url,{url=it.trim()},label={Text("接口根地址（含 /v1）")})
                OutlinedTextField(model,{model=it.trim()},label={Text("模型 ID")})
                OutlinedTextField(key,{key=it},label={Text("临时密钥 · 本地可空")},visualTransformation=PasswordVisualTransformation())
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Checkbox(consent,{consent=it})
                    Text("同意编排或重写时向此服务发送处理后的缩略图、主题、偏好或文案。遮挡可能漏检，第三方可能收费。")
                }
                val local=url==MultimodalLlmClient.LOCAL_URL
                MainButton("本次启用",consent && model.isNotBlank() && (local || (url.startsWith("https://") && key.isNotBlank()))){
                    v.model(url,key.ifBlank { "ollama" },model);key="";expand=false
                }
            }
        }
    }
    Hint("Photor 1.7   /   静态图文 · 配乐仅供试听")
}

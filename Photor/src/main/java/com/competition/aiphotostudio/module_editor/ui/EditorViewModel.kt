package com.competition.aiphotostudio.module_editor.ui

import android.app.Application
import com.competition.aiphotostudio.module_editor.community.*
import com.competition.aiphotostudio.module_editor.integration.LocalServices
import com.competition.aiphotostudio.module_editor.data.remote.MultimodalLlmClient
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.competition.aiphotostudio.module_editor.model.*
import com.competition.aiphotostudio.module_editor.contract.*
import com.competition.aiphotostudio.module_editor.demo.*
import com.competition.aiphotostudio.module_editor.export.ExportAndShareManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

data class EditorUiState(
    val page:Page=Page.HUB,val project:Project=Project(),val drafts:List<Project> = emptyList(),
    val selected:Int?=null,val busy:String="",val previous:Project?=null,val confirmExit:Boolean=false,
    val tab:Int=1,val people:List<Person> = emptyList(),val profile:String="",val user:String="",val filter:Int=0,val posts:List<Post> = emptyList(),
    val modelLabel:String="",val connected:Boolean=false,val playing:Boolean=false,val message:String="",
    val templates:List<Paper> = emptyList(),val exports:List<Uri> = emptyList()
)
class EditorViewModel(app:Application):AndroidViewModel(app) {
    private var saved:Project?=null
    private val service=checkNotNull(EditorBindings.services).also { (it as? LocalServices)?.client=null }
    val gallery=Gallery(app)
    private val state=MutableStateFlow(EditorUiState(user=gallery.account))
    val ui=state.asStateFlow()
    private var s:EditorUiState
        get()=state.value
        set(value){ state.value=value }
    val notices=MutableSharedFlow<String>(extraBufferCapacity=8)
    fun note(text:String){ notices.tryEmit(text) }
    private var initialized=false
    init {
        viewModelScope.launch {
            service.drafts.catch { note("暂时无法读取草稿，请重新打开应用") }.collect { list ->
                s=s.copy(drafts=list.sortedByDescending { it.updated })
            }
        }
        EditorBindings.community?.let { source ->
            viewModelScope.launch {
                source.observe().catch { note("社区模板暂不可用") }.collect { items ->
                    s=s.copy(templates=items.filter { it.version==1 }.map { it.safe() })
                }
            }
        }
    }
    fun start(intent:Intent) {
        if(initialized) return
        initialized=true
        val input=EditorContract.read(intent)
        if(input.photos.isNotEmpty()) open(input) else s=s.copy(project=input)
    }
    fun open(p:Project,step:Page=Page.IMPORT) {
        stop()
        if(s.page==Page.HUB) saved=p.takeIf { it.updated>0 }
        s=s.copy(confirmExit=false,project=p,page=step,selected=null,exports=emptyList(),
            previous=if(p.id==s.project.id && step in listOf(Page.EXPORT,Page.WORKBENCH)) s.previous else null)
    }
    fun edit(p:Project){
        if(p==s.project) return
        val prev=if(s.page==Page.WORKBENCH && p.order!=s.project.order) s.project else s.previous
        s=s.copy(project=p,exports=emptyList(),previous=prev)
    }
    fun undoOrder() {
        val prev=s.previous ?: return
        s=s.copy(project=s.project.restoreOrder(prev),previous=null,selected=null,exports=emptyList())
    }
    fun back() {
        if(s.busy.isNotEmpty()) return
        when(s.page) {
            Page.EXPORT -> open(s.project,Page.WORKBENCH)
            Page.WORKBENCH -> open(s.project)
            else -> if(s.project.photos.isNotEmpty() && saved!=s.project)
                s=s.copy(confirmExit=true) else discardAndLeave()
        }
    }
    private fun task(label:String,action:suspend ()->Unit) {
        if(s.busy.isNotEmpty()) return
        s=s.copy(busy=label)
        viewModelScope.launch {
            try { action() }
            catch(e:CancellationException){ throw e }
            catch(e:Exception){
                val error=when(e){
                    is SocialError -> e.message ?: "操作失败"
                    is java.io.IOException -> "请检查素材权限或电脑端连接，操作未完成"
                    is IllegalArgumentException -> "请检查图片、标题和正文长度"
                    else -> "操作失败，请刷新并检查服务状态"
                }
                s=s.copy(message=error)
                note(error)
            }
            finally { s=s.copy(busy="") }
        }
    }
    fun discardAndLeave()=open(Project(),Page.HUB)
    fun cancelExit(){ s=s.copy(confirmExit=false) }
    fun save(leave:Boolean=false)=task("保存草稿") {
        cancelExit()
        val draft=s.project.copy(updated=System.currentTimeMillis())
        service.save(draft)
        saved=draft
        s=s.copy(project=draft)
        if(leave) discardAndLeave()
        note("草稿已保存")
    }
    fun delete(id:String)=task("删除草稿"){ service.delete(id) }
    fun arrange(platform:Platform=s.project.platform,after:()->Unit={})=task("准备编排") {
        stop()
        val old=s.project.takeIf { s.page==Page.WORKBENCH }
        val input=s.project.copy(platform=platform,targetCount=if(platform==s.project.platform)s.project.targetCount else 0)
        if(input.targetCount>input.photos.size) {
            note("同款还需添加 ${input.targetCount-input.photos.size} 张照片")
            return@task
        }
        val result=service.arrange(input) { msg -> state.update { it.copy(busy=msg) } }
        require(result.order.isNotEmpty() && result.order.distinct()==result.order &&
            result.order.size<=9 && result.order.all { id -> result.photos.any { it.id==id } })
        open(result,Page.WORKBENCH)
        s=s.copy(previous=old)
        after()
    }
    fun rewrite(tone:Tone)=task("更新文案") {
        val p=s.project
        edit(p.copy(tone=tone,copy=service.rewrite(p,tone)))
        (service as? LocalServices)?.rewriteNotice?.let { note(it) }
    }
    fun select(index:Int) {
        val old=s.selected
        if(old!=null) edit(s.project.swap(old,index))
        s=s.copy(selected=if(old==null) index else null)
    }
    fun replace(id:String) {
        val index=s.selected?:return note("先点选画布上的照片")
        edit(s.project.replace(index,id))
        s=s.copy(selected=null)
    }
    fun add(photo:Photo) {
        val p=s.project
        if(photo.id in p.order || p.order.size>=(if(p.platform==Platform.JOURNAL) 6 else 9)) return note("照片已存在或画布已满")
        edit(p.copy(photos=(p.photos+photo).distinctBy { it.id },order=p.order+photo.id,
            reasons=p.reasons+(photo.id to photo.note.ifBlank { "补拍加入" })))
        s=s.copy(selected=null)
    }
    fun stop(){service.stop();s=s.copy(playing=false)}
    fun listen(t:Track){
        if(s.playing) return stop()
        val ok=service.play(t){ state.update { it.copy(playing=false) } }
        s=s.copy(playing=ok)
        if(!ok) note("未能播放，请检查设备音频")
    }
    var advisorConfig:photography.advisor.llm.VisionLlmConfig?=null
        private set
    fun model(url:String="",key:String="",name:String=""){
        (service as? LocalServices)?.client=if(url.isBlank()) null else MultimodalLlmClient(url,key,name)
        val local=url==MultimodalLlmClient.LOCAL_URL
        advisorConfig=if(url.isBlank()) null else photography.advisor.llm.VisionLlmConfig(url,key,name,
            readTimeoutMs=if(local) 150000L else 45000L,callTimeoutMs=if(local) 165000L else 60000L)
        s=s.copy(connected=url.isNotBlank(),modelLabel=(service as? LocalServices)?.client?.label.orEmpty())
    }
    fun auth(register:Boolean,remote:Boolean,value:String,pwd:String)=task("正在验证账号"){
        withContext(Dispatchers.IO){gallery.auth(register,remote,value.trim(),pwd.trim())}
        s=s.copy(tab=2,user=gallery.account,people=emptyList(),posts=emptyList(),profile="",filter=0,message="")
        note("账号 ID  "+gallery.account)
    }
    fun logout()=task("退出登录"){
        withContext(Dispatchers.IO){gallery.logout()}
        model()
        s=s.copy(tab=2,user="",people=emptyList(),posts=emptyList(),profile="",filter=0,message="")
    }
    fun contacts(op:String="contacts",id:String="")=task("正在更新联系人"){
        val list=withContext(Dispatchers.IO){gallery.people(op,id.trim())}
        s=s.copy(people=list,message="")
    }
    fun tab(index:Int,filter:Int=0) {
        if(s.busy.isNotEmpty()) return
        stop()
        s=s.copy(tab=index,message="")
        if(index==0) feed(filter)
    }
    private suspend fun load(more:Boolean=false) {
        val filter=s.filter
        val profile=s.profile
        val previous=if(more) s.posts else emptyList()
        val data=withContext(Dispatchers.IO){gallery.list(filter,previous.lastOrNull()?.id ?: Long.MAX_VALUE,profile)}
        s=s.copy(posts=(previous+data).distinctBy { it.id },message=if(data.isEmpty()) "这里还没有作品" else "")
    }
    fun feed(filter:Int=s.filter,more:Boolean=false,profile:String="")=task("正在读取作品") {
        if(filter!=s.filter || profile!=s.profile)s=s.copy(posts=emptyList())
        s=s.copy(tab=0,filter=filter,profile=profile,message="")
        load(more)
    }
    fun interact(p:Post,op:String,msg:String="")=task("更新作品") {
        withContext(Dispatchers.IO){gallery.change(p,op,msg.trim())}
        load()
    }
    fun publish(scope:String,reuse:Boolean)=task("正在生成社区成图") {
        val project=s.project
        service.save(project.copy(updated=System.currentTimeMillis()))
        withContext(Dispatchers.IO){gallery.publish(project,scope,reuse)}
        note("已发布，草稿已保存")
        discardAndLeave()
        s=s.copy(tab=0,filter=2,profile="",posts=emptyList())
        load()
    }
    fun export(ready:(Project,List<Uri>)->Unit)=task("正在生成高清图片") {
        val p=s.project
        val files=s.exports.ifEmpty { ExportAndShareManager.save(getApplication(),p) }
        s=s.copy(exports=files)
        ready(p,files)
    }
    override fun onCleared(){ service.stop(); (service as? LocalServices)?.client=null }
}

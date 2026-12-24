package com.competition.aiphotostudio.module_editor.community

import android.content.Context
import android.graphics.Bitmap
import android.util.AtomicFile
import android.util.Base64
import com.competition.aiphotostudio.module_editor.model.*
import com.competition.aiphotostudio.module_editor.export.TemplateCanvasRenderer
import com.competition.aiphotostudio.module_editor.demo.sample
import com.google.gson.Gson
import okhttp3.*
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import org.json.JSONObject
import java.io.*
import java.util.UUID
import java.util.concurrent.TimeUnit

data class Post(val id:Long,val name:String,val title:String,val body:String,val layout:String,
    val frames:List<String>,val paper:Paper,val reuse:Boolean=true,val mine:Boolean=false,
    val liked:Boolean=false,val likes:Int=0,val saved:Boolean=false,val comments:List<String> = emptyList(),
    val account:String?=null,val scope:String?=null,val created:String?=null) {
    fun visibleTo(viewer:String,friend:Boolean)=account.orEmpty()==viewer || (viewer.isNotBlank() && (scope=="public" || (scope=="friends" && friend)))
    fun template():Project {
        require(reuse)
        return Project(title="我的同款作品",platform=Platform.valueOf(layout),paper=paper.safe(),targetCount=frames.size)
    }
    fun act(op:String,text:String):Post=when(op) {
        "like" -> copy(liked=!liked,likes=if(liked) maxOf(0,likes-1) else likes+1)
        "save" -> copy(saved=!saved)
        "comment" -> copy(comments=listOf(text)+comments)
        else -> this
    }
}
class Gallery(private val app:Context) {
    private val prefs=app.getSharedPreferences("gallery",0)
    private val folder=File(app.filesDir,"gallery").apply { mkdirs() }
    private val file=AtomicFile(File(folder,"posts.json"))
    private val gson=Gson()
    private val localUsers=LocalAccounts(app)
    val account get()=prefs.getString("account","").orEmpty()
    val online get()=account.startsWith("P")
    val nickname get()=if(account.isEmpty()) "访客" else prefs.getString("display","").orEmpty()
    fun auth(register:Boolean,remote:Boolean,value:String,pwd:String){
        if(value.isBlank() || value.length>16 || pwd.length !in 8..128 || pwd.isBlank())throw SocialError("请填写昵称或 ID，密码至少 8 位")
        val edit=prefs.edit()
        if(remote){
            val data=api(if(register)"register" else "login","name" to value,"account" to value,"password" to pwd)
            edit.putString("account",data.getString("account")).putString("display",data.getString("name")).putString("session",data.getString("token"))
        }else{
            val id=localUsers.auth(register,value,pwd)
            edit.putString("account",id).putString("display",localUsers.name(id))
        }
        check(edit.commit())
    }
    fun logout(){
        if(online) runCatching { api("logout") }
        prefs.edit().remove("account").remove("display").remove("session").commit()
    }
    fun people(op:String,target:String):List<Person> {
        if(account.isBlank())return emptyList()
        if(!online)return localUsers.people(account,op,target)
        val people=api(op,"account" to target).getJSONArray("people")
        return List(people.length()){i->val row=people.getJSONObject(i)
            Person(row.getString("account"),row.getString("name"),row.getString("state"))}
    }
    private val http=OkHttpClient.Builder().callTimeout(20,TimeUnit.SECONDS).followRedirects(false).build()
    private fun api(op:String,vararg kv:Pair<String,Any>):JSONObject {
        val body=JSONObject().put("op",op)
        kv.forEach { body.put(it.first,it.second) }
        val req=Request.Builder().url("http://127.0.0.1:8765/api")
            .header("Authorization",prefs.getString("session","")!!)
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        return http.newCall(req).execute().use {
            if(it.code==403) throw SocialError("请检查账号、密码或访问权限")
            if(!it.isSuccessful) throw SocialError("请核对账号 ID 或内容长度")
            JSONObject(it.body!!.string())
        }
    }
    private fun render(p:Project):List<ByteArray> = p.selected().map {
        val b=TemplateCanvasRenderer.render(app,it,p.paper,p.platform==Platform.JOURNAL,900)
        try {
            val out=ByteArrayOutputStream()
            check(b.compress(Bitmap.CompressFormat.JPEG,82,out))
            if(out.size()>590000) { out.reset(); check(b.compress(Bitmap.CompressFormat.JPEG,55,out)) }
            check(out.size() in 1..600000)
            out.toByteArray()
        } finally { b.recycle() }
    }
    private fun files(images:List<ByteArray>):List<String> = images.map {
        File(folder,UUID.randomUUID().toString()+".jpg").apply { writeBytes(it) }.absolutePath
    }
    private fun write(posts:List<Post>) {
        val stream=file.startWrite()
        try { stream.write(gson.toJson(posts).toByteArray());file.finishWrite(stream) }
        catch(e:Exception){file.failWrite(stream);throw e}
    }
    private fun local():List<Post> {
        if(file.baseFile.exists() || File(folder,"posts.json.bak").exists())
            return gson.fromJson(String(file.readFully()),Array<Post>::class.java).map { if(it.id<0) it.copy(name="Photor · 示例") else it }
        val seed=listOf("山色入秋","湖边的三个傍晚","留给日落的空白").mapIndexed { i,name ->
            val photos=(0..2).map { sample(it+3*i) }
            val p=Project(platform=listOf(Platform.WECHAT_GRID,Platform.JOURNAL,Platform.DOUYIN_FLOW)[i],
                photos=photos,order=photos.map { it.id },paper=papers[i+1])
            Post(-1L-i,"Photor · 示例",name,listOf("把秋天的颜色排成一行。","沿着湖岸，记下三帧暮色。","从暖橙到深蓝。")[i],
                p.platform.name,files(render(p)),p.paper)
        }
        write(seed)
        return seed
    }
    fun list(filter:Int,before:Long=Long.MAX_VALUE,profile:String=""):List<Post> {
        if(!online) {
            val u=account
            return local().mapNotNull { p ->
                val owner=p.account.orEmpty()
                val friend=localUsers.friends(u,owner)
                if(p.id>=0 && !p.visibleTo(u,friend))return@mapNotNull null
                if(localUsers.marked(u,p.id,"report"))return@mapNotNull null
                val mine=p.id>=0 && owner==u
                val saved=localUsers.marked(u,p.id,"save") || (u.isEmpty() && p.saved)
                if(profile.isNotBlank() && owner!=profile)return@mapNotNull null
                if(when(filter){1->!saved;2->!mine;3->!friend;4->!p.reuse;else->false})return@mapNotNull null
                p.copy(mine=mine,saved=saved,liked=localUsers.marked(u,p.id,"like"))
            }
        }
        val a=api("feed","mine" to (filter==2),"saved" to (filter==1),"before" to before,
            "profile" to profile,"contacts" to (filter==3),"templates" to (filter==4)).getJSONArray("posts")
        return List(a.length()){ index ->
            val o=a.getJSONObject(index)
            val pics=o.getJSONArray("pics")
            val comments=o.getJSONArray("comments")
            val style=runCatching {
                val data=JSONObject(o.getString("paper"))
                Paper("community/style","同款",data.getInt("color"),data.getInt("ink"),data.getInt("inset"),data.getInt("radius"),grade=data.optInt("grade"),fx=data.optInt("fx"),layout=data.optInt("layout")).safe()
            }.getOrDefault(papers.first())
            Post(o.getLong("id"),o.getString("name"),o.getString("title"),o.getString("body"),o.getString("layout"),
                List(pics.length()){ pics.getLong(it).toString() },style,o.getBoolean("reuse"),o.getBoolean("mine"),
                o.getBoolean("like"),o.getInt("likes"),o.getBoolean("save"),List(comments.length()){
                    val c=comments.getJSONObject(it);c.getString("name")+"  ·  "+c.getString("msg")
                },o.getString("account"),o.getString("scope"),o.getString("created"))
        }
    }
    fun picture(ref:String,remote:Boolean):Any=if(!remote) File(ref) else
        Base64.decode(api("photo","id" to ref.toLong()).getString("data"),Base64.DEFAULT)

    fun publish(p:Project,scope:String,reuse:Boolean) {
        val title=p.copy.title.ifBlank { p.title }.trim()
        val body=listOf(p.copy.body,p.copy.tags).joinToString("\n").trim().ifBlank { title }
        require(title.length in 1..48 && body.length in 1..600) { "标题限 1–48 字，正文和话题合计最多 600 字" }
        val images=render(p)
        require(images.size in 1..9)
        val style=p.paper.safe().copy(id="community/style",label="同款",author="")
        if(online) {
            require(scope in listOf("private","friends","public"))
            val data=org.json.JSONArray()
            images.forEach { data.put(Base64.encodeToString(it,Base64.NO_WRAP)) }
            api("publish","scope" to scope,"title" to title,"body" to body,"layout" to p.platform.name,
                "reuse" to reuse,"pics" to data,"paper" to if(reuse) gson.toJson(style) else "")
        } else {
            val list=local()
            write(listOf(Post(System.currentTimeMillis(),nickname,title,body,p.platform.name,files(images),style,reuse,true,created=java.time.LocalDate.now().toString(),account=account,scope=if(account.isEmpty()) "private" else scope))+list)
        }
    }
    fun change(p:Post,op:String,msg:String="") {
        require(op!="delete" || p.mine)
        if(online) {
            api(op,"id" to p.id,"on" to if(op=="like") !p.liked else !p.saved,"msg" to msg)
        } else {
            if(op in listOf("like","save","report")){
                localUsers.change(account,p.id,op)
                if(op=="save" && account.isEmpty())write(local().map { if(it.id==p.id) it.copy(saved=false) else it })
                if(op=="like")write(local().map { if(it.id==p.id) it.copy(likes=p.act("like","").likes) else it })
                return
            }
            val remove=op=="delete"
            write(local().mapNotNull { if(it.id!=p.id) it else if(remove) null else it.act(op,"$nickname  ·  $msg") })
            if(remove) p.frames.forEach { File(it).delete() }
        }
    }
}

package com.competition.aiphotostudio.module_editor.integration

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.competition.aiphotostudio.module_editor.contract.*
import androidx.room.withTransaction
import com.competition.aiphotostudio.module_editor.data.local.EditorDatabase
import com.competition.aiphotostudio.module_editor.data.local.ProjectEntity
import com.competition.aiphotostudio.module_editor.data.local.LocalBgmCatalog
import com.competition.aiphotostudio.module_editor.model.*
import com.competition.aiphotostudio.module_editor.domain.*
import com.google.gson.Gson
import com.competition.aiphotostudio.module_editor.data.remote.MultimodalLlmClient
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class ModuleEntryActivity:Activity() {
    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        startActivity(EditorContract.createLaunchIntent(this))
        finish()
    }
}

// Application 初始化可覆盖进程回收后系统直接恢复编辑器的情况。
class EditorApp:Application(),androidx.work.Configuration.Provider {
    val glassDatabase by lazy {
        androidx.room.Room.databaseBuilder(this,com.photor.anchor.data.MemoryDatabase::class.java,"photor_glass.db")
            .addMigrations(com.photor.anchor.data.MemoryDatabase.MIGRATION_1_2).build()
    }
    val glassStore by lazy { com.photor.anchor.data.RoomMemoryStore(glassDatabase) }
    val memory by lazy {
        val fixtures=com.swc.memoryanchor.cloud.FixtureCloudServices.asServices()
        com.swc.memoryanchor.feature.MemoryAnchorGraph(
            com.swc.memoryanchor.data.MemoryAnchorDataFactory.create(this,
                fixtures.photoUnderstanding,fixtures.eventRecapComposer,namespace="photor_memory"))
    }
    override val workManagerConfiguration:androidx.work.Configuration
        get()=androidx.work.Configuration.Builder().setWorkerFactory(memory.factory.workerFactory).build()
    override fun onCreate() {
        super.onCreate()
        EditorBindings.services=LocalServices(this)
    }
}

internal object Snapshot {
    private val gson=Gson()
    fun row(p:Project)=ProjectEntity(
        projectId=p.id, title=p.title, anchorId=p.anchorId, platform=TargetPlatform.valueOf(p.platform.name),
        candidatePhotosJson=gson.toJson(p.photos), selectedPhotoIdsJson=gson.toJson(p.order),
        slotReasonsJson=gson.toJson(p.reasons), captionTitle=p.copy.title, captionBody=p.copy.body,
        hashtagsJson=gson.toJson(p.copy.tags.split(" ")),bgmId=p.music,updatedAt=p.updated,
        planJson=gson.toJson(p))
    fun read(row:ProjectEntity):Project?=runCatching {
        val p=gson.fromJson(requireNotNull(row.planJson),Project::class.java)
        require(p.id==row.projectId && p.order.distinct()==p.order && p.order.size<=9)
        p.selected()
        p.copy(paper=p.paper.safe())
    }.getOrNull()
}

internal object LegacyDrafts {
    fun convert(raw:String, existing:ProjectEntity?):ProjectEntity? {
        val valid=runCatching {
            val obj=com.google.gson.JsonParser.parseString(raw).asJsonObject
            require(obj["id"].asJsonPrimitive.isString && obj["id"].asString.isNotBlank())
            require(obj["photos"].isJsonArray && obj["order"].isJsonArray)
            val old=Gson().fromJson(obj,Project::class.java)
            Snapshot.read(Snapshot.row(old))
        }.getOrNull() ?: return null
        if(existing==null) return Snapshot.row(valid)
        if(Snapshot.read(existing)==valid) return null
        return Snapshot.row(valid.copy(id="legacy-"+valid.id,title=valid.title+"（旧版）"))
    }
}

class LocalServices(private val app:Application):EditorServices {
    private val db=EditorDatabase.open(app)
    private val dao=db.projects()
    private val migration=kotlinx.coroutines.sync.Mutex()
    private suspend fun importDrafts() {
        migration.lock()
        try {
            val prefs=app.getSharedPreferences("editor_a_demo",0)
            val marks=app.getSharedPreferences("draft_import_v1",0)
            for((id,raw) in prefs.all) {
                if(raw !is String || marks.contains(id)) continue
                val imported=db.withTransaction {
                    val existing=dao.load(id)
                    val row=LegacyDrafts.convert(raw,existing)
                    when {
                        row==null -> existing!=null && Snapshot.read(existing)!=null
                        row.projectId !in listOf(id,"legacy-"+id) -> false
                        else -> {
                            if(dao.load(row.projectId)==null) dao.save(row)
                            true
                        }
                    }
                }
                if(imported) marks.edit().putBoolean(id,true).commit()
            }
        } finally { migration.unlock() }
    }
    override val drafts=flow {
        importDrafts()
        emitAll(dao.observe().map { rows -> rows.mapNotNull(Snapshot::read) })
    }.flowOn(Dispatchers.IO)
    @Volatile var client:MultimodalLlmClient?=null
    private fun brief(input:Project,remote:Boolean)=Brief(TargetPlatform.valueOf(input.platform.name),
        input.title,input.emotion,input.styles,CopyTone.valueOf(input.tone.name),
        offlineDemoMode=!remote,allowCloud=remote,privacyFilterEnabled=input.privacy,
        count=input.targetCount.takeIf { it>0 } ?: input.platform.count)
    @Volatile var rewriteNotice:String?=null
        private set
    override suspend fun rewrite(input:Project,tone:Tone):Copy {
        val items=input.selected().map {
            PhotoItem(photoId=it.id,takenAt=it.date,sceneType=SceneType.entries.find { scene -> scene.name==it.scene } ?: SceneType.OTHER)
        }
        val remote=client.takeIf { input.privacy }
        val b=brief(input.copy(tone=tone),remote!=null)
        val current=OfflinePlanner.plan(items,b).copy(
            recommendedOrder=items.mapIndexed { i,it -> Slot(it.photoId,i,"当前顺序") },
            copywriting=Caption(input.copy.title,input.copy.body,input.copy.tags.split(" ")))
        val result=RegenerateCopyUseCase(remote)(current,items,b)
        rewriteNotice=if(result.cloudUsed) "${remote?.label} · 文案已更新" else "已使用本机文案模板"
        val data=result.plan.copywriting
        return Copy(data.title,data.body,data.hashtags.joinToString(" "))
    }
    private val music=LocalBgmCatalog()
    override fun play(track:Track,onEnd:()->Unit)=music.play(app,music.tracks.find { it.id==track.id || it.title==track.title } ?: music.matchLocalBgm(track.mood),onEnd)
    override fun stop()=music.close()
    override suspend fun save(project:Project)=withContext(Dispatchers.IO) { dao.save(Snapshot.row(project)) }
    override suspend fun delete(id:String)=dao.delete(id)
    override suspend fun arrange(input:Project,progress:(String)->Unit):Project=withContext(Dispatchers.IO) {
        progress("本机画质筛选与连拍去重")
        val items=input.photos.map { p ->
            PhotoItem(photoId=p.id,sourceUri=p.uri,takenAt=p.date,
                sceneType=SceneType.entries.find { it.name==p.scene } ?: SceneType.OTHER,
                qualityScore=p.score ?: if(p.sample!=null) 80 else -1)
        }
        val filtered=PhotoPreFilterUseCase()(items) { photo -> sample(photo) }
        val kept=if(input.targetCount>filtered.kept.size) {
            val included=filtered.kept.map { it.photoId }.toSet()
            filtered.kept+items.filter { it.photoId !in included }.sortedByDescending { it.qualityScore }.take(input.targetCount-filtered.kept.size)
        } else filtered.kept.ifEmpty { items }
        val remote=client.takeIf { input.privacy && kept.all { it.sourceUri.isNotBlank() } }
        progress(if(remote!=null) "隐私处理与模型编排" else "本地编排与隐私检查")
        val result=GenerateLayoutPlanUseCase(app,remote)(FilterResult(kept,emptyList()),brief(input,remote!=null))
        val plan=result.plan
        val ordered=plan.recommendedOrder.map { it.photoId }
        val dates=kept.associateBy { it.photoId }
        val arranged=input.copy(order=ordered,photos=input.photos.map { source ->
            dates[source.id]?.let { source.copy(date=it.takenAt) } ?: source
        })
        val moods=music.tracks.map { Track(it.id,it.title,"公版选段",it.mood,plan.musicRecommendation.reason) }
        val reasons=filtered.discarded.associate { it.photoId to it.reason }+
            plan.discarded.associate { it.photoId to it.reason }+
            plan.recommendedOrder.associate { it.photoId to it.reason }
        val status=if(input.targetCount>filtered.kept.size) "为匹配同款张数补入备选照片" else if(filtered.kept.isEmpty()) "初筛全部未通过，已保留原素材供手选"
            else "初筛备选 " + filtered.discarded.size + " 张"
        arranged.copy(reasons=reasons,
            copy=if(input.copy==Copy()) plan.copywriting.run { Copy(title,body,hashtags.joinToString(" ")) } else input.copy,
            tracks=moods,music=moods.find { it.id==input.music }?.id ?: music.matchLocalBgm(plan.musicRecommendation.moodTag).id,
            report="已选 ${ordered.size} / ${items.size} 张  ·  $status\n"+result.notice+
            (result.privacy?.let { " · 清除元数据 ${it.strippedExifCount} 张，遮挡 ${it.maskedSensitiveCount} 处（仅分析副本）" } ?: ""))
    }

    private fun sample(p:PhotoItem):PhotoPreFilterUseCase.Sample? {
        if(!p.sourceUri.startsWith("content://")) return null
        return try {
            val uri=android.net.Uri.parse(p.sourceUri)
            fun stream()=requireNotNull(app.contentResolver.openInputStream(uri))
            val o=android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds=true; inSampleSize=1 }
            stream().use { android.graphics.BitmapFactory.decodeStream(it,null,o) }
            o.inJustDecodeBounds=false
            while(maxOf(o.outWidth,o.outHeight)/o.inSampleSize>384) o.inSampleSize*=2
            val b=stream().use { android.graphics.BitmapFactory.decodeStream(it,null,o) } ?: return null
            try {
                require(minOf(b.width,b.height)>=3)
                val px=IntArray(b.width*b.height)
                b.getPixels(px,0,b.width,0,0,b.width,b.height)
                val date=runCatching {
                    val raw=stream().use { android.media.ExifInterface(it).getAttribute("DateTimeOriginal") }
                    java.time.LocalDateTime.parse(raw,java.time.format.DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss")).toString()
                }.getOrDefault("")
                PhotoPreFilterUseCase.Sample(px,b.width,b.height,date)
            } finally { b.recycle() }
        } catch(e:Exception) { null }
    }
}



package com.competition.aiphotostudio.module_editor.domain

import com.competition.aiphotostudio.module_editor.model.*
import com.competition.aiphotostudio.module_editor.data.remote.*
import android.content.Context
import kotlinx.coroutines.*
import java.io.File

class GenerateLayoutPlanUseCase(context:Context,private val client:MultimodalLlmClient?=null) {
    private val privacy=PrivacyDesensitizeUseCase(context)
    suspend fun prepare(items:List<PhotoItem>)=withContext(Dispatchers.IO) {
        PhotoPreFilterUseCase()(items,privacy::sample)
    }
    suspend operator fun invoke(filtered:FilterResult,b:Brief):Outcome=withContext(Dispatchers.IO) {
        val items=filtered.kept
        require(items.isNotEmpty()) { "没有通过初筛的照片，请重新选图或手动恢复" }
        var stats:DesensitizeResult?=null
        fun finish(plan:AiLayoutPlan,cloud:Boolean,msg:String)=Outcome(
            plan.copy(discarded=filtered.discarded+plan.discarded),cloud,msg,stats)
        fun local(msg:String)=finish(OfflinePlanner.plan(items,b),false,msg)
        val remote=client
        if(!b.privacyFilterEnabled) return@withContext local("隐私过滤已关闭，仅在本地编排")
        if(remote==null || b.offlineDemoMode || !b.allowCloud) {
            val real=items.filter { it.sourceUri.isNotBlank() }
            if(real.isNotEmpty()) {
                try {
                    val result=privacy(real)
                    stats=result.copy(processedAssets=result.processedAssets.map { it.copy(desensitizedCachePath=null) })
                    result.processedAssets.forEach { it.desensitizedCachePath?.let { path -> File(path).delete() } }
                } catch(e:CancellationException) { throw e }
                  catch(e:Exception) { return@withContext local("隐私检测失败，未上传照片") }
            }
            return@withContext local("使用本地编排，未上传照片")
        }
        val batch=items.sortedByDescending { it.qualityScore }.take(16).sortedBy { it.time() }
        val n=minOf(batch.size,OfflinePlanner.count(b))
        try {
            val safe=privacy(batch)
            try {
                stats=safe.copy(processedAssets=safe.processedAssets.map { it.copy(desensitizedCachePath=null) })
                ensureActive()
                val raw=remote.ask(b.copy(count=n),safe.processedAssets)
                val parsed=PlanParser.parse(raw,batch,n,remote.local)
                val extra=items.filterNot { it in batch }.map { Rejected(it.photoId,"超过模型候选上限") }
                finish(parsed.copy(discarded=parsed.discarded+extra),true,"${remote.label} · 已完成选图与文案")
            } finally {
                safe.processedAssets.forEach { it.desensitizedCachePath?.let { path -> File(path).delete() } }
            }
        } catch(e:CancellationException) { throw e }
          catch(e:Exception) { local(if(stats==null) "脱敏未完成，已阻止上传并使用本地编排" else "${remote.label}未返回有效结果，已改用模板") }
    }
}


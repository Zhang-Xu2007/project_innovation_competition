package com.competition.aiphotostudio.module_editor.domain

import com.competition.aiphotostudio.module_editor.model.*
import com.competition.aiphotostudio.module_editor.data.remote.*
import kotlinx.coroutines.*

class RegenerateCopyUseCase(private val client:MultimodalLlmClient?=null) {
    suspend operator fun invoke(plan:AiLayoutPlan,photos:List<PhotoItem>,b:Brief)=withContext(Dispatchers.IO) {
        val byId=photos.associateBy { it.photoId }
        val ordered=plan.recommendedOrder.sortedBy { it.slotIndex }.map { byId.getValue(it.photoId) }
        if(client!=null && b.allowCloud && b.privacyFilterEnabled && !b.offlineDemoMode) {
            try {
                val c=PlanParser.caption(client.ask(b,ordered,true,plan.copywriting),client.local)
                return@withContext Outcome(plan.copy(copywriting=c),true,"文案已更新")
            } catch(e:CancellationException) { throw e }
              catch(e:Exception) { /* 保留原图顺序，仅重写文案 */ }
        }
        Outcome(plan.copy(copywriting=OfflinePlanner.caption(b,ordered)),false,"使用本地文案")
    }
}

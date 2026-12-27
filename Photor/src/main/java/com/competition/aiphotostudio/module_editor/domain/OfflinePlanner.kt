package com.competition.aiphotostudio.module_editor.domain

import com.competition.aiphotostudio.module_editor.model.*

object OfflinePlanner {
    fun count(b:Brief)=when(b.platform) {
        TargetPlatform.JOURNAL -> b.count.coerceIn(1,6)
        TargetPlatform.WECHAT_GRID -> b.count.coerceIn(1,9)
        else -> b.count.coerceIn(1,9)
    }
    fun plan(items:List<PhotoItem>,b:Brief):AiLayoutPlan {
        require(items.isNotEmpty()) { "暂无合格照片，请重新选择" }
        val top=items.sortedByDescending { it.qualityScore }.take(count(b))
        val main=top.first()
        val ordered=when(b.platform) {
            TargetPlatform.WECHAT_GRID -> {
                val slots=arrayOfNulls<PhotoItem>(top.size)
                slots[if(top.size>=5) 4 else 0]=main
                val pool=top.drop(1).toMutableList()
                for(i in listOf(0,2,6,8,1,3,5,7)) {
                    if(i>=slots.size || slots[i]!=null) continue
                    val chosen=pool.firstOrNull { (it.sceneType==SceneType.LANDSCAPE)==(i%2==0) } ?: pool.first()
                    slots[i]=chosen
                    pool.remove(chosen)
                }
                slots.filterNotNull()
            }
            TargetPlatform.JOURNAL -> top.sortedBy { it.time() }
            else -> listOf(main)+top.drop(1).sortedBy { it.time() }
        }
        val mood=when {
            b.emotionTag in listOf("治愈","复古","轻快","极简") -> b.emotionTag
            b.tone==CopyTone.MINIMAL -> "极简"
            b.platform==TargetPlatform.JOURNAL -> "复古"
            b.tone==CopyTone.CASUAL -> "轻快"
            else -> "治愈"
        }
        val slots=ordered.mapIndexed { i,p ->
            Slot(p.photoId,i,when {
                b.platform==TargetPlatform.JOURNAL -> "按拍摄时间串联回忆"
                p==main -> if(i==4) "最高分主图放在中心" else "最高分照片作为封面"
                b.platform!=TargetPlatform.WECHAT_GRID -> "按时间推进故事"
                p.sceneType==SceneType.LANDSCAPE -> "用风光舒展画面"
                else -> "穿插生活细节"
            })
        }
        return AiLayoutPlan(slots,items.filterNot { it in top }.map { Rejected(it.photoId,"本次版面位置有限") },
            caption(b,ordered),Music(mood,"呼应本次创作的情绪与文案"))
    }
    fun caption(b:Brief,photos:List<PhotoItem>):Caption {
        val day=photos.firstOrNull()?.takenAt.orEmpty().take(10)
        val subject=when(photos.firstOrNull()?.sceneType) {
            SceneType.FOOD -> "餐桌上的时光"
            SceneType.LANDSCAPE -> "沿途的风景"
            SceneType.PORTRAIT -> "镜头里的人"
            else -> "生活切片"
        }
        val title=b.anchorTitle.ifBlank { subject }.take(18)
        val prefix=if(b.platform==TargetPlatform.JOURNAL && day.isNotBlank()) "$day · " else ""
        val body=when(b.tone) {
            CopyTone.POETIC -> "翻到《$title》，那些没有写进日记的细节，又沿着照片里的光慢慢浮现。"
            CopyTone.CASUAL -> "《$title》终于整理好了！本来只想发一张，结果每张都说自己值得一个位置。"
            CopyTone.MINIMAL -> "《$title》。留下这几帧。"
        }
        return Caption(title,prefix+body,listOf("#$subject","#日常记录","#Photor"))
    }
}

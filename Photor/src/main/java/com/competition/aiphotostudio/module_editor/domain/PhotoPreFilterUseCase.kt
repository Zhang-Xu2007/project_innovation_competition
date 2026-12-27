package com.competition.aiphotostudio.module_editor.domain

import com.competition.aiphotostudio.module_editor.model.*
import java.time.*
import kotlin.math.*

internal fun PhotoItem.time():Long = runCatching { Instant.parse(takenAt).toEpochMilli() }
    .recoverCatching { LocalDateTime.parse(takenAt).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }
    .getOrDefault(Long.MAX_VALUE)

class PhotoPreFilterUseCase {
    data class Sample(val pixels:IntArray,val width:Int,val height:Int,val date:String="")
    data class Metrics(val variance:Double,val brightness:Int,val histogram:IntArray)
    fun measure(s:Sample):Metrics {
        val w=s.width
        require(w>=3 && s.height>=3 && s.pixels.size==w*s.height)
        val hist=IntArray(512)
        val gray=s.pixels.map { c ->
            val r=c shr 16 and 255
            val g=c shr 8 and 255
            val b=c and 255
            hist[(r/32)*64+(g/32)*8+b/32]++
            (299*r+587*g+114*b)/1000
        }
        var sum=0.0
        var squares=0.0
        for(y in 1 until s.height-1) for(x in 1 until w-1) {
            val i=y*w+x
            val v=gray[i-1]+gray[i+1]+gray[i-w]+gray[i+w]-4*gray[i]
            sum+=v
            squares+=v*v
        }
        val n=(w-2)*(s.height-2)
        return Metrics(squares/n-(sum/n).pow(2),gray.average().roundToInt(),hist)
    }
    private fun cosine(a:IntArray,b:IntArray):Double {
        fun dot(x:IntArray,y:IntArray)=x.indices.sumOf { x[it].toDouble()*y[it] }
        return dot(a,b)/sqrt(dot(a,a)*dot(b,b))
    }
    operator fun invoke(items:List<PhotoItem>, read:(PhotoItem)->Sample?):FilterResult {
        require(items.map { it.photoId }.distinct().size==items.size)
        val rejected=mutableListOf<Rejected>()
        val scored=items.mapNotNull { p ->
            val sample=read(p)
            val m=sample?.let(::measure)
            if(m==null && (p.sourceUri.isNotEmpty() || p.qualityScore !in 0..100)) {
                rejected+=Rejected(p.photoId,"无法读取照片")
                return@mapNotNull null
            }
            val blur=m?.variance ?: p.blurScore
            val light=m?.brightness ?: p.brightnessScore
            val reason=when {
                light<35 -> "严重欠曝"
                light>230 -> "高光过曝"
                blur<60 -> "画面模糊"
                else -> "综合质量偏低"
            }
            val score=if(p.qualityScore in 0..100) p.qualityScore
                else if(light !in 35..230 || blur<60) 45
                else (80+min(20.0,(blur-60)/12)-abs(light-128)*0.14).roundToInt()
            if(score<65) {
                rejected+=Rejected(p.photoId,reason)
                null
            } else p.copy(qualityScore=score,blurScore=blur,brightnessScore=light,
                takenAt=sample?.date?.ifBlank { p.takenAt } ?: p.takenAt) to m
        }.sortedBy { it.first.time() }
        val kept=mutableListOf<PhotoItem>()
        var last:Pair<PhotoItem,Metrics?>?=null
        for(entry in scored) {
            val (p,m)=entry
            val prev=last
            val h=prev?.second?.histogram
            if(prev!=null && h!=null && m!=null && p.time()!=Long.MAX_VALUE &&
                p.time()-prev.first.time()<3000 && cosine(h,m.histogram)>0.94) {
                val best=kept.last()
                val loser=if(p.qualityScore>best.qualityScore) {
                    kept[kept.lastIndex]=p
                    best
                } else p
                rejected+=Rejected(loser.photoId,"与相邻连拍高度相似，保留质量较高的一张")
            } else kept+=p
            last=entry
        }
        return FilterResult(kept,rejected)
    }
}

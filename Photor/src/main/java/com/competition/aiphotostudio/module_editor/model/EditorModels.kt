package com.competition.aiphotostudio.module_editor.model

import java.util.UUID

enum class Platform(val label:String, val app:String, val pkg:String, val count:Int) {
    WECHAT_GRID("微信九宫格","微信","com.tencent.mm",9),
    DOUYIN_FLOW("抖音连贯流","抖音","com.ss.android.ugc.aweme",5),
    TIKTOK_FLOW("TikTok 叙事流","TikTok","com.zhiliaoapp.musically",5),
    JOURNAL("记忆手账","小红书","com.xingin.xhs",4)
}
enum class Tone(val label:String) { POETIC("文艺治愈"), CASUAL("轻松幽默"), MINIMAL("极简留白") }
data class Photo(val id:String, val uri:String="", val date:String="", val location:String="",
    val score:Int?=null, val note:String="", val scene:String="OTHER", val sample:Int?=null)
data class Copy(val title:String="", val body:String="", val tags:String="") {
    fun text() = listOf(title,body,tags).filter { it.isNotBlank() }.joinToString("\n\n")
}
data class Track(val id:String,val title:String,val artist:String,val mood:String,val reason:String)
data class Paper(val id:String, val label:String, val color:Int, val ink:Int,
    val inset:Int, val radius:Int, val author:String="", val version:Int=1, val grade:Int=0,val fx:Int=0,val layout:Int=0) {
    fun safe() = copy(inset=inset.coerceIn(0,140), radius=radius.coerceIn(0,160),grade=grade.coerceIn(0,5),fx=fx.coerceIn(0,4),layout=layout.coerceIn(0,4))
}
val grades=listOf("原色","日落","海盐","黑白","胶片","浓郁")
val effects=listOf("无特效","暗角","颗粒","漏光","柔雾")
val layouts=listOf("满幅","拍立得","胶片带","杂志封面","宽银幕")
val papers = listOf(
    Paper("plain","原片",0xffffffff.toInt(),0xff242424.toInt(),0,0),
    Paper("cream","燕麦纸",0xfffaf1df.toInt(),0xff684534.toInt(),48,12),
    Paper("ink","黑胶",0xff222528.toInt(),0xfff5dfbf.toInt(),64,36),
    Paper("sage","青苔",0xffdee6db.toInt(),0xff26483d.toInt(),76,96),
    Paper("weekend","周末日记",0xfff8ecd6.toInt(),0xff613b27.toInt(),46,12,grade=1,layout=1),
    Paper("reel","电影胶卷",0xff1d2024.toInt(),0xfffdf0d3.toInt(),68,8,grade=4,fx=2,layout=2),
    Paper("mag","都市画报",0xffeeeae3.toInt(),0xff181b22.toInt(),40,0,grade=3,layout=3),
    Paper("sea","蓝调影院",0xff102631.toInt(),0xffeaf9ff.toInt(),22,0,grade=2,fx=1,layout=4),
    Paper("dusk","落日余晖",0xfffbe7d1.toInt(),0xff9a3c1f.toInt(),28,24,grade=1,fx=3),
    Paper("mist","雾中花园",0xffe8efe7.toInt(),0xff193b2a.toInt(),54,66,grade=5,fx=4)
)
data class Project(
    val id:String=UUID.randomUUID().toString(), val title:String="未命名作品",
    val anchorId:String?=null,val emotion:String="",val styles:List<String> = emptyList(),
    val platform:Platform=Platform.WECHAT_GRID,val privacy:Boolean=true,
    val photos:List<Photo> = emptyList(),val order:List<String> = emptyList(),
    val reasons:Map<String,String> = emptyMap(),val copy:Copy=Copy(),val tone:Tone=Tone.POETIC,
    val tracks:List<Track> = emptyList(),val music:String="",val paper:Paper=papers.first(),
    val report:String="",val updated:Long=0,val targetCount:Int=0
) {
    fun selected() = order.map { id -> photos.first { it.id==id } }
    fun swap(a:Int,b:Int):Project {
        if(a !in order.indices || b !in order.indices || a==b) return this
        return copy(order=order.toMutableList().apply { set(a,order[b]); set(b,order[a]) },
            reasons=reasons+mapOf(order[a] to "手动调序",order[b] to "手动调序"))
    }
    fun replace(i:Int,id:String):Project {
        if(i !in order.indices || id in order || photos.none { it.id==id }) return this
        return copy(order=order.toMutableList().apply { set(i,id) },
            reasons=reasons+mapOf(order[i] to "手动移至备选",id to "手动选入"))
    }
}
enum class Page { HUB, IMPORT, WORKBENCH, EXPORT }

internal fun Project.restoreOrder(previous:Project):Project {
    require(previous.id==id)
    return copy(order=previous.order,reasons=previous.reasons,platform=previous.platform,
        report=previous.report,photos=previous.photos)
}
internal fun Project.resumePage()=if(order.isEmpty()) Page.IMPORT else Page.WORKBENCH

package com.competition.aiphotostudio.module_editor.model

import java.util.UUID

enum class TargetPlatform(val displayName:String,val idealCount:Int,val packageName:String) {
    WECHAT_GRID("微信九宫格",9,"com.tencent.mm"),
    DOUYIN_FLOW("抖音连贯流",5,"com.ss.android.ugc.aweme"),
    TIKTOK_FLOW("TikTok 叙事流",5,"com.zhiliaoapp.musically"),
    JOURNAL("记忆手账卡片",4,"com.xingin.xhs")
}
enum class SceneType { PORTRAIT, LANDSCAPE, FOOD, OTHER }
enum class CopyTone { POETIC, CASUAL, MINIMAL }

data class PhotoItem(
    val photoId:String=UUID.randomUUID().toString(), val sourceUri:String="",
    val desensitizedCachePath:String?=null, val takenAt:String="", val locationName:String="",
    val sceneType:SceneType=SceneType.OTHER, val qualityScore:Int=-1,
    val blurScore:Double=0.0,val brightnessScore:Int=0,val lightNote:String="",
    val isDesensitized:Boolean=false,val demoColorHex:Long=0L,val demoLabel:String=""
)
data class Brief(val platform:TargetPlatform, val anchorTitle:String="", val emotionTag:String="",
    val styleTags:List<String> = emptyList(), val tone:CopyTone=CopyTone.POETIC,
    val offlineDemoMode:Boolean=true, val allowCloud:Boolean=false,
    val privacyFilterEnabled:Boolean=true, val count:Int=platform.idealCount)

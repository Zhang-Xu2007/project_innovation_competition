package com.competition.aiphotostudio.module_editor.model

data class Slot(val photoId:String,val slotIndex:Int,val reason:String)
data class Rejected(val photoId:String,val reason:String)
data class Caption(val title:String,val body:String,val hashtags:List<String>)
data class Music(val moodTag:String,val reason:String)
data class AiLayoutPlan(val recommendedOrder:List<Slot>,val discarded:List<Rejected>,
    val copywriting:Caption,val musicRecommendation:Music)
data class FilterResult(val kept:List<PhotoItem>,val discarded:List<Rejected>)
data class DesensitizeResult(val processedAssets:List<PhotoItem>,val strippedExifCount:Int,val maskedSensitiveCount:Int)
data class Outcome(val plan:AiLayoutPlan,val cloudUsed:Boolean,val notice:String,
    val privacy:DesensitizeResult?=null)

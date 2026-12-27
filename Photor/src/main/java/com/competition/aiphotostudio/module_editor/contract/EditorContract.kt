package com.competition.aiphotostudio.module_editor.contract

import android.app.Activity
import android.content.*
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.content.IntentCompat
import com.competition.aiphotostudio.module_editor.model.*
import com.competition.aiphotostudio.module_editor.ui.EditorHostActivity

object EditorContract {
    const val EXTRA_PHOTO_URIS="photo_uris"
    const val EXTRA_ANCHOR_ID="anchor_id"
    const val EXTRA_ANCHOR_TITLE="anchor_title"
    const val EXTRA_EMOTION_TAG="emotion_tag"
    const val EXTRA_STYLE_TAGS="style_tags"
    const val EXTRA_PREFERRED_PLATFORM="preferred_platform"
    const val EXTRA_PRIVACY_FILTER_ENABLED="privacy_filter_enabled"
    fun createLaunchIntent(context:Context, photos:List<Uri> = emptyList(), anchorId:String?=null,
        title:String?=null, emotion:String?=null, styles:List<String> = emptyList(),
        platform:Platform=Platform.WECHAT_GRID, privacy:Boolean=true) =
        Intent(context,EditorHostActivity::class.java).apply {
            require(photos.all { it.scheme=="content" })
            putParcelableArrayListExtra(EXTRA_PHOTO_URIS,ArrayList(photos))
            putExtra(EXTRA_ANCHOR_ID,anchorId)
            putExtra(EXTRA_ANCHOR_TITLE,title)
            putExtra(EXTRA_EMOTION_TAG,emotion)
            putStringArrayListExtra(EXTRA_STYLE_TAGS,ArrayList(styles))
            putExtra(EXTRA_PREFERRED_PLATFORM,platform.name)
            putExtra(EXTRA_PRIVACY_FILTER_ENABLED,privacy)
            if(photos.isNotEmpty()) clipData=ClipData.newRawUri("photos",photos.first()).apply {
                photos.drop(1).forEach { addItem(ClipData.Item(it)) }
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    fun read(i:Intent) = Project(
        title=i.getStringExtra(EXTRA_ANCHOR_TITLE)?:"未命名作品",
        anchorId=i.getStringExtra(EXTRA_ANCHOR_ID),emotion=i.getStringExtra(EXTRA_EMOTION_TAG).orEmpty(),
        styles=i.getStringArrayListExtra(EXTRA_STYLE_TAGS).orEmpty(),
        platform=Platform.entries.find { it.name==i.getStringExtra(EXTRA_PREFERRED_PLATFORM) }?:Platform.WECHAT_GRID,
        privacy=i.getBooleanExtra(EXTRA_PRIVACY_FILTER_ENABLED,true),
        photos=IntentCompat.getParcelableArrayListExtra(i,EXTRA_PHOTO_URIS,Uri::class.java)
            .orEmpty().filter { it.scheme=="content" }.distinct().map { Photo(it.toString(),it.toString()) })
}
data class CameraRetakeRequest(val scene:String="LANDSCAPE",val hint:String="补拍一张有留白的风景")
class CameraRetakeContract:ActivityResultContract<CameraRetakeRequest,Photo?>() {
    override fun createIntent(context:Context,input:CameraRetakeRequest) =
        Intent("com.competition.aiphotostudio.RETAKE").setPackage(context.packageName)
            .putExtra("suggested_scene",input.scene).putExtra("hint_text",input.hint)
    override fun parseResult(resultCode:Int,intent:Intent?):Photo? {
        if(resultCode!=Activity.RESULT_OK || intent==null) return null
        val u=IntentCompat.getParcelableExtra(intent,"photo_uri",Uri::class.java)?:return null
        if(u.scheme!="content") return null
        return Photo(u.toString(),u.toString(),score=intent.getIntExtra("quality_score",90).coerceIn(0,100),
            note=intent.getStringExtra("light_note").orEmpty(),scene=intent.getStringExtra("scene_type")?:"OTHER")
    }
}
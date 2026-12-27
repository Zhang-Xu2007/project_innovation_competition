package com.competition.aiphotostudio.module_editor.export

import android.content.*
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import com.competition.aiphotostudio.module_editor.model.*
import kotlinx.coroutines.*
import java.util.Locale

object ExportAndShareManager {
    suspend fun save(c:Context,p:Project):List<Uri> = withContext(Dispatchers.IO) {
        val resolver=c.contentResolver
        val batch=mutableListOf<Uri>()
        val start=System.currentTimeMillis()
        val table=MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        try {
            p.selected().forEachIndexed { i,photo ->
                ensureActive()
                val date=start-i*1000L
                val values=ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME,String.format(Locale.ROOT,"AIPS_%d_%02d.jpg",start,i+1))
                    put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/Photor/")
                    put(MediaStore.Images.Media.MIME_TYPE,"image/jpeg")
                    put(MediaStore.Images.Media.DATE_TAKEN,date)
                    put(MediaStore.Images.Media.DATE_ADDED,date/1000)
                    put(MediaStore.Images.Media.DATE_MODIFIED,date/1000)
                    put(MediaStore.Images.Media.IS_PENDING,1)
                }
                val uri=checkNotNull(resolver.insert(table,values))
                batch.add(uri)
                val bitmap=TemplateCanvasRenderer.render(c,photo,p.paper,p.platform==Platform.JOURNAL)
                try {
                    checkNotNull(resolver.openOutputStream(uri)).use {
                        check(bitmap.compress(Bitmap.CompressFormat.JPEG,95,it))
                    }
                } finally { bitmap.recycle() }
            }
            batch.forEach {
                check(resolver.update(it,ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING,0) },null,null)>0)
            }
            batch.toList()
        } catch(e:Exception) {
            batch.forEach { runCatching { resolver.delete(it,null,null) } }
            throw e
        }
    }
    fun publish(c:Context,p:Project,uris:List<Uri>,share:Boolean):String {
        val caption=p.copy.text()
        c.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Photor",caption))
        val target=if(share) {
            val send=Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type="image/jpeg"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM,ArrayList(uris))
                putExtra(Intent.EXTRA_TEXT,caption)
                clipData=ClipData.newRawUri("作品",uris.first()).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            Intent.createChooser(send,"分享图文")
        } else c.packageManager.getLaunchIntentForPackage(p.platform.pkg)
        val message="已存相册并复制文案"
        return if(target!=null && runCatching { c.startActivity(target) }.isSuccess) message
            else "$message，未能打开目标应用"
    }
}
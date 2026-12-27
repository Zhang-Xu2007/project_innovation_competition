package com.competition.aiphotostudio.module_editor.domain

import com.competition.aiphotostudio.module_editor.model.*
import android.content.Context
import android.graphics.*
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.*
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.*
import kotlinx.coroutines.tasks.await
import java.io.File
import java.util.UUID
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

class PrivacyDesensitizeUseCase(context:Context) {
    private val resolver=context.applicationContext.contentResolver
    private val dir=File(context.cacheDir,"desensitized")
    private fun stream(p:PhotoItem)=requireNotNull(resolver.openInputStream(
        Uri.parse(p.sourceUri).also { require(it.scheme=="content") }))
    private fun exif(p:PhotoItem)=stream(p).use { ExifInterface(it) }

    private fun decode(p:PhotoItem,max:Int,e:ExifInterface):Bitmap {
        val opts=BitmapFactory.Options().apply { inJustDecodeBounds=true; inSampleSize=1 }
        stream(p).use { BitmapFactory.decodeStream(it,null,opts) }
        val size=maxOf(opts.outWidth,opts.outHeight)
        require(size>0)
        opts.inJustDecodeBounds=false
        while(size/opts.inSampleSize>max*2) opts.inSampleSize*=2
        val raw=stream(p).use { requireNotNull(BitmapFactory.decodeStream(it,null,opts)) }
        val scale=minOf(1f,max.toFloat()/maxOf(raw.width,raw.height))
        val matrix=Matrix().apply {
            postScale(if(e.isFlipped) -scale else scale,scale)
            postRotate(e.rotationDegrees.toFloat())
        }
        val result=Bitmap.createBitmap(raw,0,0,raw.width,raw.height,matrix,true)
        if(result!==raw) raw.recycle()
        return result
    }
    fun sample(p:PhotoItem):PhotoPreFilterUseCase.Sample? = try {
        val e=exif(p)
        val b=decode(p,256,e)
        try {
            require(minOf(b.width,b.height)>=3)
            val pixels=IntArray(b.width*b.height)
            b.getPixels(pixels,0,b.width,0,0,b.width,b.height)
            val date=runCatching { LocalDateTime.parse(e.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL),
                DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss")).toString() }.getOrDefault("")
            PhotoPreFilterUseCase.Sample(pixels,b.width,b.height,date)
        } finally { b.recycle() }
    } catch(e:Exception) { null }

    private val sensitive=Regex("""(?i)(?<!\d)(?:\d{17}[\dX]|1[3-9]\d{9})(?!\d)|[京津沪渝冀豫云辽黑湘皖鲁新苏浙赣鄂桂甘晋蒙陕吉闽贵粤青藏川宁琼使领][A-Z][A-Z0-9]{5,6}""")
    internal suspend fun maskSensitiveRegions(bitmap:Bitmap):Int {
        val image=InputImage.fromBitmap(bitmap,0)
        val boxes=mutableListOf<Rect>()
        FaceDetection.getClient(FaceDetectorOptions.Builder().setMinFaceSize(0.05f).build()).use { detector ->
            detector.process(image).await().forEach { boxes.add(it.boundingBox) }
        }
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build()).use { detector ->
            for(block in detector.process(image).await().textBlocks) {
                if(sensitive.containsMatchIn(block.text.replace(Regex("""[\s-]"""),"")))
                    boxes.add(requireNotNull(block.boundingBox))
            }
        }
        val canvas=Canvas(bitmap)
        val paint=Paint().apply { color=Color.DKGRAY }
        boxes.forEach { it.inset(-8,-8); canvas.drawRect(it,paint) }
        return boxes.size
    }
    suspend operator fun invoke(items:List<PhotoItem>)=withContext(Dispatchers.IO) {
        dir.mkdirs()
        var stripped=0
        var masked=0
        val paths=mutableListOf<File>()
        try {
            val assets=items.map { p ->
                ensureActive()
                val e=exif(p)
                val tags=listOf("GPSLatitude","GPSLatitudeRef","GPSLongitude","GPSLongitudeRef",
                    "GPSAltitude","GPSAltitudeRef","GPSTimeStamp","Make","Model")
                if(tags.any { e.getAttribute(it)!=null }) stripped++
                val raw=decode(p,768,e)
                val b=raw.copy(Bitmap.Config.ARGB_8888,true)
                raw.recycle()
                val f=File(dir,"safe_"+UUID.randomUUID()+".jpg")
                paths+=f
                try {
                    masked+=maskSensitiveRegions(b)
                    f.outputStream().use { check(b.compress(Bitmap.CompressFormat.JPEG,80,it)) }
                    val clean=ExifInterface(f)
                    check(tags.none { clean.getAttribute(it)!=null })
                    p.copy(desensitizedCachePath=f.path,isDesensitized=true)
                } finally { b.recycle() }
            }
            DesensitizeResult(assets,stripped,masked)
        } catch(e:Exception) {
            paths.forEach { it.delete() }
            throw e
        }
    }
}

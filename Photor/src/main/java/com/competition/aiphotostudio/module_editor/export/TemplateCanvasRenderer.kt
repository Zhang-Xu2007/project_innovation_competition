package com.competition.aiphotostudio.module_editor.export

import android.content.Context
import android.graphics.*
import android.net.Uri
import com.competition.aiphotostudio.module_editor.model.*
import kotlin.math.max
import kotlin.math.roundToInt

object TemplateCanvasRenderer {
    fun render(c:Context,photo:Photo,paper:Paper,journal:Boolean,width:Int=1080):Bitmap {
        val style=paper.safe()
        val h=if(journal) 1260 else 1080
        val out=Bitmap.createBitmap(width,width*h/1080,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(out)
        canvas.scale(width/1080f,width/1080f)
        canvas.drawColor(style.color)
        val pad=max(style.inset,if(journal) 42 else 0).toFloat()
        val box=when(style.layout){
            1 -> RectF(pad, max(pad,50f),1080-pad,916f)
            2 -> RectF(max(72f,pad),pad,1080-max(72f,pad),1080-pad)
            3 -> RectF(pad,176f,1080-pad,1080-pad)
            4 -> RectF(pad,236f,1080-pad,844f)
            else -> RectF(pad,pad,1080-pad,1080-pad)
        }
        val brush=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.save()
        canvas.clipPath(Path().apply { addRoundRect(box,style.radius.toFloat(),style.radius.toFloat(),Path.Direction.CW) })
        val color=ColorMatrix()
        when(style.grade){
            1 -> color.setScale(1.14f,1.01f,.84f,1f)
            2 -> color.setScale(.88f,1.04f,1.13f,1f)
            3 -> color.setSaturation(0f)
            4 -> {color.setSaturation(.68f);color.postConcat(ColorMatrix(floatArrayOf(
                .91f,0f,0f,0f,24f, 0f,.9f,0f,0f,16f, 0f,0f,.8f,0f,18f, 0f,0f,0f,1f,0f)))}
            5 -> color.setSaturation(1.45f)
        }
        if(style.grade!=0) canvas.saveLayer(box,Paint().apply {colorFilter=ColorMatrixColorFilter(color)})
        val n=photo.sample
        val resource=n?.let { com.competition.aiphotostudio.module_editor.demo.coastPhotos.getOrNull(it-100) }
        if(n!=null && resource==null) {
            val colors=listOf("#B65C38","#34645D","#CC974A","#60788A","#8B594E","#87916B")
            val base=Color.parseColor(colors[n%colors.size])
            brush.shader=LinearGradient(0f,0f,0f,1080f,0xffffe6bd.toInt(),base,Shader.TileMode.CLAMP)
            canvas.drawRect(box,brush)
            brush.shader=null
            brush.color=0xfffff2cc.toInt()
            canvas.drawCircle(280f+(n*143%520),320f+(n*61%190),104f,brush)
            repeat(3) { j ->
                brush.color=base
                brush.alpha=90+j*55
                val y=500f+j*135
                canvas.drawPath(Path().apply {
                    moveTo(0f,y)
                    cubicTo(330f,y-300+n%3*110,690f,y+380,1080f,y-130)
                    lineTo(1080f,1080f);lineTo(0f,1080f);close()
                },brush)
            }
            brush.color=Color.WHITE
            brush.textSize=46f
            canvas.drawText("西湖   /   "+(n+1).toString().padStart(2,'0'),pad+62,980-pad,brush)
        } else {
            val src=if(resource!=null) ImageDecoder.createSource(c.resources,resource) else ImageDecoder.createSource(c.contentResolver,Uri.parse(photo.uri))
            val image=ImageDecoder.decodeBitmap(src) { d,info,_ ->
                d.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
                val size=info.size
                val factor=minOf(1f,width.toFloat()/minOf(size.width,size.height),4096f/max(size.width,size.height))
                d.setTargetSize(max(1,(size.width*factor).roundToInt()),max(1,(size.height*factor).roundToInt()))
            }
            val factor=minOf(image.width/box.width(),image.height/box.height())
            val w=(factor*box.width()).roundToInt().coerceIn(1,image.width)
            val height=(factor*box.height()).roundToInt().coerceIn(1,image.height)
            val x=(image.width-w)/2
            val y=(image.height-height)/2
            canvas.drawBitmap(image,Rect(x,y,x+w,y+height),box,brush)
            image.recycle()
        }
        if(style.grade!=0) canvas.restore()
        val accent=Paint(Paint.ANTI_ALIAS_FLAG)
        when(style.fx){
            1 -> accent.shader=RadialGradient(540f,540f,700f,intArrayOf(0,0,0x99060910.toInt()),floatArrayOf(0f,.4f,1f),Shader.TileMode.CLAMP)
            2 -> {
                val random=kotlin.random.Random(17)
                val points=FloatArray(32000){random.nextFloat()*1080f}
                accent.strokeWidth=2.4f
                accent.color=0x66ffffff;canvas.drawPoints(points,0,16000,accent)
                accent.color=0x44000000;canvas.drawPoints(points,16000,16000,accent)
            }
            3 -> accent.shader=RadialGradient(60f,740f,620f,0xbaff7026.toInt(),0x00fa6138,Shader.TileMode.CLAMP)
            4 -> accent.shader=LinearGradient(0f,1000f,720f,0f,0x99fff5ed.toInt(),0x15ffffff,Shader.TileMode.CLAMP)
        }
        if(accent.shader!=null) canvas.drawRect(box,accent)
        canvas.restore()
        accent.shader=null; accent.color=style.ink
        when(style.layout){
            1 -> {accent.textSize=42f;canvas.drawText(photo.date.take(10).ifBlank{"A day to remember"},pad+24,1010f,accent)}
            2 -> for(i in 0..18){
                val top=18f+i*56f
                canvas.drawRoundRect(18f,top,50f,top+24f,5f,5f,accent)
                canvas.drawRoundRect(1030f,top,1062f,top+24f,5f,5f,accent)
            }
            3 -> {
                accent.typeface=Typeface.create("serif",Typeface.BOLD)
                accent.textSize=110f;canvas.drawText("Photor",pad+6,130f,accent)
                accent.textSize=28f;accent.textAlign=Paint.Align.RIGHT
                canvas.drawText("PHOTO JOURNAL",1070-pad,124f,accent)
            }
            4 -> {accent.textSize=32f;accent.textAlign=Paint.Align.CENTER;canvas.drawText("P H O T O R    /    C I N E M A",540f,963f,accent)}
        }
        if(journal) {
            brush.color=style.ink
            brush.textSize=44f
            val line=listOf(photo.date,photo.location).filter { it.isNotBlank() }.joinToString("   /   ").ifBlank { "Photor" }
            canvas.drawText(line.take(brush.breakText(line,true,1080-2*pad,null)),pad,1160f,brush)
        }
        return out
    }
}
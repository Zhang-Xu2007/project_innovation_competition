package com.competition.aiphotostudio.module_editor.ui

import android.os.Build
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import coil.compose.AsyncImage
import com.competition.aiphotostudio.editorab.R

internal val ReduceGlass=staticCompositionLocalOf { false }
private class Backdrop(val layer:GraphicsLayer) { var origin by mutableStateOf(Offset.Zero) }
private val CurrentBackdrop=staticCompositionLocalOf<Backdrop?> { null }

// Record just the photograph. Every frosted control samples the same blurred layer in root coordinates.
@Composable internal fun GlassScene(photo:@Composable BoxScope.()->Unit, content:@Composable BoxScope.()->Unit) {
    val blur=Build.VERSION.SDK_INT>=31 && !ReduceGlass.current
    val layer=rememberGraphicsLayer()
    val source=remember(layer){Backdrop(layer)}
    val radius=with(LocalDensity.current){20.dp.toPx()}
    SideEffect { layer.renderEffect=if(blur) BlurEffect(radius,radius,TileMode.Clamp) else null }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.matchParentSize().onGloballyPositioned { source.origin=it.positionInRoot() }.drawWithContent {
            if(blur) layer.record { this@drawWithContent.drawContent() }
            drawContent()
        },content=photo)
        CompositionLocalProvider(CurrentBackdrop provides if(blur) source else null) { content() }
    }
}

@Composable internal fun Modifier.frost(alpha:Float=.86f,shape:Shape=Round):Modifier {
    val source=CurrentBackdrop.current
    var offset by remember { mutableStateOf(Offset.Zero) }
    val strength=when { ReduceGlass.current -> 1f; source==null -> .96f; else -> alpha }
    val base=MaterialTheme.colorScheme.surfaceContainerLow
    val pane=clip(shape)
    val sampled=if(source==null) pane else pane.onGloballyPositioned { offset=it.positionInRoot() }
        .drawBehind {
            val delta=source.origin-offset
            translate(delta.x,delta.y) { drawLayer(source.layer) }
        }
    return sampled.background(base.copy(alpha=strength)).border(1.dp,Color.White.copy(alpha=.85f),shape)
}

@Composable internal fun StudioScene(content:@Composable ()->Unit) {
    val reduced=ReduceGlass.current
    GlassScene(photo={
        if(!reduced) AsyncImage(R.drawable.waves,null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(
            Cream.copy(alpha=.48f),Color(0xffe1f2ff).copy(alpha=.84f),Cream.copy(alpha=.91f)))))
    }) { content() }
}

@Composable internal fun CoverPhoto(res:Int,title:String,caption:String,modifier:Modifier=Modifier) {
    Box(modifier.fillMaxWidth().aspectRatio(1.78f).clip(Round).background(Ink).border(1.dp,Color.White,Round)) {
        AsyncImage(res,null,Modifier.matchParentSize(),contentScale=ContentScale.Crop)
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Brush.verticalGradient(
            listOf(Color.Transparent,Color(0xe4082037)))).padding(start=18.dp,end=18.dp,top=36.dp,bottom=16.dp)) {
            Text(title,color=Color.White,fontSize=24.sp,fontWeight=FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(caption,color=Color.White,fontSize=13.sp)
        }
    }
}

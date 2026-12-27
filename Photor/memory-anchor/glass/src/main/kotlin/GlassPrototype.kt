package com.photor.anchor.sandbox

import com.competition.aiphotostudio.module_editor.ui.GlassScene
import com.competition.aiphotostudio.module_editor.ui.frost
import android.graphics.BitmapFactory
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.competition.aiphotostudio.editorab.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val SHOW_EXAMPLES = true

private val panel = RoundedCornerShape(18.dp)
internal val palette = lightColorScheme(
    primary = Color(0xff005bc4), onPrimary = Color.White,
    primaryContainer = Color(0xffd5e6ff), onPrimaryContainer = Color(0xff00356f),
    secondary = Color(0xff295886), onSecondary = Color.White,
    secondaryContainer = Color(0xffdeeeff), onSecondaryContainer = Color(0xff00478d),
    tertiary = Color(0xff006778), onTertiary = Color.White,
    tertiaryContainer = Color(0xffbdeeff), onTertiaryContainer = Color(0xff004552),
    background = Color(0xfff7fbff), onBackground = Color(0xff03090e),
    surfaceTint = Color(0xff005bc4), surfaceVariant = Color(0xffe0ecf6),
    surfaceBright = Color.White, surfaceDim = Color(0xffd1e0ec),
    surfaceContainerLowest = Color.White, surfaceContainer = Color(0xffeaf5ff),
    surfaceContainerHighest = Color(0xffcbdef0),
    outline = Color(0xff5f7589), outlineVariant = Color(0xffb9cede),
    inverseSurface = Color(0xff183650), inverseOnSurface = Color(0xffeff7ff),
    inversePrimary = Color(0xffa8ceff),
    surface = Color.White, onSurface = Color(0xff03090e),
    surfaceContainerLow = Color(0xfffaffff), surfaceContainerHigh = Color(0xffd8eaff),
    onSurfaceVariant = Color(0xff405066), scrim = Color(0xff082037)
)

private val LocalOpaque = staticCompositionLocalOf { false }
private val LocalArchive = staticCompositionLocalOf<()->Unit> { {} }
private val LocalProject = staticCompositionLocalOf<(com.photor.anchor.contract.MemoryAnchorPackage)->Unit> { {} }

@Composable
private fun Modifier.glass(textured:Boolean=false,pill:Boolean=false,overRocks:Boolean=false):Modifier {
    val shape=if(pill) RoundedCornerShape(50) else panel
    val alpha=when {
        LocalOpaque.current -> 1f
        overRocks -> .88f
        textured -> .82f
        else -> .76f
    }
    return frost(alpha,shape)
}

private data class Photos(val coast: BitmapPainter, val waves: BitmapPainter,
                          val table: BitmapPainter, val city: BitmapPainter,
                          val beach: BitmapPainter, val dusk: BitmapPainter)

@Composable
fun GlassPrototype(model: MemoryModel, onArchive:()->Unit, onProject:(com.photor.anchor.contract.MemoryAnchorPackage)->Unit) {
    var detail by rememberSaveable { mutableStateOf(false) }
    val opaque = model.opaque
    val resources = LocalContext.current.resources
    val photos by produceState<Photos?>(null, resources) {
        value = withContext(Dispatchers.IO) {
            fun load(id: Int, sample: Int = 1): BitmapPainter {
                val options = BitmapFactory.Options().apply { inSampleSize = sample }
                return BitmapPainter(BitmapFactory.decodeResource(resources, id, options).asImageBitmap())
            }
            Photos(load(R.drawable.coast), load(R.drawable.waves), load(R.drawable.table, 2), load(R.drawable.city),
                load(R.drawable.beach, 2), load(R.drawable.dusk, 2))
        }
    }
    MaterialTheme(colorScheme = palette) {
        val colors = MaterialTheme.colorScheme
        CompositionLocalProvider(LocalArchive provides onArchive, LocalProject provides onProject, LocalOpaque provides opaque, LocalContentColor provides colors.onSurface) {
            val images = photos
            if (images == null || (model.entries == null && model.error == null)) {
                Box(Modifier.fillMaxSize().background(colors.surfaceContainerHigh), Alignment.Center) {
                    CircularProgressIndicator(color = colors.primary, trackColor = colors.surfaceContainerLowest)
                }
            } else {
                Screens(images, model, detail) { detail = it }
            }
        }
    }
}

@Composable
private fun Screens(images: Photos, model: MemoryModel?, sampleDetail: Boolean, navigate: (Boolean) -> Unit) {
    val archive = LocalArchive.current
    val project = LocalProject.current
    val scroll = rememberScrollState()
    val entries = model?.entries.orEmpty()
    val samples = entries.isEmpty() && SHOW_EXAMPLES
    val current = entries.find { it.id == model?.selected }
    val detail = current != null || (samples && sampleDetail)
    var dialog by rememberSaveable { mutableStateOf<String?>(null) }
    val back = { model?.selected = null; navigate(false) }
    BackHandler(detail) { back() }
    val action: (String) -> Unit = { name ->
        if (model?.busy != true) { if(name=="历史记忆") archive() else dialog = name }
    }
    val background = cover(current, images.coast)
    GlassScene(photo={
        val photo = Modifier.fillMaxSize()
        Box(photo) {
            if (detail) {
                // A portrait crop already fills the height. Anchor the zoom at the bottom to trim sky.
                if (background == null) Loading(photo) else Image(background, "记忆封面", if (current != null && !current.demo) photo else photo.graphicsLayer {
                    transformOrigin = TransformOrigin(.75f, 1f)
                    scaleX = 1.18f
                    scaleY = 1.18f
                }, contentScale = ContentScale.Crop)
            } else {
                Image(images.waves, null, photo, contentScale = ContentScale.Crop)
            }
        }
    }) {
        Scaffold(
            modifier = Modifier.padding(horizontal = 12.dp),
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0,0,0,0),
            topBar = { Header(detail, back, action) },
            bottomBar = {
                if (current != null && model != null) Column {
                    if(current.phase==null && !current.demo) Button(
                        { model.createProject(current,project) },Modifier.fillMaxWidth(),enabled=!model.busy
                    ){ Text("用这些照片创作图文") }
                    Actions(current, { action("编辑") }) { model.advance(current) }
                }
                else if(!detail) Navigation(action) else Button({action("创建记忆")}, Modifier.fillMaxWidth().padding(vertical=8.dp)){Text("创建记忆")}
            }
        ) { padding ->
            val content = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)
            if (detail) Detail(content, current)
            else Home(content, images, scroll, entries, { item ->
                if (item == null) navigate(true) else model?.selected = item.id
            }, action)
        }
        if (model != null) {
            MemoryControls(model, current, dialog) { dialog = null }
            if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun Loading(modifier: Modifier) {
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh), Alignment.Center) {
        CircularProgressIndicator()
    }
}

@Composable
private fun Header(detail: Boolean, back: () -> Unit, onAction: (String) -> Unit) {
    Row(Modifier.padding(vertical = 8.dp).fillMaxWidth().glass().padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (detail) IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
        Text("记忆锚点", Modifier.weight(1f).padding(start = 10.dp),
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        if (!detail) {
            IconButton({ onAction("搜索") }) { Icon(Icons.Default.Search, "搜索") }
            IconButton({ onAction("设置") }) { Icon(Icons.Default.Settings, "设置") }
        }
    }
}

@Composable
private fun Home(modifier: Modifier, images: Photos, scroll: ScrollState,
                 entries: List<Entry>, open: (Entry?) -> Unit, onAction: (String) -> Unit) {
    val saved = entries.filter { it.phase == null }
    val first = saved.firstOrNull() ?: entries.firstOrNull()
    val samples = entries.isEmpty() && SHOW_EXAMPLES
    val colors = MaterialTheme.colorScheme
    Column(modifier.verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (first == null) Surface(shape = panel) {
            Text(if (samples) "暂无记忆 · 以下为示例" else "暂无记忆，点击下方创建记忆", Modifier.padding(16.dp))
        }
        if (first != null || samples) {
            val fade = 56.dp
            val titleScrim = Brush.verticalGradient(
                listOf(Color.Transparent, colors.scrim.copy(alpha = .69f)),
                endY = with(LocalDensity.current) { fade.toPx() }
            )
            Box(Modifier.fillMaxWidth().clip(panel).border(1.dp, colors.surface, panel)
                .background(colors.scrim).clickable(role = Role.Button) { open(first) }) {
                val image = cover(first, images.coast)
                val frame = Modifier.fillMaxWidth().aspectRatio(1.5f)
                if (image == null) Loading(frame) else Image(image, "记忆封面", frame, contentScale = ContentScale.Crop)
                Column(Modifier.align(Alignment.BottomStart).fillMaxWidth()
                    .background(titleScrim).padding(start = 16.dp, end = 16.dp, top = fade, bottom = 14.dp)) {
                    Title(colors.onPrimary, colors.onPrimary, first)
                }
            }
        }
        Row(Modifier.fillMaxWidth().glass(textured = true, pill = true)
            .clickable(role = Role.Button) { onAction("草稿") }
            .padding(horizontal = 18.dp).heightIn(min = 54.dp), Arrangement.spacedBy(12.dp),
            Alignment.CenterVertically) {
            Icon(Icons.AutoMirrored.Filled.List, null)
            Text("未保存的草稿", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            Text((entries.size - saved.size).toString(), style = MaterialTheme.typography.titleMedium)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
        }
        if (samples) {
            Surface(shape = panel) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("示例照片", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Recent(images.table, "海边小聚", "2025.06.18", Alignment.BottomCenter)
                        Recent(images.city, "维港夜色", "2025.05.03")
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Recent(images.beach, "树荫下的白沙", "2025.04.26")
                        Recent(images.dusk, "等日落", "2025.04.12")
                    }
                }
            }
        } else if (saved.size > 1) {
            Surface(shape = panel) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("最近记忆", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    saved.drop(1).take(4).chunked(2).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { item ->
                                Recent(cover(item, images.coast, 480), item.title, item.date) { open(item) }
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                    TextButton({ onAction("我的") }) { Text("查看全部记忆") }
                }
            }
        }
    }
}

@Composable
private fun RowScope.Recent(photo: BitmapPainter?, name: String, date: String,
                            anchor: Alignment = Alignment.Center, open: (() -> Unit)? = null) {
    val modifier = Modifier.weight(1f)
    Column(if (open == null) modifier else modifier.clickable(role = Role.Button, onClick = open),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val frame = Modifier.fillMaxWidth().aspectRatio(1.42f).clip(RoundedCornerShape(10.dp))
        if (photo == null) Loading(frame) else Image(photo, null, frame, alignment = anchor, contentScale = ContentScale.Crop)
        Text(name, style = MaterialTheme.typography.titleMedium)
        Text(date, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Detail(modifier: Modifier, item: Entry?) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Bottom) {
        Column(Modifier.fillMaxWidth().glass(textured = true, overRocks = true).padding(18.dp)) {
            Title(colors.onSurface, colors.onSurface, item)
        }
        Surface(shape = panel, modifier = Modifier.padding(top = 12.dp).fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(shape = RoundedCornerShape(50), color = colors.surfaceContainerHigh) {
                    Text(when {
                        item == null -> "示例故事"
                        item.phase is com.photor.anchor.core.DraftPhase.Confirmed -> "已确认，尚未保存"
                        item.phase != null -> "未确认草稿"
                        else -> "已保存到本机"
                    }, Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        color = colors.primary, style = MaterialTheme.typography.labelLarge)
                }
                HorizontalDivider(color = colors.outlineVariant)
                if (item != null) {
                    Text(item.body.ifBlank { if(item.phase==null) "暂无正文，可点编辑补充。" else "点击生成示例文案，或手动编辑标题和正文。" })
                    if (item.tags.isNotEmpty()) Text(item.tags.joinToString("、"), color = colors.primary)
                } else Text("我们沿着防波堤走到红顶灯塔脚下。风把你说的话吹散了，我凑过去听，正好一个浪头扑上来，两双鞋都湿透了。回程时我们把鞋带系在一起，拎着鞋赤脚走。傍晚翻看照片，才发现那张拍歪的海平线里，还留着你笑弯了的影子。",
                    style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

@Composable
private fun Title(ink: Color, icon: Color, item: Entry?) {
    Text(item?.title?.ifBlank { "待生成文案" } ?: "风从海上来", color = ink, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
    Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Icon(Icons.Default.DateRange, null, Modifier.size(18.dp), tint = icon)
        Text(item?.date ?: "2025.06.21", color = ink, style = MaterialTheme.typography.bodyMedium)
        VerticalDivider(Modifier.height(16.dp), color = ink.copy(alpha = .7f))
        Icon(if (item == null) Icons.Default.LocationOn else Icons.AutoMirrored.Filled.List, null, Modifier.size(18.dp), tint = icon)
        Text(item?.label ?: "波尔图海岸", color = ink, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Navigation(onAction: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical=6.dp).frost(.82f).padding(6.dp),
        verticalAlignment=Alignment.CenterVertically) {
        TextButton({onAction("历史记忆")},Modifier.weight(1f),contentPadding=PaddingValues(0.dp)) { Text("历史记忆") }
        Button({onAction("创建记忆")},Modifier.weight(1.46f),contentPadding=PaddingValues(4.dp)){
            Icon(Icons.Default.Add,null,Modifier.size(18.dp))
            Text("创建记忆")
        }
        TextButton({onAction("我的")},Modifier.weight(1f),contentPadding=PaddingValues(0.dp)) { Text("已保存") }
    }
}

@Composable
private fun Actions(item: Entry, edit: () -> Unit, advance: () -> Unit) {
    Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        FilledTonalButton(edit, Modifier.weight(1f).heightIn(min = 48.dp)) {
            Icon(Icons.Default.Edit, null)
            Spacer(Modifier.width(6.dp))
            Text("编辑")
        }
        Button(advance, Modifier.weight(1f).heightIn(min = 48.dp)) {
            if (item.phase == null) {
                Icon(painterResource(R.drawable.ic_export), null)
                Spacer(Modifier.width(6.dp))
            }
            Text(item.action)
        }
    }
}

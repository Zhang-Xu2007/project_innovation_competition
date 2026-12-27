package com.photor.anchor.sandbox

import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.util.LruCache
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val cache = object : LruCache<String, android.graphics.Bitmap>(24 * 1024 * 1024) {
    override fun sizeOf(key: String, value: android.graphics.Bitmap) = value.byteCount
}

@Composable
internal fun cover(entry: Entry?, fallback: BitmapPainter, size: Int = 1440): BitmapPainter? {
    if (entry == null || entry.demo) return fallback
    val id = entry.cover ?: return null
    val file = LocalContext.current.filesDir.resolve("photos/$id")
    val key = "$id-$size"
    return key(key) {
        val photo by produceState(cache.get(key)?.asImageBitmap()) {
            value = withContext(Dispatchers.IO) {
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, options)
                options.inJustDecodeBounds = false
                while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize.coerceAtLeast(1) > size * 1.5) {
                    options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
                }
                val bitmap = BitmapFactory.decodeFile(file.path, options) ?: return@withContext null
                val exif = runCatching { ExifInterface(file) }.getOrNull()
                val matrix = Matrix().apply {
                    if (exif?.isFlipped == true) postScale(-1f, 1f)
                    postRotate(exif?.rotationDegrees?.toFloat() ?: 0f)
                }
                android.graphics.Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
                    .also { cache.put(key, it) }.asImageBitmap()
            }
        }
        remember(photo) { photo?.let { BitmapPainter(it) } }
    }
}

@Composable
internal fun MemoryControls(model: MemoryModel, current: Entry?, dialog: String?, close: () -> Unit) {
    val picker = rememberLauncherForActivityResult(PickMultipleVisualMedia()) {
        if (it.isNotEmpty()) model.create(it)
    }
    val writer = rememberLauncherForActivityResult(CreateDocument("application/json")) { uri ->
        if (uri != null) model.writeExport(uri)
    }
    val entries = model.entries.orEmpty()
    val preview = model.exported
    val failure = model.error
    when {
        failure != null -> AlertDialog({ model.error = null }, text = { Text(failure) },
            confirmButton = { TextButton({ model.error = null; model.refresh() }) { Text("刷新") } })
        preview != null -> AlertDialog({ model.exported = null }, title = { Text("导出预览") },
            text = { Text(preview, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { TextButton({ writer.launch("memory.json") }) { Text("保存 JSON") } },
            dismissButton = { TextButton({ model.exported = null }) { Text("关闭") } })
        dialog == "创建记忆" -> AlertDialog(close, title = { Text(dialog) },
            text = {
                Column {
                    Text("照片仅保存在本机。AI 文案为离线模拟，未分析照片。")
                    Button({
                        close()
                        picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
                    }, Modifier.fillMaxWidth().padding(top = 16.dp)) { Text("从相册选择照片") }
                    if (entries.isEmpty() && SHOW_EXAMPLES) {
                        TextButton({ close(); model.create(emptyList()) }) { Text("用样例照片生成草稿") }
                    }
                }
            }, confirmButton = { TextButton(close) { Text("取消") } })
        dialog == "编辑" && current != null -> {
            val source=entries.firstOrNull { it.target==current.id } ?: current
            var title by rememberSaveable(source.id) { mutableStateOf(source.title) }
            var body by rememberSaveable(source.id) { mutableStateOf(source.body) }
            AlertDialog(close, title = { Text("编辑记忆") },
                text = { Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
                    if(source!=current) Text("继续编辑上次的草稿")
                    OutlinedTextField(title,{title=it},singleLine=true,label={Text("标题")})
                    OutlinedTextField(body,{body=it},minLines=3,maxLines=6,label={Text("正文")})
                } },
                confirmButton = { TextButton({ close(); model.edit(current, title,body) },
                    enabled = title.isNotBlank()) { Text("应用到草稿") } },
                dismissButton = { TextButton(close) { Text("取消") } })
        }
        dialog == "设置" -> AlertDialog(close, title = { Text("显示") },
            text = { Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("减少透明效果", Modifier.weight(1f))
                Switch(model.opaque, { model.reduceTransparency(it) })
            } }, confirmButton = { TextButton(close) { Text("完成") } })
        dialog != null -> {
            var query by rememberSaveable { mutableStateOf("") }
            val list = entries.filter {
                when (dialog) {
                    "草稿" -> it.phase != null
                    "我的" -> it.phase == null
                    else -> it.title.contains(query, true) || it.body.contains(query, true)
                }
            }
            AlertDialog(close, title = { Text(if (dialog == "我的") "已保存列表" else dialog) },
                text = {
                    Column(Modifier.imePadding()) {
                        if (dialog == "搜索") OutlinedTextField(query, { query = it },
                            singleLine = true, label = { Text("标题或正文") })
                        if (list.isEmpty()) Text("暂无记录", Modifier.padding(vertical = 16.dp))
                        LazyColumn {
                            items(list, key = { it.id }) { item ->
                                Text(item.title.ifBlank { "待生成文案" } + " · " + item.label + "\n" +
                                    item.date + "  " + item.body, Modifier.fillMaxWidth().clickable {
                                        close()
                                        model.selected = item.id
                                    }.padding(vertical = 14.dp))
                                HorizontalDivider()
                            }
                        }
                    }
                }, confirmButton = { TextButton(close) { Text("关闭") } })
        }
    }
}

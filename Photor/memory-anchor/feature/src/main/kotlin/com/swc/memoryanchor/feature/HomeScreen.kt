package com.swc.memoryanchor.feature

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.swc.memoryanchor.contract.AnchorPackageType
import com.swc.memoryanchor.contract.DataOriginTag
import com.swc.memoryanchor.core.TripPhase

/**
 * 记忆主页（§五-1）：主题卡流横向滑动 + 待收尾轻提示条 + 事件时间轴 +
 * 导入口/手动建事件/偏好设置入口 + 本地注释开关首次确认。
 */
@Composable
fun HomeScreen(
    onLegacy:()->Unit,
    viewModel: HomeViewModel,
    onOpenAnchor: (anchorId: String, type: AnchorPackageType) -> Unit,
    onOpenPreferences: () -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(viewModel) {
        viewModel.created.collect { onOpenAnchor(it,AnchorPackageType.EVENT_RECAP) }
    }
    var showManualDialog by remember { mutableStateOf(false) }

    var confirmDemo by remember { mutableStateOf(false) }
    if(confirmDemo) AlertDialog(onDismissRequest={confirmDemo=false},title={Text("体验天津之行")},text={
        Text("将生成本地样例照片，并开启本地示例注释。照片不会上传。可在偏好设置关闭注释。")
    },confirmButton={TextButton({confirmDemo=false;viewModel.loadExample()}){Text("开启并体验")}},
      dismissButton={TextButton({confirmDemo=false}){Text("取消")}})
    val context=androidx.compose.ui.platform.LocalContext.current
    var preview by remember { mutableStateOf(listOf<String>()) }
    var scanning by remember { mutableStateOf(false) }
    val scanPermissions=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { status ->
        if(status.values.any { it }) scanning=true
        else android.widget.Toast.makeText(context,"未授权相册扫描，可使用导入照片",android.widget.Toast.LENGTH_SHORT).show()
    }
    val pickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(maxItems = 20)
    ) { uris ->
        if (uris.isNotEmpty()) {
            uris.forEach { runCatching { context.contentResolver.takePersistableUriPermission(it,android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
            preview=uris.map { it.toString() }
            viewModel.onAction(MemoryHomeAction.ImportPickerUris(preview))
        }
    }

    if(scanning) AlbumBrowser({scanning=false}) { list -> scanning=false;preview=list;viewModel.onAction(MemoryHomeAction.ImportPickerUris(list)) }
    Scaffold(
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    pickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                }
            ) { Text("导入照片") }
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text("Photor · 记忆",Modifier.weight(1f),style=MaterialTheme.typography.headlineSmall)
                    TextButton(onLegacy){Text("手动记忆")}
                }
            }
            item {
                Text("本机整理照片 · 注释和回顾使用示例服务，不上传照片。",style=MaterialTheme.typography.bodySmall)
                if(!state.demoFixtureMode) TextButton({confirmDemo=true},enabled=!state.isLoading){Text("体验天津之行")}
            }
            if(state.isLoading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { pickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Text(if(state.lastImportedPhotoIds.isEmpty()) "选照片" else "重新选取") }
                    OutlinedButton(onClick = {
                        scanPermissions.launch(when {
                            android.os.Build.VERSION.SDK_INT>=34 -> arrayOf("android.permission.READ_MEDIA_IMAGES","android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
                            android.os.Build.VERSION.SDK_INT>=33 -> arrayOf("android.permission.READ_MEDIA_IMAGES")
                            else -> arrayOf("android.permission.READ_EXTERNAL_STORAGE")
                        })
                    }) {
                        Text("扫描相册")
                    }
                    OutlinedButton(onClick = {
                        viewModel.onAction(MemoryHomeAction.OpenPreferences)
                        onOpenPreferences()
                    }) { Text("偏好设置") }
                }
            }

            // ── 演示徽标（DataOriginTag.DEMO_FIXTURE 时顶栏明确显示）──
            if (state.dataOrigin == DataOriginTag.DEMO_FIXTURE) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            "示例注释 · 当前使用本地预设内容",
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                }
            }

            if(state.lastImportedPhotoIds.isNotEmpty() && !state.isLoading) item {
                if(preview.isNotEmpty()) LazyRow(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    items(preview){ AsyncImage(it,"已选照片",Modifier.size(62.dp),contentScale=ContentScale.Crop) }
                }
                Button({showManualDialog=true},Modifier.fillMaxWidth()){ Text("用这 ${state.lastImportedPhotoIds.size} 张照片创建事件") }
            }
            // ── 形态一：记忆推荐卡流（横向滑动 + 手动刷新）──
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("记忆推荐", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { viewModel.onAction(MemoryHomeAction.RefreshThemes) }) {
                        Text("刷新")
                    }
                }
                if (state.themeCards.isEmpty()) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "暂无主题推荐 —— 导入照片并开启本地注释后，点「刷新」生成",
                            modifier = Modifier.padding(16.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(state.themeCards, key = { it.id }) { card ->
                            ThemeCardItem(card = card) {
                                viewModel.onAction(
                                    MemoryHomeAction.OpenAnchor(card.id, AnchorPackageType.THEME_CARD)
                                )
                                onOpenAnchor(card.id, AnchorPackageType.THEME_CARD)
                            }
                        }
                    }
                }
            }

            // ── 待收尾事件轻提示条：「生成回顾 / 还在继续」──
            items(state.pendingFinishEvents, key = { "pending-" + it.id }) { event ->
                PendingFinishBanner(
                    event = event,
                    busy = event.id in state.busyEventIds,
                    onGenerate = {
                        viewModel.onAction(MemoryHomeAction.DecidePendingTrip(event.id, generate = true))
                    },
                    onContinue = {
                        viewModel.onAction(MemoryHomeAction.DecidePendingTrip(event.id, generate = false))
                    },
                    onClick = { onOpenAnchor(event.id, AnchorPackageType.EVENT_RECAP) }
                )
            }

            // ── 进行中的行程 ──
            if (state.inProgressEvents.isNotEmpty()) {
                item { Text("进行中", style = MaterialTheme.typography.titleSmall) }
                items(state.inProgressEvents, key = { "prog-" + it.id }) { event ->
                    EventRow(event = event) { onOpenAnchor(event.id, AnchorPackageType.EVENT_RECAP) }
                }
            }

            // ── 主体：已生成的事件回顾时间轴卡片列表 ──
            item {
                Text("事件回顾", style = MaterialTheme.typography.titleMedium)
                if (state.completedEvents.isEmpty()) {
                    Text(
                        "还没有成稿的回忆 —— 行程结束后这里会出现你的第一篇",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
            items(state.completedEvents, key = { "done-" + it.id }) { event ->
                EventRow(event = event) { onOpenAnchor(event.id, AnchorPackageType.EVENT_RECAP) }
            }

            // ── 本地注释开关（首次确认对话框）──
            item {
                CloudConsentRow(
                    granted = state.cloudConsentGranted,
                    onToggle = { viewModel.onAction(MemoryHomeAction.SetCloudConsent(it)) }
                )
            }

            if (state.errorMessage != null) {
                item {
                    Text(
                        state.errorMessage!!,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            if (state.isLoading) {
                item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
            }
            item { Spacer(Modifier.height(72.dp)) }
        }
    }

    if (state.consentPromptVisible && !state.cloudConsentGranted) {
        AlertDialog(
            onDismissRequest = { viewModel.onAction(MemoryHomeAction.SetCloudConsent(false)) },
            title = { Text("开启本地示例注释？") },
            text = {
                Text("记忆模块使用本地示例服务生成注释，不发送照片。关闭后仍能浏览记忆。")
            },
            confirmButton = {
                TextButton(onClick = { viewModel.onAction(MemoryHomeAction.SetCloudConsent(true)) }) {
                    Text("开启本地注释")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.onAction(MemoryHomeAction.SetCloudConsent(false)) }) {
                    Text("暂不开启")
                }
            }
        )
    }

    if (showManualDialog && state.lastImportedPhotoIds.isNotEmpty()) {
        ManualCreateDialog(
            lastImported = state.lastImportedPhotoIds,
            onDismiss = { showManualDialog = false },
            onConfirm = { ids, title ->
                viewModel.onAction(MemoryHomeAction.ManualCreateEvent(ids, title))
                showManualDialog = false
            }
        )
    }
}

@Composable
private fun ThemeCardItem(card: ThemeCardUi, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.width(220.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
    ) {
        Column {
            if (card.coverUri != null) {
                AsyncImage(
                    model = card.coverUri,
                    contentDescription = card.title,
                    modifier = Modifier.fillMaxWidth().height(110.dp),
                    contentScale = ContentScale.Crop
                )
            }
            Column(modifier = Modifier.padding(10.dp)) {
                Text(
                    card.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    card.actualTimeSpanLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "${card.count} 张 · ${card.generationReason}${if (card.isColdStartFallback) " · 冷启动" else ""}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun PendingFinishBanner(
    event: EventSummaryUi,
    busy: Boolean,
    onGenerate: () -> Unit,
    onContinue: () -> Unit,
    onClick: () -> Unit
) {
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                "检测到「${event.title}」可能已结束（${event.cityLabel} · ${event.photoCount} 张）",
                style = MaterialTheme.typography.bodyMedium
            )
            Row(
                modifier = Modifier.padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(onClick = onGenerate, enabled = !busy) {
                    if (busy) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text("生成回顾")
                }
                OutlinedButton(onClick = onContinue, enabled = !busy) { Text("还在继续") }
            }
        }
    }
}

@Composable
private fun EventRow(event: EventSummaryUi, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    event.title,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (event.isGenerating) {
                    AssistChip(onClick = {}, label = { Text("生成中…") })
                }
            }
            Text(
                "${event.spanLabel} · ${event.cityLabel} · ${event.photoCount} 张照片",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                when (event.phase) {
                    TripPhase.IN_PROGRESS -> "行程进行中"
                    TripPhase.PENDING_FINISH -> "待收尾"
                    TripPhase.COMPLETED -> "已成稿"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.tertiary
            )
        }
    }
}

@Composable
private fun CloudConsentRow(granted: Boolean, onToggle: (Boolean) -> Unit) {
    var confirmFirstEnable by remember { mutableStateOf(false) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("本地示例注释", style = MaterialTheme.typography.titleSmall)
                Text(
                    if (granted) "已开启 —— 使用本地示例生成注释" else "未开启 —— AI 注释暂停生成",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            androidx.compose.material3.Switch(
                checked = granted,
                onCheckedChange = { want ->
                    if (want && !granted) confirmFirstEnable = true else onToggle(false)
                }
            )
        }
    }
    if (confirmFirstEnable) {
        AlertDialog(
            onDismissRequest = { confirmFirstEnable = false },
            title = { Text("首次开启本地注释") },
            text = { Text("允许本地示例服务生成注释和行程回顾？可随时关闭。") },
            confirmButton = {
                TextButton(onClick = { onToggle(true); confirmFirstEnable = false }) { Text("确认开启") }
            },
            dismissButton = {
                TextButton(onClick = { confirmFirstEnable = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun ManualCreateDialog(
    lastImported: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (Set<String>, String?) -> Unit
) {

    var title by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建事件回顾") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("事件标题（可空）") },
                    singleLine = true
                )
                Text("已选择最近导入的 ${lastImported.size} 张照片。重复素材自动合并。")
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val ids = lastImported.toSet()
                if (ids.isNotEmpty()) onConfirm(ids, title.ifBlank { null })
            }) { Text("创建事件") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

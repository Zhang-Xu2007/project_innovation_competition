package com.swc.memoryanchor.feature

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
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
import com.swc.memoryanchor.contract.AnchorPhoto
import com.swc.memoryanchor.contract.DaySlot
import com.swc.memoryanchor.contract.MemoryAnchorPackage
import com.swc.memoryanchor.contract.RecapChapter
import com.swc.memoryanchor.contract.RecapPerspective
import com.swc.memoryanchor.contract.UserRevision
import com.swc.memoryanchor.core.TripPhase

/**
 * 事件回顾页（§五-3）：封面标题统计 + 三 Tab（时间线 Vlog / 足迹地图 / 亮点汇总）+
 * AI 见闻角标、编辑/切视角/导出预览。
 */
@Composable
fun EventRecapScreen(
    onCreateProject:(String,String,List<com.swc.memoryanchor.contract.AnchorPhoto>)->Unit,
    viewModel: EventRecapViewModel,
    mapSlot: MapRendererSlot,
    onOpenPhotoDetail: (photoId: String, anchorId: String?) -> Unit,
    onExport: (MemoryAnchorPackage) -> Unit,
    onBack: () -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var editingChapter by remember { mutableStateOf<RecapChapter?>(null) }
    var editText by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize()) {
        // ── 顶部：封面、标题、日期、城市与统计标签 ──
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
            TextButton(onClick = onBack) { Text("‹ 返回") }
            Spacer(Modifier.weight(1f))
            if (state.isGenerating) {
                AssistChip(onClick = {}, label = { Text("成稿生成中…") })
            }
        }

        if(state.photosById.isNotEmpty()) {
            androidx.compose.material3.Button({onCreateProject(state.eventId,state.title,state.photosById.values.sortedBy { it.takenAtEpochMs })},Modifier.fillMaxWidth()) {Text("用行程照片创作")}
        }
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                RecapHeader(state)
            }

            item {
                // ── 操作行：切视角 / 导出预览 ──
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PerspectiveSwitcher(
                        current = state.perspective,
                        onSwitch = { viewModel.onAction(EventRecapAction.SwitchPerspective(it)) }
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 4.dp)
                ) {
                    OutlinedButton(onClick = {
                        viewModel.onAction(EventRecapAction.RequestExportPreview)
                    }) { Text("导出数据包预览") }
                }
            }

            item {
                // ── Tab 行 ──
                val tabs = listOf(
                    EventRecapTab.TIMELINE to "时间线",
                    EventRecapTab.MAP to "足迹地图",
                    EventRecapTab.HIGHLIGHTS to "亮点汇总"
                )
                TabRow(selectedTabIndex = tabs.indexOfFirst { it.first == state.activeTab }.coerceAtLeast(0)) {
                    tabs.forEachIndexed { _, (tab, label) ->
                        Tab(
                            selected = state.activeTab == tab,
                            onClick = { viewModel.onAction(EventRecapAction.SwitchTab(tab)) },
                            text = { Text(label) }
                        )
                    }
                }
            }

            when (state.activeTab) {
                EventRecapTab.TIMELINE -> {
                    if (state.chapters.isEmpty()) {
                        item {
                            Text(
                                if (state.isGenerating) "正在编排时间线，稍候片刻…"
                                else "成稿尚未完成 —— 生成完成后这里会展开图文叙事",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(vertical = 12.dp)
                            )
                        }
                    }
                    items(state.chapters, key = { it.chapterId }) { chapter ->
                        TimelineChapterCard(
                            chapter = chapter,
                            photosById = state.photosById,
                            userEdits = state.userEdits,
                            sectionKeyOf = { viewModel.sectionTargetKey(chapter.localDay, chapter.daySlot.name) },
                            onEdit = {
                                editingChapter = chapter
                                editText = currentProse(chapter, state.userEdits,
                                    viewModel.sectionTargetKey(chapter.localDay, chapter.daySlot.name))
                            },
                            onRewrite = { viewModel.onAction(EventRecapAction.RewriteSection(chapter.chapterId)) },
                            onOpenPhoto = { pid ->
                                onOpenPhotoDetail(pid, state.eventId)
                            }
                        )
                    }
                }

                EventRecapTab.MAP -> {
                    item {
                        Box(modifier = Modifier.fillMaxWidth().height(380.dp)) {
                            mapSlot.Render(
                                stops = state.trailStops,
                                selectedStopId = state.selectedStopId,
                                onSelectStop = { sid ->
                                    viewModel.onAction(
                                        EventRecapAction.PickStop(if (state.selectedStopId == sid) null else sid)
                                    )
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        val selected = state.trailStops.firstOrNull { it.stopId == state.selectedStopId }
                        if (selected != null) {
                            Card(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text("${selected.sequenceNumber + 1} · ${selected.title}",
                                        style = MaterialTheme.typography.titleSmall)
                                    Text(selected.timeLabel.ifBlank { "拍摄时间未知" },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    LazyRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.padding(top = 6.dp)
                                    ) {
                                        items(selected.photoIds) { pid ->
                                            val uri = state.photosById[pid]?.uri
                                            if (uri != null) {
                                                AsyncImage(
                                                    model = uri,
                                                    contentDescription = null,
                                                    modifier = Modifier
                                                        .size(72.dp)
                                                        .padding(1.dp),
                                                    contentScale = ContentScale.Crop
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        // 未定位瞬间折叠区
                        if (state.unlocatedPhotos.isNotEmpty()) {
                            var expanded by remember { mutableStateOf(false) }
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    TextButton(onClick = { expanded = !expanded }) {
                                        Text("未定位瞬间（${state.unlocatedPhotos.size} 张）${if (expanded) "▲" else "▼"}")
                                    }
                                    if (expanded) {
                                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            items(state.unlocatedPhotos, key = { it.photoId }) { photo ->
                                                AsyncImage(
                                                    model = photo.uri,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(72.dp),
                                                    contentScale = ContentScale.Crop
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                EventRecapTab.HIGHLIGHTS -> {
                    if (state.highlights.isEmpty()) {
                        item {
                            Text(
                                "暂无亮点 —— AI 注释完成后自动归类",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(vertical = 12.dp)
                            )
                        }
                    }
                    state.highlights.forEach { (category, items2) ->
                        item(key = "hl-$category") {
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(category, style = MaterialTheme.typography.titleSmall)
                                    Column(modifier = Modifier.padding(top = 6.dp)) {
                                        items2.forEach { entry ->
                                            Text("· $entry", style = MaterialTheme.typography.bodyMedium)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (state.errorMessage != null) {
                item {
                    Text(state.errorMessage!!, color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            item { Spacer(Modifier.height(32.dp)) }
        }
    }

    // ── 编辑弹窗：改写章节散文（最简输入框）──
    editingChapter?.let { chapter ->
        AlertDialog(
            onDismissRequest = { editingChapter = null },
            title = { Text("编辑「${chapter.heading}」") },
            text = {
                OutlinedTextField(
                    value = editText,
                    onValueChange = { editText = it },
                    modifier = Modifier.fillMaxWidth().height(140.dp),
                    label = { Text("散文文案") }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.onAction(
                        EventRecapAction.ApplyEdit(
                            UserRevision(
                                targetKey = viewModel.sectionTargetKey(chapter.localDay, chapter.daySlot.name),
                                field = "prose",
                                finalValue = editText,
                                hidden = false
                            )
                        )
                    )
                    editingChapter = null
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { editingChapter = null }) { Text("取消") }
            }
        )
    }

    // ── 导出预览弹窗：MemoryAnchorPackage JSON 片段 ──
    if (state.exportPreviewJson != null) {
        AlertDialog(
            onDismissRequest = { viewModel.consumeExportPreview() },
            title = { Text("导出数据包预览") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "MemoryAnchorPackage（schema v${state.exportPreviewPackage?.schemaVersion ?: 1}），供下游「图文编辑」模块消费。以下为 JSON 片段：",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(8.dp))
                    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(6.dp)) {
                        Text(
                            state.exportPreviewJson!!.let {
                                if (it.length > 2400) it.take(2400) + "\n…（已截断）" else it
                            },
                            modifier = Modifier.padding(8.dp),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    state.exportPreviewPackage?.let { onExport(it) }
                    viewModel.consumeExportPreview()
                }) { Text("确认导出") }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.consumeExportPreview() }) { Text("关闭") }
            }
        )
    }
}

@Composable
private fun RecapHeader(state: EventRecapUiState) {
    Column {
        // 封面：包内 coverPhotoId 对应照片，缺省退化为纯文字头
        val coverPhoto = state.coverPhotoId?.let { state.photosById[it] }
            ?: state.chapters.firstOrNull()?.photoIds?.firstOrNull()?.let { state.photosById[it] }
        coverPhoto?.let { photo ->
            AsyncImage(
                model = photo.uri,
                contentDescription = state.title,
                modifier = Modifier.fillMaxWidth().height(160.dp),
                contentScale = ContentScale.Crop
            )
            Spacer(Modifier.height(8.dp))
        }
        Text(state.title, style = MaterialTheme.typography.headlineSmall)
        state.summary?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(top = 8.dp)
        ) {
            StatChip(state.dateRangeLabel.ifBlank { "时间未知" })
            StatChip(state.cityLabel)
            StatChip("${state.photosById.size} 个瞬间")
            StatChip("${state.trailStops.size} 个地点")
            if (state.phase == TripPhase.COMPLETED) StatChip("已成稿")
        }
    }
}

@Composable
private fun StatChip(label: String) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(12.dp)) {
        Text(
            label,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun PerspectiveSwitcher(current: RecapPerspective, onSwitch: (RecapPerspective) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(
            RecapPerspective.COMPREHENSIVE to "综合",
            RecapPerspective.FOOD to "美食",
            RecapPerspective.CHECKIN to "打卡"
        ).forEach { (p, label) ->
            FilterChip(
                selected = current == p,
                onClick = { onSwitch(p) },
                label = { Text("$label 视角") }
            )
        }
    }
}

private fun currentProse(
    chapter: RecapChapter,
    edits: List<UserRevision>,
    sectionKey: String
): String = edits.lastOrNull { it.targetKey == sectionKey && it.field == "prose" && it.finalValue != null }
    ?.finalValue ?: chapter.prose

@Composable
private fun TimelineChapterCard(
    chapter: RecapChapter,
    photosById: Map<String, AnchorPhoto>,
    userEdits: List<UserRevision>,
    sectionKeyOf: () -> String,
    onEdit: () -> Unit,
    onRewrite: () -> Unit,
    onOpenPhoto: (String) -> Unit
) {
    val sectionKey = sectionKeyOf()
    val prose = currentProse(chapter, userEdits, sectionKey)
    val edited = userEdits.any { it.targetKey == sectionKey && it.field == "prose" }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(chapter.heading, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.width(6.dp))
                // AI 见闻角标：本章有知识洞察或诗意题记时标示 AI 参与生成
                if (chapter.insights.isNotEmpty() || chapter.poeticQuote != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = RoundedCornerShape(4.dp)
                    ) {
                        Text(
                            "AI 见闻",
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                }
                if (edited) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(4.dp)
                    ) {
                        Text(
                            "已编辑",
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }
            chapter.localDay?.let {
                Text(it, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(
                prose,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 6.dp)
            )
            chapter.poeticQuote?.let {
                Text(
                    "「$it」",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            // 知识洞察（AI 见闻卡）：附来源标注
            chapter.insights.forEach { insight ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(insight.entityName, style = MaterialTheme.typography.titleSmall)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "AI 见闻 · ${insight.verificationLevel.name.let { level ->
                                    if (level == "VERIFIED_REFERENCE") "有来源" else "仅印象"
                                }}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.tertiary
                            )
                        }
                        Text(insight.briefText, style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 4.dp))
                        insight.sources.firstOrNull()?.let { src ->
                            Text("来源：${src.title}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 2.dp))
                        }
                    }
                }
            }
            if (chapter.photoIds.isNotEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 8.dp)
                ) {
                    items(chapter.photoIds) { pid ->
                        photosById[pid]?.let { photo ->
                            Card(onClick = { onOpenPhoto(pid) }) {
                                AsyncImage(
                                    model = photo.uri,
                                    contentDescription = photo.annotation?.caption,
                                    modifier = Modifier.size(96.dp),
                                    contentScale = ContentScale.Crop
                                )
                            }
                        }
                    }
                }
            }
            Row(modifier = Modifier.padding(top = 4.dp)) {
                TextButton(onClick = onEdit) { Text("编辑文案") }
                TextButton(onClick = onRewrite) { Text("请求重写") }
            }
        }
    }
}

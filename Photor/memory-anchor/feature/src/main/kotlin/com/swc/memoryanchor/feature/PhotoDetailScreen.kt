package com.swc.memoryanchor.feature

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage

/**
 * 单图详情页（§五-4 前段）：语义面板（拍摄时间/地点/AI 注释/人物备注）、
 * 地点人物补改、设为封面/移出回顾。
 */
@Composable
fun PhotoDetailScreen(
    viewModel: PhotoDetailViewModel,
    onBack: () -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var showLocationDialog by remember { mutableStateOf(false) }
    var showPeopleDialog by remember { mutableStateOf(false) }

    val photo = state.photo

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("‹ 返回") }
            }
        }

        item {
            if (photo != null && photo.uri.isNotBlank()) {
                AsyncImage(
                    model = photo.uri,
                    contentDescription = photo.annotation?.caption,
                    modifier = Modifier.fillMaxWidth().height(280.dp),
                    contentScale = ContentScale.Fit
                )
            } else {
                Text("照片加载中或不在当前锚点上下文", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        item {
            // ── 语义面板 ──
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("语义面板", style = MaterialTheme.typography.titleSmall)
                    PanelRow("拍摄时间", Format.dateTime(photo?.takenAtEpochMs, photo?.zoneId).ifBlank { "未知" })
                    PanelRow(
                        "地点",
                        buildString {
                            val loc = photo?.location
                            if (loc?.city == null && loc?.poiName == null) append("未定位")
                            loc?.city?.let { append(it) }
                            loc?.district?.let { append(" · $it") }
                            loc?.poiName?.let { append(" · $it") }
                            if (loc?.isLockedByUser == true) append("（人工锁定）")
                        }
                    )
                    PanelRow("坐标", photo?.pointWgs84?.let {
                        "%.5f, %.5f".format(it.latitude, it.longitude)
                    } ?: "无")
                    PanelRow("AI 注释", photo?.annotation?.caption ?: "（尚未生成）")
                    photo?.annotation?.let { ann ->
                        if (ann.landmarks.isNotEmpty()) PanelRow("识别地标", ann.landmarks.joinToString("、"))
                        if (ann.foods.isNotEmpty()) PanelRow("识别美食", ann.foods.joinToString("、"))
                        if (ann.activities.isNotEmpty()) PanelRow("活动", ann.activities.joinToString("、"))
                        PanelRow("情绪基调", ann.moodTone)
                        PanelRow("美学/代表性", "%.2f / %.2f".format(ann.aestheticScore, ann.representativeScore))
                    }
                    PanelRow(
                        "人物备注",
                        if (photo?.peopleNotes.isNullOrEmpty()) "（未备注）"
                        else photo!!.peopleNotes.joinToString("、")
                    )
                }
            }
        }

        item {
            // ── 补改与操作 ──
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { showLocationDialog = true }) { Text("补改地点") }
                OutlinedButton(onClick = { showPeopleDialog = true }) { Text("人物备注") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                if (state.anchorId != null) {
                    if (state.isCover) {
                        Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(6.dp)) {
                            Text("当前封面", modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.labelMedium)
                        }
                    } else {
                        Button(onClick = { viewModel.onAction(PhotoDetailAction.SetAsCover) }) {
                            Text("设为封面")
                        }
                    }
                    OutlinedButton(onClick = { viewModel.onAction(PhotoDetailAction.RemoveFromAnchor) }) {
                        Text("移出回顾")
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
    }

    if (showLocationDialog) {
        LocationEditDialog(
            currentCity = photo?.location?.city,
            currentPoi = photo?.location?.poiName,
            onDismiss = { showLocationDialog = false },
            onConfirm = { city, poi ->
                viewModel.onAction(PhotoDetailAction.OverrideLocation(city, poi, null))
                showLocationDialog = false
            },
            onClear = {
                viewModel.onAction(PhotoDetailAction.ClearLocation)
                showLocationDialog = false
            }
        )
    }

    if (showPeopleDialog) {
        PeopleEditDialog(
            current = photo?.peopleNotes ?: emptyList(),
            onDismiss = { showPeopleDialog = false },
            onConfirm = { labels ->
                viewModel.onAction(PhotoDetailAction.UpdatePeopleNotes(labels))
                showPeopleDialog = false
            }
        )
    }
}

@Composable
private fun PanelRow(label: String, value: String) {
    Row {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 12.dp)
        )
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun LocationEditDialog(
    currentCity: String?,
    currentPoi: String?,
    onDismiss: () -> Unit,
    onConfirm: (String, String?) -> Unit,
    onClear: () -> Unit
) {
    var city by remember { mutableStateOf(currentCity ?: "") }
    var poi by remember { mutableStateOf(currentPoi ?: "") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("补改地点（人工锁定）") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = city, onValueChange = { city = it },
                    label = { Text("城市") }, singleLine = true)
                OutlinedTextField(value = poi, onValueChange = { poi = it },
                    label = { Text("地点/景点名（可空）") }, singleLine = true)
                Text("人工改写后任何自动链路都不再覆盖此地点。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(city, poi.ifBlank { null }) }) { Text("保存") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onClear) { Text("清空地点") }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        }
    )
}

@Composable
private fun PeopleEditDialog(
    current: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (List<String>) -> Unit
) {
    var text by remember { mutableStateOf(current.joinToString("、")) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("人物备注") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("人物标签（用、分隔）") }
            )
        },
        confirmButton = {
            TextButton(onClick = {
                onConfirm(text.split("、", ",", "，").map { it.trim() }.filter { it.isNotBlank() })
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

package com.swc.memoryanchor.feature

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.swc.memoryanchor.contract.RecapStyle

/**
 * 轻量偏好页（§五-4 后段）：常驻城市、回顾默认文风、重置/查看隐式兴趣标签、
 * Demo Fixture 开关、本地注释开关。
 */
@Composable
fun PrefsScreen(
    viewModel: PrefsViewModel,
    onBack: () -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var showCityDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            TextButton(onClick = onBack) { Text("‹ 返回") }
            Text("偏好设置", style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(start = 8.dp))
        }

        // ── 常驻城市 ──
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("常驻城市", style = MaterialTheme.typography.titleSmall)
                        Text(
                            state.profile.homeCityName ?: "未设置",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "用于判断「出行/回家」，影响行程自动聚类",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedButton(onClick = { showCityDialog = true }) { Text("修改") }
                }
            }
        }

        // ── 默认文风 ──
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("回顾默认文风", style = MaterialTheme.typography.titleSmall)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(top = 8.dp)
                    ) {
                        listOf(
                            RecapStyle.POETIC to "诗意",
                            RecapStyle.DOCUMENTARY to "纪实",
                            RecapStyle.CASUAL to "随笔"
                        ).forEach { (style, label) ->
                            FilterChip(
                                selected = state.profile.preferredStyle == style,
                                onClick = { viewModel.onAction(MemoryPrefsAction.SetStyle(style)) },
                                label = { Text(label) }
                            )
                        }
                    }
                }
            }
        }

        // ── 隐式兴趣标签 ──
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("隐式兴趣", style = MaterialTheme.typography.titleSmall)
                    if (state.profile.topicWeights.isEmpty()) {
                        Text(
                            "尚无沉淀 —— 收藏/删图/「不感兴趣」会逐步积累",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Column(modifier = Modifier.padding(top = 6.dp)) {
                            state.profile.topicWeights.entries.sortedByDescending { it.value }
                                .take(8).forEach { (topic, weight) ->
                                    Text("· $topic（权重 %.1f）".format(weight),
                                        style = MaterialTheme.typography.bodySmall)
                                }
                        }
                    }
                    OutlinedButton(
                        onClick = { viewModel.onAction(MemoryPrefsAction.ResetInterests) },
                        modifier = Modifier.padding(top = 8.dp)
                    ) { Text("重置兴趣标签") }
                }
            }
        }

        // ── 演示 / 授权开关 ──
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("演示数据模式（Demo Fixture）", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "使用确定性假数据演示全流程，不产生真实 AI 调用",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = state.demoFixtureMode,
                            onCheckedChange = { viewModel.onAction(MemoryPrefsAction.ToggleDemoFixtureMode(it)) }
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("本地示例注释", style = MaterialTheme.typography.titleSmall)
                            Text(
                                if (state.cloudConsentGranted) "已开启" else "未开启",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = state.cloudConsentGranted,
                            onCheckedChange = { viewModel.onAction(MemoryPrefsAction.ToggleCloudConsent(it)) }
                        )
                    }
                }
            }
        }

        item {
            Text(
                "人物别名沉淀：${state.profile.peopleAliases.keys.takeIf { it.isNotEmpty() }?.joinToString("、") ?: "暂无"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    if (showCityDialog) {
        HomeCityDialog(
            current = state.profile.homeCityName,
            onDismiss = { showCityDialog = false },
            onConfirm = { city ->
                viewModel.onAction(MemoryPrefsAction.SetHomeCity(city.ifBlank { null }))
                showCityDialog = false
            }
        )
    }
}

@Composable
private fun HomeCityDialog(
    current: String?,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var text by remember { mutableStateOf(current ?: "") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("设置常驻城市") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("城市名（如：北京）") },
                    singleLine = true
                )
                Text(
                    "内置常见城市中心坐标表；未收录的城市按名称记录、不参与距离判断。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(text.trim()) }) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

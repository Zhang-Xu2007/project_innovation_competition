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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.swc.memoryanchor.contract.AnchorPhoto

/**
 * 主题回忆页（§五-2）：标题/时间跨度/AI 生成理由 + 精选照片滑动浏览 +
 * 收藏/删图/不感兴趣，点图进单图详情。
 */
@Composable
fun ThemeDetailScreen(
    onCreateProject:(String,String,List<com.swc.memoryanchor.contract.AnchorPhoto>)->Unit,
    viewModel: ThemeDetailViewModel,
    onOpenPhotoDetail: (photoId: String, anchorId: String?) -> Unit,
    onBack: () -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("‹ 返回") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = {
                    viewModel.onAction(ThemeDetailAction.ToggleBookmark(!state.bookmarked))
                }) {
                    Text(if (state.bookmarked) "已收藏 ♥" else "收藏 ♡")
                }
            }
        }

        val card = state.card
        if(card!=null && state.photos.isNotEmpty()) item {
            Button({onCreateProject(card.id,card.title,state.photos)},Modifier.fillMaxWidth()){Text("用精选照片创作")}
        }
        item {
            Column {
                Text(card?.title ?: "主题回忆", style = MaterialTheme.typography.headlineSmall)
                if (!card?.actualTimeSpanLabel.isNullOrBlank()) {
                    Text(
                        card!!.actualTimeSpanLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (!card?.generationReason.isNullOrBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.padding(top = 8.dp)
                    ) {
                        Text(
                            "生成理由：${card!!.generationReason}" +
                                if (card.isColdStartFallback) "（冷启动推荐）" else "",
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }
        }

        if (state.isLoading) {
            item {
                Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
        }

        items(state.photos, key = { it.photoId }) { photo ->
            ThemePhotoRow(
                photo = photo,
                onClick = {
                    viewModel.onAction(ThemeDetailAction.OpenPhotoDetail(photo.photoId))
                    onOpenPhotoDetail(photo.photoId, state.card?.id)
                },
                onRemove = { viewModel.onAction(ThemeDetailAction.RemovePhoto(photo.photoId)) }
            )
        }

        if (!state.isLoading && state.photos.isEmpty()) {
            item {
                Text(
                    "本主题暂无照片",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { viewModel.onAction(ThemeDetailAction.MarkNotInterested) }) {
                    Text("不感兴趣")
                }
                FilledTonalButton(onClick = onBack) { Text("完成") }
            }
        }

        if (state.errorMessage != null) {
            item {
                Text(state.errorMessage!!, color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun ThemePhotoRow(photo: AnchorPhoto, onClick: () -> Unit, onRemove: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Column {
            AsyncImage(
                model = photo.uri,
                contentDescription = photo.annotation?.caption ?: "照片",
                modifier = Modifier.fillMaxWidth().height(200.dp),
                contentScale = ContentScale.Crop
            )
            Column(modifier = Modifier.padding(10.dp)) {
                Text(
                    photo.annotation?.caption ?: "（等待 AI 注释）",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    buildString {
                        append(Format.dateTime(photo.takenAtEpochMs, photo.zoneId).ifBlank { "拍摄时间未知" })
                        photo.location?.city?.let { append(" · $it") }
                        photo.location?.poiName?.let { append(" · $it") }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(modifier = Modifier.padding(top = 4.dp)) {
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onRemove) { Text("移出本主题") }
                }
            }
        }
    }
}

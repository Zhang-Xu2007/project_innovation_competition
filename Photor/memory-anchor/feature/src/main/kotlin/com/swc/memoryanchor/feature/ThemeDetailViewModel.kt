package com.swc.memoryanchor.feature

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.swc.memoryanchor.contract.MemoryAnchorPackage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * 主题回忆页 ViewModel（§5.3 ②）：标题/跨度/生成理由/照片浏览/收藏/删图/不感兴趣。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ThemeDetailViewModel(
    private val app: Application,
    private val graph: MemoryAnchorGraph,
    private val anchorId: String
) : ViewModel() {

    private val bookmarked = MutableStateFlow(false)
    private val errorMessage = MutableStateFlow<String?>(null)

    val state: StateFlow<ThemeDetailUiState> = combine(
        graph.observePackage(anchorId),
        graph.anchorQueryRepository.observeAnchorSummaries("THEME"),
        bookmarked,
        errorMessage
    ) { pkg, themes, marked, error ->
        val row = themes.firstOrNull { it.anchorId == anchorId }
        ThemeDetailUiState(
            card = ThemeCardUi(
                id = anchorId,
                title = row?.title ?: pkg?.title ?: "主题回忆",
                actualTimeSpanLabel = row?.actualTimeSpanLabel ?: "",
                generationReason = row?.generationReason ?: "",
                isColdStartFallback = row?.isColdStartFallback ?: false,
                coverUri = row?.coverUri,
                count = row?.memberCount ?: pkg?.photos?.size ?: 0
            ),
            photos = pkg?.photos ?: emptyList(),
            bookmarked = marked,
            isLoading = pkg == null,
            errorMessage = error
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ThemeDetailUiState(isLoading = true))

    fun onAction(action: ThemeDetailAction) {
        when (action) {
            is ThemeDetailAction.ToggleBookmark -> toggleBookmark(action.enabled)
            is ThemeDetailAction.RemovePhoto -> removePhoto(action.photoId)
            ThemeDetailAction.MarkNotInterested -> markNotInterested()
            is ThemeDetailAction.OpenPhotoDetail -> Unit // 导航由页面层消费
        }
    }

    private fun toggleBookmark(enabled: Boolean) {
        bookmarked.value = enabled
        viewModelScope.launch {
            graph.userProfile.recordFeedback(
                opId = "bookmark-$anchorId-${UUID.randomUUID()}",
                anchorId = anchorId,
                photoId = null,
                topic = "theme-bookmark",
                action = if (enabled) "LIKE" else "UNLIKE",
                weight = if (enabled) 1.0 else -1.0
            )
        }
    }

    private fun removePhoto(photoId: String) {
        viewModelScope.launch {
            runCatching {
                graph.anchorQueryRepository.excludePhotoFromAnchor(anchorId, photoId)
                graph.userProfile.recordFeedback(
                    opId = "remove-photo-$photoId-${UUID.randomUUID()}",
                    anchorId = anchorId,
                    photoId = photoId,
                    topic = "theme-member",
                    action = "REMOVE",
                    weight = -0.5
                )
            }.onFailure { errorMessage.value = "删图失败：${it.message}" }
        }
    }

    private fun markNotInterested() {
        viewModelScope.launch {
            runCatching {
                // 隐式兴趣负反馈：后续主题卡推荐权重下降（权重聚合在画像层生效）
                graph.userProfile.recordFeedback(
                    opId = "not-interested-$anchorId-${UUID.randomUUID()}",
                    anchorId = anchorId,
                    photoId = null,
                    topic = "theme-card",
                    action = "NOT_INTERESTED",
                    weight = -2.0
                )
            }.onFailure { errorMessage.value = "反馈失败：${it.message}" }
        }
    }

    /** 页面层导航辅助：类型固定为主题卡。 */
    fun packageType(): com.swc.memoryanchor.contract.AnchorPackageType =
        com.swc.memoryanchor.contract.AnchorPackageType.THEME_CARD
}

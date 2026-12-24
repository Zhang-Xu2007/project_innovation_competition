package com.swc.memoryanchor.feature

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.swc.memoryanchor.contract.AnchorPhoto
import com.swc.memoryanchor.contract.GeoPoint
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
 * 单图详情 ViewModel（§5.3 ④前段）：语义面板、地点人物补改、设为封面/移出。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PhotoDetailViewModel(
    private val app: Application,
    private val graph: MemoryAnchorGraph,
    private val photoId: String,
    private val anchorId: String?
) : ViewModel() {

    private val errorMessage = MutableStateFlow<String?>(null)

    val state: StateFlow<PhotoDetailUiState> = combine(
        if (anchorId != null) graph.observePackage(anchorId) else MutableStateFlow<MemoryAnchorPackage?>(null),
        errorMessage
    ) { pkg, error ->
        val photo = pkg?.photos?.firstOrNull { it.photoId == photoId }
        PhotoDetailUiState(
            photo = photo,
            anchorId = anchorId,
            isCover = pkg?.coverPhotoId == photoId,
            errorMessage = error
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PhotoDetailUiState())

    /** 无锚上下文时的兜底渲染辅助。 */
    suspend fun resolvePhotoUriFallback(): String? =
        graph.anchorQueryRepository.resolvePhotoUri(photoId)

    fun onAction(action: PhotoDetailAction) {
        when (action) {
            is PhotoDetailAction.OverrideLocation -> overrideLocation(action.city, action.poiName)
            PhotoDetailAction.ClearLocation -> clearLocation()
            is PhotoDetailAction.UpdatePeopleNotes -> updatePeople(action.labels)
            PhotoDetailAction.SetAsCover -> setCover()
            PhotoDetailAction.RemoveFromAnchor -> removeFromAnchor()
        }
    }

    private fun overrideLocation(city: String, poiName: String?) {
        viewModelScope.launch {
            runCatching {
                graph.anchorQueryRepository.overridePhotoLocation(
                    photoId = photoId,
                    city = city.ifBlank { null },
                    poiName = poiName?.ifBlank { null }
                )
            }.onFailure { errorMessage.value = "改写地点失败：${it.message}" }
        }
    }

    private fun clearLocation() {
        viewModelScope.launch {
            runCatching { graph.anchorQueryRepository.clearPhotoLocation(photoId) }
                .onFailure { errorMessage.value = "清空地点失败：${it.message}" }
        }
    }

    private fun updatePeople(labels: List<String>) {
        viewModelScope.launch {
            runCatching { graph.userProfile.setPeopleNotes(photoId, labels) }
                .onFailure { errorMessage.value = "人物备注失败：${it.message}" }
        }
    }

    private fun setCover() {
        val anchor = anchorId ?: return
        viewModelScope.launch {
            runCatching { graph.anchorQueryRepository.setCoverPhoto(anchor, photoId) }
                .onFailure { errorMessage.value = "设封面失败：${it.message}" }
        }
    }

    private fun removeFromAnchor() {
        val anchor = anchorId ?: return
        viewModelScope.launch {
            runCatching {
                graph.anchorQueryRepository.excludePhotoFromAnchor(anchor, photoId)
                graph.userProfile.recordFeedback(
                    opId = "exclude-$photoId-${UUID.randomUUID()}",
                    anchorId = anchor,
                    photoId = photoId,
                    topic = "anchor-member",
                    action = "REMOVE",
                    weight = -0.5
                )
            }.onFailure { errorMessage.value = "移出失败：${it.message}" }
        }
    }
}

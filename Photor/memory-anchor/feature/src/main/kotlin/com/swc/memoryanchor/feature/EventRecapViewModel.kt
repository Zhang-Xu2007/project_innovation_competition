package com.swc.memoryanchor.feature

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.swc.memoryanchor.contract.MemoryAnchorPackage
import com.swc.memoryanchor.contract.PackageCodec
import com.swc.memoryanchor.contract.RecapPerspective
import com.swc.memoryanchor.contract.RecapStyle
import com.swc.memoryanchor.contract.UserRevision
import com.swc.memoryanchor.core.TripPhase
import com.swc.memoryanchor.core.UserEditKeys
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 事件回顾页 ViewModel（§5.3 ③）：三 Tab（时间线 Vlog / 足迹地图 / 亮点汇总）、
 * 编辑、切视角、导出预览。UI 投影与 MemoryAnchorPackage 解耦：章节/点位/亮点全部
 * 投影为 UI 语义类型，导出时才触碰原始包。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EventRecapViewModel(
    private val app: Application,
    private val graph: MemoryAnchorGraph,
    private val eventId: String
) : ViewModel() {

    private data class LocalBits(
        val activeTab: EventRecapTab = EventRecapTab.TIMELINE,
        val selectedStopId: String? = null,
        val perspective: RecapPerspective = RecapPerspective.COMPREHENSIVE,
        val exportPreviewJson: String? = null,
        val exportPreviewPackage: MemoryAnchorPackage? = null,
        val errorMessage: String? = null
    )

    private val local = MutableStateFlow(LocalBits())

    val state: StateFlow<EventRecapUiState> = combine(
        graph.observePackage(eventId),
        graph.anchorQueryRepository.observeAnchorSummaries("EVENT"),
        local
    ) { pkg, summaries, bits ->
        val row = summaries.firstOrNull { it.anchorId == eventId }
        val zoneId = pkg?.photos?.firstOrNull { it.zoneId != null }?.zoneId

        val trailStops = (pkg?.trail ?: emptyList()).map { stop ->
            TrailStopUi(
                stopId = stop.stopId,
                sequenceNumber = stop.sequenceNumber,
                title = stop.label,
                pointInTargetCrs = stop.pointWgs84,
                photoIds = stop.photoIds,
                timeLabel = stop.firstVisitedEpochMs?.let { Format.shortTime(it, zoneId) } ?: ""
            )
        }

        // 亮点汇总：成稿 highlights 不落库（v1 表结构取舍），按成员注释确定性重建
        val photos = pkg?.photos ?: emptyList()
        val highlights = buildMap<String, MutableList<String>> {
            val landmarks = photos.flatMap { it.annotation?.landmarks ?: emptyList() }.distinct()
            val foods = photos.flatMap { it.annotation?.foods ?: emptyList() }.distinct()
            val people = photos.flatMap {
                it.peopleNotes + (it.annotation?.peopleClues ?: emptyList())
            }.distinct()
            if (landmarks.isNotEmpty()) put("名胜地点", landmarks.toMutableList())
            if (foods.isNotEmpty()) put("美食清单", foods.toMutableList())
            if (people.isNotEmpty()) put("同行瞬间", people.toMutableList())
        }

        // 切视角投影：FOOD 视角把美食章节/内容前置，CHECKIN 视角聚焦点位，COMPREHENSIVE 原序
        val orderedChapters = when (bits.perspective) {
            RecapPerspective.FOOD -> (pkg?.chapters ?: emptyList()).sortedByDescending { ch ->
                ch.photoIds.count { pid ->
                    photos.firstOrNull { it.photoId == pid }?.annotation?.foods?.isNotEmpty() == true
                }
            }
            RecapPerspective.CHECKIN -> pkg?.chapters ?: emptyList()
            RecapPerspective.COMPREHENSIVE -> pkg?.chapters ?: emptyList()
        }

        EventRecapUiState(
            eventId = eventId,
            phase = row?.phase ?: TripPhase.COMPLETED,
            isGenerating = row?.hasActiveRecapJob ?: false,
            dataOrigin = pkg?.dataOrigin ?: com.swc.memoryanchor.contract.DataOriginTag.REAL_ALBUM,
            title = pkg?.title ?: row?.title ?: "事件回顾",
            summary = pkg?.summary,
            dateRangeLabel = Format.spanLabel(pkg?.startEpochMs, pkg?.endEpochMs, zoneId),
            cityLabel = photos.mapNotNull { it.location?.city }.distinct().firstOrNull()
                ?: row?.primaryCity ?: "未定位",
            activeTab = bits.activeTab,
            perspective = bits.perspective,
            chapters = orderedChapters,
            photosById = photos.associateBy { it.photoId },
            coverPhotoId = pkg?.coverPhotoId,
            trailStops = trailStops,
            selectedStopId = bits.selectedStopId,
            unlocatedPhotos = photos.filter { it.pointWgs84 == null },
            highlights = highlights,
            userEdits = pkg?.userEdits ?: emptyList(),
            orphanedEdits = emptyList(), // v1 表结构未暴露孤立修订查询口（如实取舍）
            exportPreviewJson = bits.exportPreviewJson,
            exportPreviewPackage = bits.exportPreviewPackage,
            errorMessage = bits.errorMessage
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EventRecapUiState(eventId = eventId))

    fun onAction(action: EventRecapAction) {
        when (action) {
            is EventRecapAction.SwitchTab -> local.update { it.copy(activeTab = action.tab) }
            is EventRecapAction.PickStop -> local.update { it.copy(selectedStopId = action.stopId) }
            is EventRecapAction.SwitchPerspective ->
                local.update { it.copy(perspective = action.perspective) }
            is EventRecapAction.ApplyEdit -> applyEdit(action.revision)
            is EventRecapAction.RemovePhoto -> removePhoto(action.photoId)
            is EventRecapAction.AppendPhotos -> appendPhotos(action.uris)
            is EventRecapAction.RewriteSection -> rewriteSection(action.sectionId)
            is EventRecapAction.ResolveOrphanedEdit -> Unit // v1 无孤立修订查询口
            EventRecapAction.RequestExportPreview -> requestExportPreview()
            EventRecapAction.ConfirmExport -> Unit // 页面层以导出回调消费 exportPreviewPackage
            is EventRecapAction.OpenPhotoDetail -> Unit // 导航由页面层消费
        }
    }

    private fun applyEdit(revision: UserRevision) {
        viewModelScope.launch {
            runCatching {
                graph.anchorQueryRepository.applyUserEdit(
                    anchorId = eventId,
                    targetKey = revision.targetKey,
                    field = revision.field,
                    value = revision.finalValue,
                    hidden = revision.hidden
                )
            }.onFailure { e -> local.update { it.copy(errorMessage = "编辑失败：${e.message}") } }
        }
    }

    private fun removePhoto(photoId: String) {
        viewModelScope.launch {
            runCatching {
                graph.anchorQueryRepository.excludePhotoFromAnchor(eventId, photoId)
            }.onFailure { e -> local.update { it.copy(errorMessage = "移出失败：${e.message}") } }
        }
    }

    private fun appendPhotos(uris: List<String>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            runCatching {
                val items = graph.photoSource.readFromUris(uris).toList()
                val outcome = graph.importRepository.importBatch(items)
                if (outcome.insertedPhotoIds.isNotEmpty()) {
                    graph.anchorQueryRepository.appendPhotos(eventId, outcome.insertedPhotoIds.toSet())
                    graph.enqueueDrain(app)
                }
            }.onFailure { e -> local.update { it.copy(errorMessage = "追加失败：${e.message}") } }
        }
    }

    /**
     * 重写请求登记为 user_edit（field = rewrite-request）。
     * v1 精简实现：云端重排产链路未接交互入口，登记后由后续重排消费（如实取舍）。
     */
    private fun rewriteSection(sectionId: String) {
        viewModelScope.launch {
            runCatching {
                graph.anchorQueryRepository.applyUserEdit(
                    anchorId = eventId,
                    targetKey = "rewrite:$sectionId",
                    field = "rewrite-request",
                    value = "用户请求重写本段",
                    hidden = false
                )
            }
        }
    }

    private fun requestExportPreview() {
        viewModelScope.launch {
            try {
                // 导出预览展示 MemoryAnchorPackage JSON 片段（与下游模块二契约同一份组装）
                val pkgNow = graph.observePackage(eventId).first()
                if (pkgNow != null) {
                    val json = PackageCodec.encodePackage(pkgNow)
                    local.update {
                        it.copy(
                            exportPreviewJson = json,
                            exportPreviewPackage = pkgNow
                        )
                    }
                } else {
                    local.update { it.copy(errorMessage = "事件尚未生成数据包") }
                }
            } catch (e: Exception) {
                local.update { it.copy(errorMessage = "导出预览失败：${e.message}") }
            }
        }
    }

    fun sectionTargetKey(localDay: String?, daySlot: String): String =
        UserEditKeys.sectionKey(localDay, daySlot)

    fun consumeExportPreview() {
        local.update { it.copy(exportPreviewJson = null, exportPreviewPackage = null) }
    }

    companion object {
        fun styleLabel(style: RecapStyle): String = when (style) {
            RecapStyle.POETIC -> "诗意"
            RecapStyle.DOCUMENTARY -> "纪实"
            RecapStyle.CASUAL -> "随笔"
        }
    }
}

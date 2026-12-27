package com.swc.memoryanchor.feature

import android.app.Application
import android.provider.MediaStore
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.swc.memoryanchor.contract.AnchorPackageType
import com.swc.memoryanchor.core.TripPhase
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 记忆主页 ViewModel（§5.3 ①）：主题卡流 + 待收尾提示 + 事件时间轴 + 导入/授权。
 * stateIn WhileSubscribed(5000)，页面 collectAsStateWithLifecycle。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel(
    private val app: Application,
    private val graph: MemoryAnchorGraph
) : ViewModel() {

    fun loadExample() {
        if(local.value.isLoading) return
        local.update { it.copy(isLoading=true) }
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                graph.settingsStore.setDemoFixtureMode(true)
                graph.uploadPolicy.setConsentGranted(true)
                com.swc.memoryanchor.sandbox.DemoSeed.seedIfNeeded(app,graph.factory)
                graph.enqueueDrain(app)
            } catch(e:kotlinx.coroutines.CancellationException) { throw e }
              catch(e:Exception) { local.update { it.copy(errorMessage="示例加载失败，请重试") } }
            finally { local.update { it.copy(isLoading=false) } }
        }
    }
    private data class LocalBits(
        val isLoading: Boolean = false,
        val errorMessage: String? = null,
        val busyEventIds: Set<String> = emptySet(),
        val lastImportedPhotoIds: List<String> = emptyList(),
        val consentPromptVisible: Boolean = false
    )

    private val local = MutableStateFlow(LocalBits())

    val state: StateFlow<MemoryHomeUiState> = combine(
        graph.anchorQueryRepository.observeAnchorSummaries("THEME"),
        graph.anchorQueryRepository.observeAnchorSummaries("EVENT"),
        graph.uploadPolicy.observeConsentGranted(),
        graph.settingsStore.observeDemoFixtureMode(),
        local
    ) { themes, events, consent, demoMode, bits ->
        val cards = themes.map { row ->
            ThemeCardUi(
                id = row.anchorId,
                title = row.title,
                actualTimeSpanLabel = row.actualTimeSpanLabel ?: "时间跨度未知",
                generationReason = row.generationReason,
                isColdStartFallback = row.isColdStartFallback,
                coverUri = row.coverUri,
                count = row.memberCount
            )
        }
        fun toEventUi(row: com.swc.memoryanchor.data.repo.AnchorQueryRepository.AnchorSummary) =
            EventSummaryUi(
                id = row.anchorId,
                title = row.title,
                cityLabel = row.primaryCity ?: "未定位",
                spanLabel = Format.spanLabel(row.startEpochMs, row.endEpochMs),
                photoCount = row.memberCount,
                phase = row.phase ?: TripPhase.IN_PROGRESS,
                isGenerating = row.hasActiveRecapJob
            )
        MemoryHomeUiState(
            isLoading = bits.isLoading,
            dataOrigin = if (demoMode) com.swc.memoryanchor.contract.DataOriginTag.DEMO_FIXTURE
                else com.swc.memoryanchor.contract.DataOriginTag.REAL_ALBUM,
            consentPromptVisible = bits.consentPromptVisible,
            cloudConsentGranted = consent,
            demoFixtureMode = demoMode,
            themeCards = cards,
            pendingFinishEvents = events.filter { it.phase == TripPhase.PENDING_FINISH }.map(::toEventUi),
            inProgressEvents = events.filter { it.phase == TripPhase.IN_PROGRESS }.map(::toEventUi),
            completedEvents = events.filter { it.phase == TripPhase.COMPLETED }.map(::toEventUi),
            busyEventIds = bits.busyEventIds,
            lastImportedPhotoIds = bits.lastImportedPhotoIds,
            errorMessage = bits.errorMessage
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MemoryHomeUiState())

    fun onAction(action: MemoryHomeAction) {
        when (action) {
            MemoryHomeAction.RefreshThemes -> refreshThemes()
            is MemoryHomeAction.ImportPickerUris -> importUris(action.uris)
            MemoryHomeAction.SyncMediaStore -> syncMediaStore()
            is MemoryHomeAction.SetCloudConsent -> setConsent(action.granted)
            is MemoryHomeAction.ManualCreateEvent -> manualCreate(action.photoIds, action.title)
            is MemoryHomeAction.DecidePendingTrip -> decidePending(action.eventId, action.generate)
            // 导航类动作由页面层消费
            MemoryHomeAction.OpenPreferences, is MemoryHomeAction.OpenAnchor -> Unit
        }
    }

    private fun refreshThemes() {
        viewModelScope.launch {
            local.update { it.copy(isLoading = true, errorMessage = null) }
            runCatching { graph.themeCardRepository.refreshThemes() }
                .onFailure { e -> local.update { it.copy(errorMessage = "主题刷新失败：${e.message}") } }
            local.update { it.copy(isLoading = false) }
        }
    }

    private fun importUris(uris: List<String>) {
        if (uris.isEmpty() || local.value.isLoading) return
        viewModelScope.launch {
            local.update { it.copy(isLoading = true, errorMessage = null, lastImportedPhotoIds=emptyList()) }
            runCatching {
                val items = graph.photoSource.readFromUris(uris).toList()
                if (items.isEmpty()) error("未能读取所选照片")
                val outcome = graph.importRepository.importBatch(items)
                graph.enqueueDrain(app)
                local.update {
                    it.copy(
                        lastImportedPhotoIds = outcome.selectedIds,
                        consentPromptVisible = !graph.uploadPolicy.canUploadForAnalysis("")
                    )
                }
                runCatching { graph.themeCardRepository.refreshThemes() }
            }.onFailure { e ->
                local.update { it.copy(errorMessage = "导入失败：${e.message}") }
            }
            local.update { it.copy(isLoading = false) }
        }
    }

    private fun syncMediaStore() {
        viewModelScope.launch {
            local.update { it.copy(isLoading = true, errorMessage = null) }
            runCatching {
                val volume = MediaStore.VOLUME_EXTERNAL
                val cursor = graph.settingsStore.getMediaStoreCursor(volume)
                val items = graph.photoSource.scanIncremental(volume, cursor, null).toList()
                if (items.isNotEmpty()) {
                    graph.importRepository.importBatch(items, volumeForCursor = volume)
                    graph.themeCardRepository.refreshThemes()
                    graph.enqueueDrain(app)
                }
            }.onFailure { e ->
                local.update { it.copy(errorMessage = "相册扫描失败：${e.message}") }
            }
            local.update { it.copy(isLoading = false) }
        }
    }

    private fun setConsent(granted: Boolean) {
        viewModelScope.launch {
            graph.uploadPolicy.setConsentGranted(granted)
            local.update { it.copy(consentPromptVisible = false) }
            if (granted) graph.enqueueDrain(app)
        }
    }

    private val _created=kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity=1)
    val created=_created
    private fun manualCreate(photoIds: Set<String>, title: String?) {
        if (photoIds.isEmpty()) return
        viewModelScope.launch {
            runCatching {
                val anchorId = graph.importRepository.manualCreateEvent(photoIds, title)
                graph.anchorQueryRepository.requestGenerateRecap(anchorId)
                graph.enqueueDrain(app)
                _created.emit(anchorId)
            }.onFailure { e ->
                local.update { it.copy(errorMessage = "手动建事件失败：${e.message}") }
            }
        }
    }

    private fun decidePending(eventId: String, generate: Boolean) {
        viewModelScope.launch {
            local.update { it.copy(busyEventIds = it.busyEventIds + eventId) }
            runCatching {
                if (generate) {
                    graph.anchorQueryRepository.requestGenerateRecap(eventId)
                    graph.enqueueDrain(app)
                } else {
                    graph.anchorQueryRepository.continueTrip(eventId)
                }
            }.onFailure { e ->
                local.update { it.copy(errorMessage = "操作失败：${e.message}") }
            }
            local.update { it.copy(busyEventIds = it.busyEventIds - eventId) }
        }
    }

    companion object {
        /** OpenAnchor 的辅助：把摘要 kind 映射为包类型。 */
        fun packageTypeOf(kind: String): AnchorPackageType =
            if (kind == "THEME") AnchorPackageType.THEME_CARD else AnchorPackageType.EVENT_RECAP
    }
}

package com.swc.memoryanchor.feature

import com.swc.memoryanchor.contract.AnchorPackageType
import com.swc.memoryanchor.contract.AnchorPhoto
import com.swc.memoryanchor.contract.DataOriginTag
import com.swc.memoryanchor.contract.GeoPoint
import com.swc.memoryanchor.contract.MemoryAnchorPackage
import com.swc.memoryanchor.contract.RecapChapter
import com.swc.memoryanchor.contract.RecapPerspective
import com.swc.memoryanchor.contract.RecapStyle
import com.swc.memoryanchor.contract.UserRevision
import com.swc.memoryanchor.core.TripPhase
import com.swc.memoryanchor.core.UserProfileSnapshot

/**
 * §5.3 UI 投影模型与 Action 契约（与导出包 MemoryAnchorPackage 彻底解耦）。
 * 本文件只承载类型定义；实际装配经 MemoryAnchorGraph 注入。
 */

data class TrailStopUi(
    val stopId: String,
    val sequenceNumber: Int,
    val title: String,
    val pointInTargetCrs: GeoPoint,
    val photoIds: List<String>,
    val timeLabel: String
)

data class ThemeCardUi(
    val id: String,
    val title: String,
    val actualTimeSpanLabel: String,
    val generationReason: String,
    val isColdStartFallback: Boolean,
    val coverUri: String?,
    val count: Int
)

data class EventSummaryUi(
    val id: String,
    val title: String,
    val cityLabel: String,
    val spanLabel: String,
    val photoCount: Int,
    val phase: TripPhase,
    val isGenerating: Boolean
)

data class OrphanedEditUi(val editId: String, val targetKey: String, val previewText: String)

data class MemoryHomeUiState(
    val isLoading: Boolean = false,
    val dataOrigin: DataOriginTag = DataOriginTag.REAL_ALBUM,
    val consentPromptVisible: Boolean = false,
    val cloudConsentGranted: Boolean = false,
    val demoFixtureMode: Boolean = false,
    val themeCards: List<ThemeCardUi> = emptyList(),
    val pendingFinishEvents: List<EventSummaryUi> = emptyList(),
    val inProgressEvents: List<EventSummaryUi> = emptyList(),
    val completedEvents: List<EventSummaryUi> = emptyList(),
    val busyEventIds: Set<String> = emptySet(),
    val lastImportedPhotoIds: List<String> = emptyList(),
    val errorMessage: String? = null
)

sealed interface MemoryHomeAction {
    data object RefreshThemes : MemoryHomeAction
    data object OpenPreferences : MemoryHomeAction
    data class ImportPickerUris(val uris: List<String>) : MemoryHomeAction
    data object SyncMediaStore : MemoryHomeAction
    data class SetCloudConsent(val granted: Boolean) : MemoryHomeAction
    data class ManualCreateEvent(val photoIds: Set<String>, val title: String?) : MemoryHomeAction
    data class OpenAnchor(val anchorId: String, val type: AnchorPackageType) : MemoryHomeAction
    data class DecidePendingTrip(val eventId: String, val generate: Boolean) : MemoryHomeAction
}

data class ThemeDetailUiState(
    val card: ThemeCardUi? = null,
    val photos: List<AnchorPhoto> = emptyList(),
    val bookmarked: Boolean = false,
    val isLoading: Boolean = false,
    val errorMessage: String? = null
)

sealed interface ThemeDetailAction {
    data class ToggleBookmark(val enabled: Boolean) : ThemeDetailAction
    data class RemovePhoto(val photoId: String) : ThemeDetailAction
    data object MarkNotInterested : ThemeDetailAction
    data class OpenPhotoDetail(val photoId: String) : ThemeDetailAction
}

enum class EventRecapTab { TIMELINE, MAP, HIGHLIGHTS }

/** UI 投影模型与导出包 MemoryAnchorPackage 彻底解耦 */
data class EventRecapUiState(
    val eventId: String = "",
    val phase: TripPhase = TripPhase.COMPLETED,
    val isGenerating: Boolean = false,
    val dataOrigin: DataOriginTag = DataOriginTag.REAL_ALBUM,
    val title: String = "",
    val summary: String? = null,
    val dateRangeLabel: String = "",
    val cityLabel: String = "",
    val activeTab: EventRecapTab = EventRecapTab.TIMELINE,
    val perspective: RecapPerspective = RecapPerspective.COMPREHENSIVE,
    val chapters: List<RecapChapter> = emptyList(),
    val photosById: Map<String, AnchorPhoto> = emptyMap(),
    val coverPhotoId: String? = null,
    val trailStops: List<TrailStopUi> = emptyList(),
    val selectedStopId: String? = null,
    val unlocatedPhotos: List<AnchorPhoto> = emptyList(),
    val highlights: Map<String, List<String>> = emptyMap(),
    val userEdits: List<UserRevision> = emptyList(),
    val orphanedEdits: List<OrphanedEditUi> = emptyList(),
    val exportPreviewJson: String? = null,
    val exportPreviewPackage: MemoryAnchorPackage? = null,
    val errorMessage: String? = null
)

sealed interface EventRecapAction {
    data class SwitchTab(val tab: EventRecapTab) : EventRecapAction
    data class PickStop(val stopId: String?) : EventRecapAction
    data class AppendPhotos(val uris: List<String>) : EventRecapAction
    data class RemovePhoto(val photoId: String) : EventRecapAction
    data class ApplyEdit(val revision: UserRevision) : EventRecapAction
    data class ResolveOrphanedEdit(val editId: String, val discard: Boolean) : EventRecapAction
    data class SwitchPerspective(val perspective: RecapPerspective) : EventRecapAction
    data class RewriteSection(val sectionId: String) : EventRecapAction
    data class OpenPhotoDetail(val photoId: String) : EventRecapAction
    data object RequestExportPreview : EventRecapAction
    data object ConfirmExport : EventRecapAction
}

data class PhotoDetailUiState(
    val photo: AnchorPhoto? = null,
    val anchorId: String? = null,
    val isCover: Boolean = false,
    val errorMessage: String? = null
)

sealed interface PhotoDetailAction {
    data class OverrideLocation(val city: String, val poiName: String?, val point: GeoPoint?) : PhotoDetailAction
    data object ClearLocation : PhotoDetailAction
    data class UpdatePeopleNotes(val labels: List<String>) : PhotoDetailAction
    data object SetAsCover : PhotoDetailAction
    data object RemoveFromAnchor : PhotoDetailAction
}

data class MemoryPrefsUiState(
    val profile: UserProfileSnapshot = UserProfileSnapshot(),
    val demoFixtureMode: Boolean = false,
    val cloudConsentGranted: Boolean = false
)

sealed interface MemoryPrefsAction {
    data class SetHomeCity(val homeCity: String?) : MemoryPrefsAction
    data class SetStyle(val style: RecapStyle) : MemoryPrefsAction
    data object ResetInterests : MemoryPrefsAction
    data class ToggleDemoFixtureMode(val enabled: Boolean) : MemoryPrefsAction
    data class ToggleCloudConsent(val granted: Boolean) : MemoryPrefsAction
}

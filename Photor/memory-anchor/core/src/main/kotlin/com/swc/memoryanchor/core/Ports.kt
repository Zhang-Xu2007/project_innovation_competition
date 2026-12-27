package com.swc.memoryanchor.core

import com.swc.memoryanchor.contract.AnchorPhoto
import com.swc.memoryanchor.contract.CoordinateSystem
import com.swc.memoryanchor.contract.GeoPoint
import com.swc.memoryanchor.contract.KnowledgeEntityType
import com.swc.memoryanchor.contract.MemoryAnchorPackage
import com.swc.memoryanchor.contract.PhotoAnnotation
import com.swc.memoryanchor.contract.PlaceInsight
import com.swc.memoryanchor.contract.RecapChapter
import com.swc.memoryanchor.contract.RecapPerspective
import com.swc.memoryanchor.contract.RecapStyle
import com.swc.memoryanchor.contract.ResolvedLocation
import com.swc.memoryanchor.contract.TimeSource
import kotlinx.coroutines.flow.Flow
import java.io.InputStream

data class RawPhotoItem(
    val uri: String,
    val volume: String? = null,
    val mediaStoreId: Long? = null,
    val generation: Long? = null,
    val contentHash: String,
    val takenAtEpochMs: Long? = null,
    val zoneId: String? = null,
    val timeSource: TimeSource,
    val rawWgs84: GeoPoint? = null,
    val mimeType: String
)

interface PhotoSource {
    fun readFromUris(uris: List<String>): Flow<RawPhotoItem>
    fun scanIncremental(volume: String, afterGeneration: Long?, overlapSinceEpochMs: Long?): Flow<RawPhotoItem>
    suspend fun openThumbnailStream(uri: String): InputStream
}

data class UserProfileSnapshot(
    val homeCityName: String? = null,
    val homeCityCenter: GeoPoint? = null,
    val isHomeCityManual: Boolean = false,
    val preferredStyle: RecapStyle = RecapStyle.POETIC,
    val topicWeights: Map<String, Double> = emptyMap(),
    val peopleAliases: Map<String, List<String>> = emptyMap()
)

interface UserProfilePort {
    fun observe(): Flow<UserProfileSnapshot>
    suspend fun setHomeCity(cityName: String?, center: GeoPoint?, isManual: Boolean)
    suspend fun setPreferredStyle(style: RecapStyle)
    suspend fun setPeopleNotes(photoId: String, labels: List<String>)
    suspend fun recordFeedback(opId: String, anchorId: String?, photoId: String?, topic: String, action: String, weight: Double)
    suspend fun resetImplicitInterests()
}

interface UploadPolicy {
    fun observeConsentGranted(): Flow<Boolean>
    suspend fun canUploadForAnalysis(photoId: String): Boolean
    suspend fun setConsentGranted(granted: Boolean)
}

interface MemoryReminderScheduler {
    suspend fun scheduleOrCancel(nextCheckAtEpochMs: Long?) // v1 注入 NoOp 实现
}

interface ReverseGeocodingService {
    val targetCrs: CoordinateSystem
    suspend fun resolve(pointInTargetCrs: GeoPoint): Result<ResolvedLocation?>
}

data class VisionInput(val annotationKey: String, val jpegBytes: ByteArray, val takenAtEpochMs: Long?, val cityHint: String?)

interface PhotoUnderstandingService {
    suspend fun annotateBatch(batch: List<VisionInput>): Result<Map<String, PhotoAnnotation>>
}

interface PlaceKnowledgeEnricher {
    suspend fun enrich(key: String, entityName: String, entityType: KnowledgeEntityType, cityName: String?, style: RecapStyle): Result<List<PlaceInsight>>
}

data class RecapComposeInput(val photoId: String, val takenAtEpochMs: Long?, val place: ResolvedLocation?, val annotation: PhotoAnnotation?)
data class EventRecapDraft(val title: String, val summary: String, val chapters: List<RecapChapter>, val highlights: Map<String, List<String>>)

interface EventRecapComposer {
    suspend fun compose(key: String, inputs: List<RecapComposeInput>, profile: UserProfileSnapshot, perspective: RecapPerspective): Result<EventRecapDraft>
}

interface AnchorStore {
    fun observePackage(anchorId: String): Flow<MemoryAnchorPackage?>
    suspend fun applySignal(anchorId: String, expectedRev: Long, opId: String, signal: TripSignal): Boolean
}

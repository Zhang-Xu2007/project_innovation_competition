package com.swc.memoryanchor.contract

import kotlinx.serialization.Serializable

@Serializable
data class GeoPoint(val latitude: Double, val longitude: Double) {
    fun isValidWgs84(): Boolean =
        latitude.isFinite() && longitude.isFinite() &&
            latitude in -90.0..90.0 && longitude in -180.0..180.0 &&
            !(kotlin.math.abs(latitude) < 1e-6 && kotlin.math.abs(longitude) < 1e-6)
}

@Serializable enum class CoordinateSystem { WGS84, GCJ02, BD09 }
@Serializable enum class LocationSource { EXIF_GPS, NEIGHBOR_INHERITED, AI_VISUAL_INFERRED, USER_OVERRIDE, UNKNOWN }
@Serializable enum class TimeSource { EXIF_ORIGINAL, MEDIA_STORE_TAKEN, UNKNOWN }
@Serializable enum class DataOriginTag { REAL_ALBUM, DEMO_FIXTURE }
@Serializable enum class RecapStyle { POETIC, DOCUMENTARY, CASUAL }
@Serializable enum class RecapPerspective { COMPREHENSIVE, FOOD, CHECKIN }
@Serializable enum class AnchorPackageType { THEME_CARD, EVENT_RECAP }
@Serializable enum class DaySlot { MORNING, AFTERNOON, EVENING, NIGHT, UNDATED }
@Serializable enum class KnowledgeEntityType { LANDMARK, FOOD }
@Serializable enum class KnowledgeVerificationLevel { VERIFIED_REFERENCE, UNVERIFIED_IMPRESSION_ONLY }

@Serializable
data class ResolvedLocation(
    val city: String?,
    val district: String? = null,
    val poiName: String? = null,
    val source: LocationSource = LocationSource.UNKNOWN,
    val confidence: Double = 0.0,
    val isLockedByUser: Boolean = false
)

@Serializable
data class PhotoAnnotation(
    val landmarks: List<String> = emptyList(),
    val foods: List<String> = emptyList(),
    val peopleClues: List<String> = emptyList(),
    val activities: List<String> = emptyList(),
    val moodTone: String,
    val aestheticScore: Double,
    val representativeScore: Double,
    val caption: String
)

@Serializable
data class AnchorPhoto(
    val photoId: String,
    val uri: String,
    val takenAtEpochMs: Long? = null,
    val zoneId: String? = null,
    val timeSource: TimeSource = TimeSource.UNKNOWN,
    val pointWgs84: GeoPoint? = null,
    val location: ResolvedLocation? = null,
    val peopleNotes: List<String> = emptyList(),
    val annotation: PhotoAnnotation? = null,
    val selectedReason: String = ""
)

@Serializable
data class TrailStop(
    val stopId: String,
    val sequenceNumber: Int,
    val label: String,
    val pointWgs84: GeoPoint,
    val photoIds: List<String>,
    val firstVisitedEpochMs: Long? = null
)

@Serializable
data class Evidence(val url: String, val title: String, val checkedAtEpochMs: Long)

@Serializable
data class PlaceInsight(
    val insightId: String,
    val entityName: String,
    val entityType: KnowledgeEntityType,
    val briefText: String,
    val poeticLine: String,
    val sources: List<Evidence> = emptyList(),
    val verificationLevel: KnowledgeVerificationLevel
)

@Serializable
data class RecapChapter(
    val chapterId: String,
    val localDay: String? = null,
    val daySlot: DaySlot,
    val heading: String,
    val photoIds: List<String>,
    val prose: String,
    val poeticQuote: String? = null,
    val tags: List<String> = emptyList(),
    val insights: List<PlaceInsight> = emptyList()
)

@Serializable
data class UserRevision(val targetKey: String, val field: String, val finalValue: String?, val hidden: Boolean = false)

/** 下游模块二「图文编辑」唯一需要消费的版本化数据包 */
@Serializable
data class MemoryAnchorPackage(
    val schemaVersion: Int = 1,
    val anchorId: String,
    val revision: Long,
    val type: AnchorPackageType,
    val dataOrigin: DataOriginTag,
    val title: String,
    val summary: String? = null,
    val coverPhotoId: String? = null,
    val perspective: RecapPerspective = RecapPerspective.COMPREHENSIVE,
    val startEpochMs: Long? = null,
    val endEpochMs: Long? = null,
    val trail: List<TrailStop> = emptyList(),
    val photos: List<AnchorPhoto> = emptyList(),
    val chapters: List<RecapChapter> = emptyList(),
    val userEdits: List<UserRevision> = emptyList()
)

package com.photor.anchor.contract

import kotlinx.serialization.Serializable
import kotlin.math.abs

@Serializable
data class GeoPoint(val latitude: Double, val longitude: Double) {
    fun isValidWgs84(): Boolean =
        latitude.isFinite() && longitude.isFinite() &&
            latitude in -90.0..90.0 && longitude in -180.0..180.0 &&
            !(abs(latitude) < 1e-6 && abs(longitude) < 1e-6)
}

@Serializable enum class ContentProvenance { AI_DRAFT_CONFIRMED, AI_DRAFT_USER_EDITED, MANUAL_CREATED }
@Serializable enum class DataOriginTag { REAL_ALBUM, DEMO_FIXTURE }
@Serializable enum class RecapStyle { POETIC, DOCUMENTARY, CASUAL }
@Serializable enum class LocationSource { EXIF_GPS, AI_INFERRED, USER_OVERRIDE, UNKNOWN }
@Serializable enum class TimeSource { EXIF_ORIGINAL, MEDIA_METADATA, UNKNOWN }

@Serializable
data class ResolvedLocation(
    val city: String? = null,
    val poiName: String? = null,
    val source: LocationSource = LocationSource.UNKNOWN,
    val isLockedByUser: Boolean = false
)

@Serializable
data class ExportedMemoryPhoto(
    val photoId: String,
    val uri: String? = null,
    val takenAtEpochMs: Long? = null,
    val zoneId: String? = null,
    val timeSource: TimeSource = TimeSource.UNKNOWN,
    val pointWgs84: GeoPoint? = null,
    val location: ResolvedLocation? = null,
    val caption: String? = null
)

/** 仅允许从已确认保存的 MemoryEvent 构建并导出给模块二「图文编辑」 */
@Serializable
data class MemoryAnchorPackage(
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault
    val schemaVersion: Int = 1,
    val eventId: String,
    val version: Long,
    val confirmedAtEpochMs: Long,
    val provenance: ContentProvenance,
    val dataOrigin: DataOriginTag,
    val title: String,
    val description: String,
    val tags: List<String> = emptyList(),
    val coverPhotoId: String,
    val startEpochMs: Long? = null,
    val endEpochMs: Long? = null,
    val locationLabel: String? = null,
    val photos: List<ExportedMemoryPhoto>,
    val aiModelTag: String? = null
)

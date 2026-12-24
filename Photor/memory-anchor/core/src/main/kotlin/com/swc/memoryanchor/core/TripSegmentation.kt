package com.swc.memoryanchor.core

import com.swc.memoryanchor.contract.GeoPoint

/** 输入分类：滞回带内/无效坐标均为 NEUTRAL，绝不计入行程触发证据。 */
enum class TripPhotoClass { AWAY, RETURN_HOME, NEUTRAL_BAND, INVALID }

object TripSignalClassifier {
    /**
     * 以家乡坐标为圆心的滞回分类：
     * - 无效坐标（含 (0,0)、越界、NaN）→ INVALID，绝不触发 AwayPhotos / ReturnHome；
     * - 距家乡 > awayDistanceThresholdKm（默认 35km）→ AWAY；
     * - 距家乡 ≤ returnHomeRadiusKm（默认 25km）→ RETURN_HOME；
     * - 25–35km 滞回带 → NEUTRAL_BAND，两边都不触发（防抖）。
     */
    fun classify(point: GeoPoint?, home: GeoPoint?, policy: TripDetectionPolicy = TripDetectionPolicy()): TripPhotoClass {
        val p = GeoMath.sanitizeWgs84(point) ?: return TripPhotoClass.INVALID
        val h = GeoMath.sanitizeWgs84(home) ?: return TripPhotoClass.INVALID
        val dist = GeoMath.haversineKm(p, h)
        return when {
            dist > policy.awayDistanceThresholdKm -> TripPhotoClass.AWAY
            dist <= policy.returnHomeRadiusKm -> TripPhotoClass.RETURN_HOME
            else -> TripPhotoClass.NEUTRAL_BAND
        }
    }
}

data class SegmentablePhoto(
    val photoId: String,
    val takenAtEpochMs: Long?,
    val pointWgs84: GeoPoint?
)

data class TripSegment(
    val photoIds: List<String>,
    val firstAwayEpochMs: Long?,
    val lastAwayEpochMs: Long?
)

object TripSegmentation {

    /** 乱序批导入先排序：拍摄时间 nulls last，次键 photoId，保证幂等可重放。 */
    fun sortForImport(photos: List<SegmentablePhoto>): List<SegmentablePhoto> =
        photos.sortedWith(
            compareBy<SegmentablePhoto> { it.takenAtEpochMs ?: Long.MAX_VALUE }
                .thenBy { it.photoId }
        )

    /**
     * 排序后按 TripDetectionPolicy 分段：
     * - INVALID / NEUTRAL 照片不打断也不计入连续计数；
     * - RETURN_HOME 结束当前 run；
     * - 触发条件：连续 ≥ minConsecutiveAwayPhotos 张，或 1h 内 ≥ minAwayPhotosInOneHour 张异地照。
     * 无拍摄时间的异地照片计入张数但不参与 1h 窗口判定。
     */
    fun segmentTrips(
        photos: List<SegmentablePhoto>,
        home: GeoPoint?,
        policy: TripDetectionPolicy = TripDetectionPolicy()
    ): List<TripSegment> {
        val sorted = sortForImport(photos)
        val segments = mutableListOf<TripSegment>()
        var run = mutableListOf<SegmentablePhoto>()

        fun flushRun() {
            if (runQualifies(run, policy)) {
                val times = run.mapNotNull { it.takenAtEpochMs }
                segments.add(
                    TripSegment(
                        photoIds = run.map { it.photoId },
                        firstAwayEpochMs = times.minOrNull(),
                        lastAwayEpochMs = times.maxOrNull()
                    )
                )
            }
            run = mutableListOf()
        }

        for (photo in sorted) {
            when (TripSignalClassifier.classify(photo.pointWgs84, home, policy)) {
                TripPhotoClass.AWAY -> run.add(photo)
                TripPhotoClass.RETURN_HOME -> flushRun()
                TripPhotoClass.NEUTRAL_BAND, TripPhotoClass.INVALID -> Unit // 不传染、不打断、不计数
            }
        }
        flushRun()
        return segments
    }

    private fun runQualifies(run: List<SegmentablePhoto>, policy: TripDetectionPolicy): Boolean {
        if (run.size >= policy.minConsecutiveAwayPhotos) return true
        if (run.size >= policy.minAwayPhotosInOneHour) {
            val times = run.mapNotNull { it.takenAtEpochMs }.sorted()
            // 1h 滑窗内命中张数
            for (start in times.indices) {
                var count = 0
                for (t in times) {
                    if (t - times[start] in 0..HOUR_MS) count++
                }
                if (count >= policy.minAwayPhotosInOneHour) return true
            }
        }
        return false
    }
}

private const val HOUR_MS = 3_600_000L

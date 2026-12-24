package com.swc.memoryanchor.data.repo

import com.swc.memoryanchor.contract.DataOriginTag
import com.swc.memoryanchor.contract.GeoPoint
import com.swc.memoryanchor.core.GeoMath
import com.swc.memoryanchor.core.ThemeCandidatePhoto
import com.swc.memoryanchor.core.ThemeCardRecommender
import com.swc.memoryanchor.core.ThemeKind
import com.swc.memoryanchor.core.TripDetectionPolicy
import com.swc.memoryanchor.core.TripPhotoClass
import com.swc.memoryanchor.core.TripSignalClassifier
import com.swc.memoryanchor.data.db.AnchorEntity
import com.swc.memoryanchor.data.db.AnchorMemberEntity
import com.swc.memoryanchor.data.db.MemoryAnchorDatabase
import com.swc.memoryanchor.data.prefs.MemoryAnchorSettingsStore
import kotlinx.coroutines.flow.first
import java.util.UUID

/**
 * MA-04 主题推荐卡编排（§3.3④）：
 * 读取已加注照片 + feedback 聚合画像（由推荐器输入间接体现），调用 core 的 ThemeCardRecommender
 * 纯函数产卡，再以 kind 为 candidate_key 幂等刷新 Room anchor(kind=THEME)。
 * 手刷仅刷新快照不重跑云模型 —— 本类只消费已落库的 annotation。
 */
class ThemeCardRepository internal constructor(
    private val db: MemoryAnchorDatabase,
    private val settings: MemoryAnchorSettingsStore,
    private val clock: () -> Long = System::currentTimeMillis
) {

    data class ThemeCardSnapshot(
        val anchorId: String,
        val kind: ThemeKind,
        val title: String,
        val photoIds: List<String>,
        val coverPhotoId: String?,
        val actualTimeSpanLabel: String,
        val generationReason: String,
        val isColdStartFallback: Boolean
    )

    /** 刷新主题卡并返回本轮回照。幂等：同 kind 重复刷新不产生重复锚。 */
    suspend fun refreshThemes(): List<ThemeCardSnapshot> {
        val now = clock()
        val home = settings.observeHomeCity().first()
        val homePoint = if (home.lat != null && home.lon != null) {
            GeoMath.sanitizeWgs84(GeoPoint(home.lat, home.lon))
        } else null
        val policy = TripDetectionPolicy()

        val photos = db.photoDao().getAllActive()
        val annotations = db.photoDao().getAnnotationsFor(photos.map { it.photoId })
        val activeAnnByPhoto = photos.associate { photo ->
            photo.photoId to photo.activeAnnotationKey?.let { key -> annotations.firstOrNull { it.annotationKey == key } }
        }
        val placeFixes = db.photoDao().getAllPlaceFixes().associateBy { it.photoId }

        val candidates = photos.map { photo ->
            val point = if (photo.rawLatWgs84 != null && photo.rawLonWgs84 != null) {
                GeoPoint(photo.rawLatWgs84, photo.rawLonWgs84)
            } else null
            val ann = activeAnnByPhoto[photo.photoId]
            ThemeCandidatePhoto(
                photoId = photo.photoId,
                takenAtEpochMs = photo.takenAtEpochMs,
                city = placeFixes[photo.photoId]?.city,
                isAwayFromHome = TripSignalClassifier.classify(point, homePoint, policy) == TripPhotoClass.AWAY,
                annotation = ann?.let { AnnotationTagsCodec.decode(it) }
            )
        }

        val recommendations = ThemeCardRecommender.recommend(candidates, now, home.name)
        val snapshots = mutableListOf<ThemeCardSnapshot>()
        for (rec in recommendations) {
            val candidateKey = "theme:${rec.kind.name}"
            val existing = db.anchorDao().getByCandidateKey(candidateKey)
            val anchorId: String
            if (existing == null) {
                anchorId = UUID.randomUUID().toString()
                val cover = pickCover(rec.photoIds, activeAnnByPhoto.mapKeys { it.key }, candidates)
                db.anchorDao().insertIgnore(
                    AnchorEntity(
                        anchorId = anchorId,
                        kind = "THEME",
                        candidateKey = candidateKey,
                        phase = null,
                        primaryCity = home.name,
                        destLat = null,
                        destLon = null,
                        title = rec.title,
                        summary = null,
                        startEpochMs = null,
                        endEpochMs = null,
                        lastAwayEpochMs = null,
                        graceUntilEpochMs = null,
                        signalAtEpochMs = null,
                        generationReason = rec.generationReason,
                        perspective = com.swc.memoryanchor.contract.RecapPerspective.COMPREHENSIVE.name,
                        dataOrigin = DataOriginTag.REAL_ALBUM.name,
                        rev = 1L,
                        publishedRev = null,
                        coverPhotoId = cover,
                        actualTimeSpanLabel = rec.actualTimeSpanLabel,
                        isColdStartFallback = rec.isColdStartFallback
                    )
                )
            } else {
                anchorId = existing.anchorId
                db.anchorDao().updateThemeMeta(
                    anchorId, rec.title, rec.generationReason, rec.actualTimeSpanLabel, rec.isColdStartFallback
                )
                if (existing.coverPhotoId == null) {
                    db.anchorDao().updateCover(anchorId, pickCover(rec.photoIds, activeAnnByPhoto, candidates))
                }
            }

            // 成员幂等重铺：先清不在本轮名单的，再 INSERT IGNORE 本轮成员
            db.anchorDao().removeMembersNotIn(anchorId, rec.photoIds)
            db.anchorDao().insertMembers(
                rec.photoIds.mapIndexed { index, photoId ->
                    AnchorMemberEntity(
                        anchorId = anchorId,
                        photoId = photoId,
                        rankScore = (rec.photoIds.size - index).toDouble(),
                        selectedReason = rec.kind.name,
                        isExcluded = false,
                        addedManually = false
                    )
                }
            )

            snapshots.add(
                ThemeCardSnapshot(
                    anchorId = anchorId,
                    kind = rec.kind,
                    title = rec.title,
                    photoIds = rec.photoIds,
                    coverPhotoId = rec.photoIds.firstOrNull(),
                    actualTimeSpanLabel = rec.actualTimeSpanLabel,
                    generationReason = rec.generationReason,
                    isColdStartFallback = rec.isColdStartFallback
                )
            )
        }
        return snapshots
    }

    /** 封面选 representative_score 最高的成员。 */
    private fun pickCover(
        photoIds: List<String>,
        annotations: Map<String, com.swc.memoryanchor.data.db.AnnotationEntity?>,
        candidates: List<ThemeCandidatePhoto>
    ): String? {
        val byId = candidates.associateBy { it.photoId }
        return photoIds.maxByOrNull { id ->
            annotations[id]?.representativeScore ?: byId[id]?.annotation?.representativeScore ?: 0.0
        } ?: photoIds.firstOrNull()
    }
}

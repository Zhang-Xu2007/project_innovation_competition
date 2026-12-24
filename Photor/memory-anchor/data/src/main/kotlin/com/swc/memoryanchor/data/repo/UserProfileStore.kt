package com.swc.memoryanchor.data.repo

import com.swc.memoryanchor.contract.GeoPoint
import com.swc.memoryanchor.contract.RecapStyle
import com.swc.memoryanchor.core.UserProfilePort
import com.swc.memoryanchor.core.UserProfileSnapshot
import com.swc.memoryanchor.core.UploadPolicy
import com.swc.memoryanchor.data.db.FeedbackEntity
import com.swc.memoryanchor.data.db.MemoryAnchorDatabase
import com.swc.memoryanchor.data.db.PhotoPeopleNoteEntity
import androidx.room.withTransaction
import com.swc.memoryanchor.data.prefs.MemoryAnchorSettingsStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import java.util.UUID

/**
 * UserProfilePort 落地（§3.1 三分界）：
 * - homeCity 系列、preferredStyle、interestResetAt 来自 DataStore（标量唯一真源）；
 * - topicWeights 严格由 feedback 表按 interestResetAt 窗口动态聚合，不落第二份副本；
 * - peopleAliases 由 photo_people_note 聚合（v1 简化：label 到 [label] 恒等映射，
 *   别名归并交互属 P2 能力，此处记录取舍）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class RoomUserProfileStore(
    private val db: MemoryAnchorDatabase,
    private val settings: MemoryAnchorSettingsStore,
    private val clock: () -> Long = System::currentTimeMillis
) : UserProfilePort {

    override fun observe(): Flow<UserProfileSnapshot> {
        val homeCity = settings.observeHomeCity()
        val style = settings.observePreferredStyle()
        val topicWeights: Flow<Map<String, Double>> = settings.observeInterestResetAt()
            .flatMapLatest { resetAt -> db.feedbackDao().observeSince(resetAt) }
            .map { list ->
                list.groupBy { it.topic }
                    .mapValues { entry -> entry.value.sumOf { it.weight } }
            }
        val peopleAliases: Flow<Map<String, List<String>>> = db.photoDao().observeDistinctLabels()
            .map { labels -> labels.associateWith { listOf(it) } }
        return combine(homeCity, style, topicWeights, peopleAliases) { home, s, weights, aliases ->
            UserProfileSnapshot(
                homeCityName = home.name,
                homeCityCenter = if (home.lat != null && home.lon != null) GeoPoint(home.lat, home.lon) else null,
                isHomeCityManual = home.isManual,
                preferredStyle = s,
                topicWeights = weights,
                peopleAliases = aliases
            )
        }.distinctUntilChanged()
    }

    override suspend fun setHomeCity(cityName: String?, center: GeoPoint?, isManual: Boolean) {
        settings.setHomeCity(cityName, center?.latitude, center?.longitude, isManual)
    }

    override suspend fun setPreferredStyle(style: RecapStyle) {
        settings.setPreferredStyle(style)
    }

    override suspend fun setPeopleNotes(photoId: String, labels: List<String>) {
        val now = clock()
        db.withTransaction {
            db.photoDao().clearPeopleNotes(photoId)
            db.photoDao().insertPeopleNotes(
                labels.distinct().map { PhotoPeopleNoteEntity(photoId, it, now) }
            )
        }
    }

    override suspend fun recordFeedback(
        opId: String,
        anchorId: String?,
        photoId: String?,
        topic: String,
        action: String,
        weight: Double
    ) {
        db.feedbackDao().insertIgnore(
            FeedbackEntity(
                opId = opId.ifBlank { UUID.randomUUID().toString() },
                anchorId = anchorId,
                photoId = photoId,
                topic = topic,
                action = action,
                weight = weight,
                createdAtEpochMs = clock()
            )
        )
    }

    override suspend fun resetImplicitInterests() {
        settings.setInterestResetAt(clock())
    }
}

/** UploadPolicy 落地：授权标量存 DataStore；MVP 按全局开关裁决，不做逐图覆写。 */
internal class DataStoreUploadPolicy(
    private val settings: MemoryAnchorSettingsStore
) : UploadPolicy {

    override fun observeConsentGranted(): Flow<Boolean> = settings.observeCloudUploadConsent()

    override suspend fun canUploadForAnalysis(photoId: String): Boolean =
        settings.observeCloudUploadConsent().first()

    override suspend fun setConsentGranted(granted: Boolean) {
        settings.setCloudUploadConsent(granted)
    }
}

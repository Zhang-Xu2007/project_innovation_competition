package com.swc.memoryanchor.data.repo

import androidx.room.withTransaction
import com.swc.memoryanchor.contract.LocationSource
import com.swc.memoryanchor.core.TripPhase
import com.swc.memoryanchor.core.TripSignal
import com.swc.memoryanchor.core.UserEditKeys
import com.swc.memoryanchor.data.db.MemoryAnchorDatabase
import com.swc.memoryanchor.data.db.PlaceFixEntity
import com.swc.memoryanchor.data.db.UserEditEntity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import java.util.UUID

/**
 * 面向 :feature 的只读锚点查询与修订入口。
 * data 模块的 Room Entity/DAO 全部 internal，此类是首页/详情列表投影的唯一公开出口。
 */
class AnchorQueryRepository internal constructor(
    private val db: MemoryAnchorDatabase,
    private val anchorStore: RoomAnchorStore,
    private val clock: () -> Long = System::currentTimeMillis
) {

    data class AnchorSummary(
        val anchorId: String,
        val kind: String, // THEME / EVENT
        val phase: TripPhase?,
        val title: String,
        val summary: String?,
        val primaryCity: String?,
        val coverPhotoId: String?,
        val coverUri: String?,
        val startEpochMs: Long?,
        val endEpochMs: Long?,
        val rev: Long,
        val publishedRev: Long?,
        val generationReason: String,
        val actualTimeSpanLabel: String?,
        val isColdStartFallback: Boolean,
        val memberCount: Int,
        val hasActiveRecapJob: Boolean
    )

    /** 观察某类（THEME/EVENT）锚点摘要列表，首页两级流的数据源。 */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeAnchorSummaries(kind: String): Flow<List<AnchorSummary>> {
        return combine(
            db.anchorDao().observeByKind(kind),
            db.photoDao().observeAllActive()
        ) { anchors, _ ->
            anchors.map { row -> toSummary(row) }
        }
    }

    private suspend fun toSummary(row: com.swc.memoryanchor.data.db.AnchorEntity): AnchorSummary {
        val members = db.anchorDao().getMembers(row.anchorId)
        val coverUri = row.coverPhotoId?.let { coverId ->
            db.photoDao().getSourceRefs(coverId).firstOrNull()?.uri
        }
        val activeJobs = if (row.kind == "EVENT") {
            db.backgroundJobDao().getPendingRecapJobs(row.anchorId).isNotEmpty()
        } else false
        return AnchorSummary(
            anchorId = row.anchorId,
            kind = row.kind,
            phase = row.phase?.let { runCatching { TripPhase.valueOf(it) }.getOrNull() },
            title = row.title,
            summary = row.summary,
            primaryCity = row.primaryCity,
            coverPhotoId = row.coverPhotoId,
            coverUri = coverUri,
            startEpochMs = row.startEpochMs,
            endEpochMs = row.endEpochMs,
            rev = row.rev,
            publishedRev = row.publishedRev,
            generationReason = row.generationReason,
            actualTimeSpanLabel = row.actualTimeSpanLabel,
            isColdStartFallback = row.isColdStartFallback,
            memberCount = members.count { !it.isExcluded },
            hasActiveRecapJob = activeJobs
        )
    }

    /** 用户触发「生成回顾」：IN_PROGRESS 转 PENDING_FINISH 并排产；PENDING_FINISH 复用/重排产。 */
    suspend fun requestGenerateRecap(anchorId: String): Boolean {
        val current = anchorStore.readTripState(anchorId) ?: return false
        return anchorStore.applySignal(
            anchorId = anchorId,
            expectedRev = current.first,
            opId = "reqgen-$anchorId-${clock()}",
            signal = TripSignal.RequestGenerate
        )
    }

    /** 用户点「还在继续」：授予 36h 宽限（PENDING_FINISH → IN_PROGRESS）。 */
    suspend fun continueTrip(anchorId: String): Boolean {
        val current = anchorStore.readTripState(anchorId) ?: return false
        return anchorStore.applySignal(
            anchorId = anchorId,
            expectedRev = current.first,
            opId = "continue-$anchorId-${clock()}",
            signal = TripSignal.ContinueTrip(clock())
        )
    }

    /** 显式追加漏图：COMPLETED 保持 COMPLETED 局部重排，绝不自动重开（§3.3③）。 */
    suspend fun appendPhotos(anchorId: String, photoIds: Set<String>): Boolean {
        val current = anchorStore.readTripState(anchorId) ?: return false
        return anchorStore.applySignal(
            anchorId = anchorId,
            expectedRev = current.first,
            opId = "append-$anchorId-${clock()}-${photoIds.hashCode()}",
            signal = TripSignal.AppendPhotos(photoIds)
        )
    }

    /** MA-07 人工修订：以稳定逻辑键附着 user_edit，跨 AI 重排保留（P1-3）。 */
    suspend fun applyUserEdit(
        anchorId: String,
        targetKey: String,
        field: String,
        value: String?,
        hidden: Boolean
    ) {
        val editId = UUID.randomUUID().toString()
        db.anchorDao().upsertUserEdit(
            UserEditEntity(
                editId = editId,
                anchorId = anchorId,
                targetKey = targetKey,
                field = field,
                value = value,
                isHidden = hidden,
                isOrphaned = false,
                rev = 1L,
                updatedAtEpochMs = clock()
            )
        )
    }

    /** 局部重排后的修订对位：命中→对位，落空→孤立进待确认区（绝不静默丢失）。 */
    suspend fun realignUserEdits(anchorId: String, presentTargetKeys: Set<String>) {
        val edits = db.anchorDao().observeUserEdits(anchorId).first()
        val records = edits.map {
            UserEditKeys.EditRecord(it.editId, it.targetKey, it.field, it.value, it.isHidden)
        }
        db.withTransaction {
            for (result in UserEditKeys.realign(records, presentTargetKeys)) {
                db.anchorDao().markEditOrphaned(
                    result.editId,
                    orphaned = result.outcome == UserEditKeys.AlignmentOutcome.ORPHANED
                )
            }
        }
    }

    /** 章节逻辑键辅助（feature 层编辑章节时对齐用）。 */
    fun sectionTargetKey(localDay: String?, daySlot: String): String =
        UserEditKeys.sectionKey(localDay, daySlot)

    /** 查询某照片当前的源 URI（详情页渲染用）。 */
    suspend fun resolvePhotoUri(photoId: String): String? =
        db.photoDao().getSourceRefs(photoId).firstOrNull()?.uri

    /**
     * MA-07 Tier 3 人工改写地点：写入 is_locked_by_user=true 的 place_fix，
     * 后续任何重扫或迟到 AI 回包均禁止覆盖（§3.3①-4）。city/poi 传空字符串视为清空。
     */
    suspend fun overridePhotoLocation(
        photoId: String,
        city: String?,
        poiName: String?,
        district: String? = null
    ) {
        val existing = db.photoDao().getPlaceFix(photoId)
        db.photoDao().upsertPlaceFix(
            PlaceFixEntity(
                photoId = photoId,
                neighborPhotoId = existing?.neighborPhotoId,
                city = city?.ifBlank { null },
                district = district?.ifBlank { null },
                poi = poiName?.ifBlank { null },
                locationSource = LocationSource.USER_OVERRIDE.name,
                confidence = 1.0,
                isLockedByUser = true,
                rev = (existing?.rev ?: 0L) + 1
            )
        )
    }

    /** 单图页主动清空地点（仍视为人工锁定，空值锁定）。 */
    suspend fun clearPhotoLocation(photoId: String) = overridePhotoLocation(photoId, null, null)

    /** 设置锚点封面图。 */
    suspend fun setCoverPhoto(anchorId: String, photoId: String) {
        db.anchorDao().updateCover(anchorId, photoId)
    }

    /** 从锚点移除照片（成员软排除，保留行以维持审计轨迹）。 */
    suspend fun excludePhotoFromAnchor(anchorId: String, photoId: String) {
        db.anchorDao().removeMembers(anchorId, listOf(photoId))
    }

    /** 主题卡/事件成员清单（含排序分），详情页投影用。 */
    suspend fun getAnchorMemberPhotoIds(anchorId: String): List<String> =
        db.anchorDao().getMembers(anchorId).filter { !it.isExcluded }
            .sortedByDescending { it.rankScore }.map { it.photoId }
}

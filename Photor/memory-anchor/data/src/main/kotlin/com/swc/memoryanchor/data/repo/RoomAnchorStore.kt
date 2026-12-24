package com.swc.memoryanchor.data.repo

import kotlinx.serialization.encodeToString
import androidx.room.withTransaction
import com.swc.memoryanchor.contract.AnchorPackageType
import com.swc.memoryanchor.contract.AnchorPhoto
import com.swc.memoryanchor.contract.DataOriginTag
import com.swc.memoryanchor.contract.DaySlot
import com.swc.memoryanchor.contract.GeoPoint
import com.swc.memoryanchor.contract.LocationSource
import com.swc.memoryanchor.contract.MemoryAnchorPackage
import com.swc.memoryanchor.contract.PhotoAnnotation
import com.swc.memoryanchor.contract.RecapChapter
import com.swc.memoryanchor.contract.RecapPerspective
import com.swc.memoryanchor.contract.ResolvedLocation
import com.swc.memoryanchor.contract.TimeSource
import com.swc.memoryanchor.contract.TrailStop
import com.swc.memoryanchor.contract.UserRevision
import com.swc.memoryanchor.core.AnchorStore
import com.swc.memoryanchor.core.GeoMath
import com.swc.memoryanchor.core.TripLifecycleEngine
import com.swc.memoryanchor.core.TripPhase
import com.swc.memoryanchor.core.TripSignal
import com.swc.memoryanchor.core.TripState
import com.swc.memoryanchor.data.db.AnchorEntity
import com.swc.memoryanchor.data.db.AnchorMemberEntity
import com.swc.memoryanchor.data.db.BackgroundJobEntity
import com.swc.memoryanchor.data.db.MemoryAnchorDatabase
import com.swc.memoryanchor.data.db.RecapSectionEntity
import com.swc.memoryanchor.data.db.SectionPhotoEntity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import java.util.UUID

/**
 * AnchorStore 落地（§3.3③）：
 * - applySignal：乐观锁重试循环 —— 每轮从事务内重读 anchor 行重建 TripState，
 *   交给 core 的 TripLifecycleEngine 纯函数裁决，UPDATE…WHERE rev=? 命中 0 行即重读重判。
 *   成员增补 / 生成任务登记 / 成稿原子发布全部与 rev 递增同事务提交。
 * - expectedRev 语义：调用方持有的版本信念，首轮不符时仍以最新行重判（引擎内部
 *   RecapReady.expectedRev 才是迟到成稿的真正防线）；连续 4 轮抢锁失败返回 false。
 * - opId 进程内去重替代 command_log（§4 表裁剪决策）。
 * - observePackage：六路 Flow 合并投影出只读 MemoryAnchorPackage，UI 与导出共用同一组装。
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class RoomAnchorStore(
    private val db: MemoryAnchorDatabase,
    private val engine: TripLifecycleEngine = TripLifecycleEngine(),
    private val clock: () -> Long = System::currentTimeMillis
) : AnchorStore {

    companion object {
        private const val MAX_LOCK_RETRIES = 4
        internal const val JOB_KIND_RECAP = "RECAP_COMPOSE"
        internal fun recapJobKey(anchorId: String, rev: Long) = "recap:$anchorId:rev$rev"
    }

    private val seenOpIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    override suspend fun applySignal(
        anchorId: String,
        expectedRev: Long,
        opId: String,
        signal: TripSignal
    ): Boolean {
        if (opId.isNotBlank() && !seenOpIds.add(opId)) return true // 重放进程内幂等
        repeat(MAX_LOCK_RETRIES) {
            val applied = db.withTransaction {
                val row = db.anchorDao().getById(anchorId) ?: return@withTransaction false
                val state = row.toTripState()
                val change = engine.decide(state, signal) ?: return@withTransaction true // 无操作即消费

                val draft = change.publishRecap
                val updated = db.anchorDao().updateWithOptimisticLock(
                    anchorId = anchorId,
                    expectedRev = row.rev,
                    newRev = change.next.rev,
                    phase = change.next.phase.name,
                    lastAwayEpochMs = change.next.lastAwayEpochMs.takeIf { it > 0L } ?: row.lastAwayEpochMs,
                    graceUntilEpochMs = change.next.graceUntilEpochMs,
                    publishedRev = if (draft != null) change.next.rev else row.publishedRev,
                    endEpochMs = if (draft != null) clock() else row.endEpochMs,
                    title = draft?.title ?: row.title,
                    summary = draft?.summary ?: row.summary
                )
                if (updated == 0) return@withTransaction false // 版本漂移 → 重读重判

                // 成员增补（幂等 INSERT IGNORE）
                if (change.addPhotoIds.isNotEmpty()) {
                    db.anchorDao().insertMembers(
                        change.addPhotoIds.map { photoId ->
                            AnchorMemberEntity(
                                anchorId = anchorId,
                                photoId = photoId,
                                rankScore = 0.0,
                                selectedReason = "trip-signal",
                                isExcluded = false,
                                addedManually = signal is TripSignal.AppendPhotos
                            )
                        }
                    )
                }

                // 生成任务登记（绑 expectedRev = 排产时的 rev；双击复用活跃任务靠 INSERT IGNORE）
                if (change.enqueueRecapJob) {
                    db.backgroundJobDao().insertIgnore(
                        BackgroundJobEntity(
                            jobKey = recapJobKey(anchorId, change.next.rev),
                            photoId = null,
                            anchorId = anchorId,
                            jobKind = JOB_KIND_RECAP,
                            inputRev = change.next.rev,
                            payloadJson = null,
                            state = "PENDING",
                            leaseUntilEpochMs = null,
                            leaseToken = null,
                            attempt = 0,
                            nextRunEpochMs = clock(),
                            lastError = null
                        )
                    )
                }

                // 成稿原子发布：章节整体替换与 rev 推进同事务
                if (draft != null) {
                    db.anchorDao().deleteSectionPhotosForAnchor(anchorId)
                    db.anchorDao().deleteSectionsForAnchor(anchorId)
                    val sections = draft.chapters.mapIndexed { index, chapter ->
                        RecapSectionEntity(
                            sectionId = chapter.chapterId.ifBlank { "$anchorId-section-$index" },
                            anchorId = anchorId,
                            localDay = chapter.localDay,
                            daySlot = chapter.daySlot.name,
                            ordinal = index,
                            heading = chapter.heading,
                            narrative = chapter.prose,
                            poeticQuote = chapter.poeticQuote,
                            tagsJson = json.encodeToString(chapter.tags),
                            inputDigest = ""
                        )
                    }
                    db.anchorDao().insertSections(sections)
                    val sectionPhotos = draft.chapters.flatMapIndexed { index, chapter ->
                        val sectionId = sections[index].sectionId
                        chapter.photoIds.mapIndexedNotNull { ord, photoId ->
                            SectionPhotoEntity(sectionId = sectionId, photoId = photoId, ordinal = ord)
                        }
                    }
                    if (sectionPhotos.isNotEmpty()) db.anchorDao().insertSectionPhotos(sectionPhotos)
                }
                true
            }
            if (applied) return true
        }
        return false
    }

    private data class AnchorGraphSlice(
        val anchor: AnchorEntity?,
        val members: List<AnchorMemberEntity>,
        val sections: List<RecapSectionEntity>,
        val sectionPhotos: List<SectionPhotoEntity>,
        val edits: List<com.swc.memoryanchor.data.db.UserEditEntity>
    )

    override fun observePackage(anchorId: String): Flow<MemoryAnchorPackage?> {
        val anchorDao = db.anchorDao()
        // 5 路类型化 combine 聚合锚点图，再与全局照片流合并（任一路失效触发整包重投影）。
        val sliceFlow = combine(
            anchorDao.observeById(anchorId),
            anchorDao.observeMembers(anchorId),
            anchorDao.observeSections(anchorId),
            anchorDao.observeSectionPhotos(anchorId),
            anchorDao.observeUserEdits(anchorId)
        ) { anchor, members, sections, sectionPhotos, edits ->
            AnchorGraphSlice(anchor, members, sections, sectionPhotos, edits)
        }
        return combine(sliceFlow, db.photoDao().observeAllActive()) { slice, photos ->
            val anchor = slice.anchor ?: return@combine null
            buildPackage(anchor, slice.members, slice.sections, slice.sectionPhotos, slice.edits, photos)
        }
    }

    private suspend fun buildPackage(
        anchor: AnchorEntity,
        members: List<AnchorMemberEntity>,
        sections: List<RecapSectionEntity>,
        sectionPhotos: List<SectionPhotoEntity>,
        edits: List<com.swc.memoryanchor.data.db.UserEditEntity>,
        allPhotos: List<com.swc.memoryanchor.data.db.PhotoEntity>
    ): MemoryAnchorPackage {
        val photoDao = db.photoDao()
        val visibleMembers = members.filter { !it.isExcluded }
        val memberPhotoIds = visibleMembers.map { it.photoId }
        val photoById = allPhotos.associateBy { it.photoId }
        val annotations = photoDao.getAnnotationsFor(memberPhotoIds)
        val activeAnnotationByPhoto = annotations.associateBy { it.annotationKey }
        val placeFixes = memberPhotoIds.mapNotNull { photoDao.getPlaceFix(it) }.associateBy { it.photoId }
        val sourceRefs = photoDao.getSourceRefsFor(memberPhotoIds).groupBy { it.photoId }
        val peopleNotes = memberPhotoIds.associateWith { photoDao.getPeopleLabels(it) }

        fun parseTags(tagsJson: String): List<String> = AnnotationTagsCodec.decodeStringList(tagsJson)

        fun toAnnotation(entity: com.swc.memoryanchor.data.db.AnnotationEntity): PhotoAnnotation =
            AnnotationTagsCodec.decode(entity)

        val anchorPhotos = visibleMembers.mapNotNull { member ->
            val photo = photoById[member.photoId] ?: return@mapNotNull null
            val fix = placeFixes[member.photoId]
            val activeAnn = photo.activeAnnotationKey?.let { activeAnnotationByPhoto[it] }
            AnchorPhoto(
                photoId = photo.photoId,
                uri = sourceRefs[photo.photoId]?.firstOrNull()?.uri ?: "",
                takenAtEpochMs = photo.takenAtEpochMs,
                zoneId = photo.zoneId,
                timeSource = runCatching { TimeSource.valueOf(photo.timeSource) }.getOrDefault(TimeSource.UNKNOWN),
                pointWgs84 = if (photo.rawLatWgs84 != null && photo.rawLonWgs84 != null) {
                    GeoPoint(photo.rawLatWgs84, photo.rawLonWgs84)
                } else null,
                location = fix?.let {
                    ResolvedLocation(
                        city = it.city,
                        district = it.district,
                        poiName = it.poi,
                        source = runCatching { LocationSource.valueOf(it.locationSource) }
                            .getOrDefault(LocationSource.UNKNOWN),
                        confidence = it.confidence,
                        isLockedByUser = it.isLockedByUser
                    )
                },
                peopleNotes = peopleNotes[member.photoId] ?: emptyList(),
                annotation = activeAnn?.let { toAnnotation(it) },
                selectedReason = member.selectedReason
            )
        }

        val photosBySection = sectionPhotos.groupBy { it.sectionId }
        val chapters = sections.sortedBy { it.ordinal }.map { section ->
            RecapChapter(
                chapterId = section.sectionId,
                localDay = section.localDay,
                daySlot = runCatching { DaySlot.valueOf(section.daySlot) }.getOrDefault(DaySlot.UNDATED),
                heading = section.heading,
                photoIds = photosBySection[section.sectionId].orEmpty().sortedBy { it.ordinal }.map { it.photoId },
                prose = section.narrative,
                poeticQuote = section.poeticQuote,
                tags = parseTags(section.tagsJson),
                insights = emptyList() // v1：知识富化快照经 MA-06 单独链路，MVP 不内嵌章节
            )
        }

        // 足迹：成员坐标贪心聚类（§6.2 入库恒为 WGS-84）
        val located = anchorPhotos.filter { it.pointWgs84 != null }
            .sortedBy { it.takenAtEpochMs ?: Long.MAX_VALUE }
        val clusters = GeoMath.cluster(located.mapNotNull { it.pointWgs84 }, radiusKm = 0.5)
        val trail = clusters.mapIndexed { index, clusterPoints ->
            val memberPhotos = located.filter { p ->
                clusterPoints.any { it.latitude == p.pointWgs84?.latitude && it.longitude == p.pointWgs84?.longitude }
            }
            val center = GeoPoint(
                clusterPoints.sumOf { it.latitude } / clusterPoints.size,
                clusterPoints.sumOf { it.longitude } / clusterPoints.size
            )
            TrailStop(
                stopId = "${anchor.anchorId}-stop-$index",
                sequenceNumber = index,
                label = memberPhotos.firstNotNullOfOrNull { it.location?.poiName ?: it.location?.city } ?: "途经点",
                pointWgs84 = center,
                photoIds = memberPhotos.map { it.photoId },
                firstVisitedEpochMs = memberPhotos.mapNotNull { it.takenAtEpochMs }.minOrNull()
            )
        }

        return MemoryAnchorPackage(
            anchorId = anchor.anchorId,
            revision = anchor.rev,
            type = if (anchor.kind == "THEME") AnchorPackageType.THEME_CARD else AnchorPackageType.EVENT_RECAP,
            dataOrigin = runCatching { DataOriginTag.valueOf(anchor.dataOrigin) }.getOrDefault(DataOriginTag.REAL_ALBUM),
            title = anchor.title,
            summary = anchor.summary,
            coverPhotoId = anchor.coverPhotoId,
            perspective = runCatching { RecapPerspective.valueOf(anchor.perspective) }
                .getOrDefault(RecapPerspective.COMPREHENSIVE),
            startEpochMs = anchor.startEpochMs,
            endEpochMs = anchor.endEpochMs,
            trail = trail,
            photos = anchorPhotos,
            chapters = chapters,
            userEdits = edits.map {
                UserRevision(targetKey = it.targetKey, field = it.field, finalValue = it.value, hidden = it.isHidden)
            }
        )
    }

    private fun AnchorEntity.toTripState(): TripState = TripState(
        phase = runCatching { TripPhase.valueOf(phase ?: "") }.getOrDefault(TripPhase.IN_PROGRESS),
        rev = rev,
        destinationCenter = if (destLat != null && destLon != null) {
            GeoMath.sanitizeWgs84(GeoPoint(destLat, destLon))
        } else null,
        lastAwayEpochMs = lastAwayEpochMs ?: 0L,
        graceUntilEpochMs = graceUntilEpochMs ?: 0L
    )

    /** 供编排层读取当前行程状态（事件聚类/前台 Tick 用）。 */
    suspend fun readTripState(anchorId: String): Pair<Long, TripState>? =
        db.anchorDao().getById(anchorId)?.let { it.rev to it.toTripState() }
}

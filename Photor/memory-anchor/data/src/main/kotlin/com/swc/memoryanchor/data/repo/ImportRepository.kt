package com.swc.memoryanchor.data.repo

import androidx.room.withTransaction
import com.swc.memoryanchor.contract.DataOriginTag
import com.swc.memoryanchor.contract.GeoPoint
import com.swc.memoryanchor.contract.LocationSource
import com.swc.memoryanchor.core.GeoMath
import com.swc.memoryanchor.core.LocationInheritance
import com.swc.memoryanchor.core.RawPhotoItem
import com.swc.memoryanchor.core.SegmentablePhoto
import com.swc.memoryanchor.core.TripPhotoClass
import com.swc.memoryanchor.core.TripSegmentation
import com.swc.memoryanchor.core.TripSignal
import com.swc.memoryanchor.core.TripSignalClassifier
import com.swc.memoryanchor.data.db.AnchorEntity
import com.swc.memoryanchor.data.db.AnchorMemberEntity
import com.swc.memoryanchor.data.db.BackgroundJobEntity
import com.swc.memoryanchor.data.db.MemoryAnchorDatabase
import com.swc.memoryanchor.data.db.PhotoEntity
import com.swc.memoryanchor.data.db.PlaceFixEntity
import com.swc.memoryanchor.data.db.SourceRefEntity
import com.swc.memoryanchor.data.prefs.MemoryAnchorSettingsStore
import kotlinx.coroutines.flow.first
import java.util.UUID

/**
 * MA-01/MA-03 导入编排（仓库层 UseCase 落地）：
 *
 * 1. 去重（P1-1）：(volume, mediaStoreId) 优先，缺失退化 contentHash（剥离 EXIF-APP1 的 SHA-256，
 *    由 PhotoSource 在读取时算好）。
 * 2. 坐标净化：(0,0)/越界一律置空转兜底（GeoMath.sanitizeWgs84；Room trigger 做兜底硬拒收）。
 * 3. 同事务落库 photo + source_ref + 登记 PHOTO_ANNOTATE 后台任务；事务提交成功后推进 DataStore 游标。
 * 4. Tier 2a 邻片继承：±2h 可信实拍邻片、多城市冲突不继承、继承坐标绝不参与返乡判断（链式传染禁止）。
 * 5. 事件聚类：全量排序分段 → 新段建锚 IN_PROGRESS（历史批静默到期立即 Tick 收尾进 PENDING_FINISH）
 *    → 既有锚仅成员增补（绝不自动重开 COMPLETED）。
 */
class ImportRepository internal constructor(
    private val db: MemoryAnchorDatabase,
    private val settings: MemoryAnchorSettingsStore,
    private val anchorStore: RoomAnchorStore,
    private val clock: () -> Long = System::currentTimeMillis
) {

    companion object {
        internal fun eventKey(ids:Set<String>,title:String?):String {
            require(ids.isNotEmpty())
            val content=ids.sorted().joinToString("|")+"#"+title.orEmpty().trim()
            return "manual:"+java.security.MessageDigest.getInstance("SHA-256")
                .digest(content.toByteArray()).joinToString("") { "%02x".format(it) }
        }
        internal const val JOB_KIND_ANNOTATE = "PHOTO_ANNOTATE"
        internal fun annotateJobKey(photoId: String) = "annotate:$photoId"
    }

    data class ImportOutcome(
        val insertedPhotoIds: List<String>,
        val skippedDuplicates: Int,
        val totalItems: Int, val selectedIds:List<String> = insertedPhotoIds
    )

    /** 批量导入入口。幂等：同 (volume, mediaStoreId)/哈希重复导入不产生重复行与重复任务。 */
    suspend fun importBatch(
        items: List<RawPhotoItem>,
        dataOrigin: DataOriginTag = DataOriginTag.REAL_ALBUM,
        volumeForCursor: String? = null
    ): ImportOutcome {
        val now = clock()
        val selected=linkedSetOf<String>()
        val inserted = mutableListOf<String>()
        var duplicates = 0
        var maxGeneration: Long? = null

        for (item in items) {
            val volume = item.volume
            val mediaStoreId = item.mediaStoreId
            val generation = item.generation
            // ── 去重键优先级：source_ref(volume, mediaStoreId) → content_hash ──
            val existingByMediaKey = if (volume != null && mediaStoreId != null) {
                db.photoDao().getByVolumeMediaId(volume, mediaStoreId)
            } else null
            val existingByHash = existingByMediaKey ?: db.photoDao().getByContentHash(item.contentHash)
            if (existingByHash != null) {
                selected+=existingByHash.photoId
                duplicates++
                // 跨通道合并：同一照片的新 URI 仍补记 source_ref（INSERT IGNORE 幂等）
                db.photoDao().insertSourceRef(
                    SourceRefEntity(
                        uri = item.uri,
                        photoId = existingByHash.photoId,
                        volume = volume,
                        mediaStoreId = mediaStoreId,
                        generation = generation,
                        accessState = "GRANTED",
                        mimeType = item.mimeType,
                        grantedAtEpochMs = now
                    )
                )
                if (generation != null) {
                    maxGeneration = maxOfNullable(maxGeneration, generation)
                }
                continue
            }

            val point = GeoMath.sanitizeWgs84(item.rawWgs84)
            val photoId = UUID.randomUUID().toString()
            val insertedRow = db.withTransaction {
                val rowId = db.photoDao().insertIgnore(
                    PhotoEntity(
                        photoId = photoId,
                        contentHash = item.contentHash,
                        takenAtEpochMs = item.takenAtEpochMs,
                        zoneId = item.zoneId,
                        timeSource = item.timeSource.name,
                        rawLatWgs84 = point?.latitude,
                        rawLonWgs84 = point?.longitude,
                        inputRev = 1L,
                        importedAtEpochMs = now,
                        isJunkExcluded = false,
                        activeAnnotationKey = null
                    )
                )
                if (rowId >= 0) {
                    db.photoDao().insertSourceRef(
                        SourceRefEntity(
                            uri = item.uri,
                            photoId = photoId,
                            volume = volume,
                            mediaStoreId = mediaStoreId,
                            generation = generation,
                            accessState = "GRANTED",
                            mimeType = item.mimeType,
                            grantedAtEpochMs = now
                        )
                    )
                    // 同事务登记云端加注任务（§3.3② 排空式调度的数据源）
                    db.backgroundJobDao().insertIgnore(
                        BackgroundJobEntity(
                            jobKey = annotateJobKey(photoId),
                            photoId = photoId,
                            anchorId = null,
                            jobKind = JOB_KIND_ANNOTATE,
                            inputRev = 1L,
                            payloadJson = null,
                            state = "PENDING",
                            leaseUntilEpochMs = null,
                            leaseToken = null,
                            attempt = 0,
                            nextRunEpochMs = now,
                            lastError = null
                        )
                    )
                    // 实拍 GPS 的 Tier 1 初始 place_fix（逆地理的城市/POI 由云端回包或后续链路补）
                    if (point != null) {
                        db.photoDao().upsertPlaceFix(
                            PlaceFixEntity(
                                photoId = photoId,
                                neighborPhotoId = null,
                                city = null,
                                district = null,
                                poi = null,
                                locationSource = LocationSource.EXIF_GPS.name,
                                confidence = 1.0,
                                isLockedByUser = false,
                                rev = 0L
                            )
                        )
                    }
                }
                rowId
            }
            if (insertedRow >= 0) {
                selected+=photoId
                inserted.add(photoId)
            } else {
                db.photoDao().getByContentHash(item.contentHash)?.let { selected+=it.photoId }
                duplicates++ // UNIQUE(content_hash) 并发碰撞
            }
            if (generation != null) {
                maxGeneration = maxOfNullable(maxGeneration, generation)
            }
        }

        // 游标推进严格在 Room 事务成功之后（§3.1）；崩溃重扫安全因导入幂等。
        if (volumeForCursor != null && maxGeneration != null) {
            settings.advanceMediaStoreCursor(volumeForCursor, maxGeneration!!)
        }

        if (inserted.isNotEmpty()) {
            runLocationInheritance(inserted)
            runTripEvaluation(dataOrigin)
        }

        return ImportOutcome(insertedPhotoIds = inserted, skippedDuplicates = duplicates, totalItems = items.size,selectedIds=selected.toList())
    }

    /**
     * Tier 2a 邻片继承（§3.3①-4）：仅对无坐标、未被人工锁定、尚无地点的照片生效。
     * NEIGHBOR_INHERITED 继承坐标绝不写入 photo.raw_* —— 隔离在 place_fix，绝不触发返乡判断。
     */
    private suspend fun runLocationInheritance(candidatePhotoIds: List<String>) {
        for (photoId in candidatePhotoIds) {
            val photo = db.photoDao().getById(photoId) ?: continue
            if (photo.rawLatWgs84 != null) continue // 有实拍坐标，无需继承
            val takenAt = photo.takenAtEpochMs ?: continue // 无拍摄时间无法定 ±2h 窗口
            val existingFix = db.photoDao().getPlaceFix(photoId)
            if (existingFix?.isLockedByUser == true) continue // 人工锁定，任何链路禁止覆盖
            if (existingFix != null && existingFix.locationSource != LocationSource.UNKNOWN.name) continue

            val windowStart = takenAt - LocationInheritance.WINDOW_MS
            val windowEnd = takenAt + LocationInheritance.WINDOW_MS
            val neighbors = db.photoDao().getTakenInWindow(photoId, windowStart, windowEnd)
            val candidates = neighbors.mapNotNull { neighbor ->
                val fix = db.photoDao().getPlaceFix(neighbor.photoId)
                val hasRealGps = neighbor.rawLatWgs84 != null
                val source = when {
                    fix != null -> runCatching { LocationSource.valueOf(fix.locationSource) }
                        .getOrDefault(LocationSource.UNKNOWN)
                    hasRealGps -> LocationSource.EXIF_GPS
                    else -> LocationSource.UNKNOWN
                }
                neighbor.takenAtEpochMs?.let {
                    LocationInheritance.NeighborCandidate(neighbor.photoId, it, fix?.city, source)
                }
            }

            val decision = LocationInheritance.decideInheritance(takenAt, candidates)
            if (decision.outcome == LocationInheritance.InheritanceOutcome.INHERIT) {
                db.photoDao().upsertPlaceFix(
                    PlaceFixEntity(
                        photoId = photoId,
                        neighborPhotoId = decision.fromPhotoId,
                        city = decision.city,
                        district = null,
                        poi = null,
                        locationSource = LocationSource.NEIGHBOR_INHERITED.name,
                        confidence = 0.6,
                        isLockedByUser = false,
                        rev = (existingFix?.rev ?: 0L) + 1
                    )
                )
            }
        }
    }

    /**
     * MA-03 事件聚类编排：
     * - 乱序防撕裂：全量照片先按 (takenAt nulls last, photoId) 排序再分段（TripSegmentation 纯函数）；
     * - 新行程段 → 建 EVENT 锚（UNIQUE candidate_key 幂等防重建），成员批量挂靠；
     *   末张异地照距今静默 ≥36h（历史批导入）立即 Tick 直达 PENDING_FINISH 并排产成稿；
     * - 既有 IN_PROGRESS 锚 → 增补异地成员（AwayPhotos 信号）；
     * - 实拍返乡照（RETURN_HOME 类）晚于锚末张异地照 → 触发 ReturnHome 收尾（继承地点绝不参与）。
     */
    internal suspend fun runTripEvaluation(origin:DataOriginTag=DataOriginTag.REAL_ALBUM) {
        val home = settings.observeHomeCity().first()
        val homePoint = if (origin == DataOriginTag.DEMO_FIXTURE) GeoPoint(39.9042,116.4074) else if (home.lat != null && home.lon != null) {
            GeoMath.sanitizeWgs84(GeoPoint(home.lat, home.lon))
        } else null

        val allPhotos = db.photoDao().getAllActive().filter {
            it.contentHash.contains("-demo-") == (origin==DataOriginTag.DEMO_FIXTURE)
        }
        if (allPhotos.isEmpty()) return
        val segmentable = allPhotos.map {
            SegmentablePhoto(
                photoId = it.photoId,
                takenAtEpochMs = it.takenAtEpochMs,
                pointWgs84 = if (it.rawLatWgs84 != null && it.rawLonWgs84 != null) {
                    GeoPoint(it.rawLatWgs84, it.rawLonWgs84)
                } else null
            )
        }

        // ── 分段建新锚 ──
        val segments = TripSegmentation.segmentTrips(segmentable, homePoint)
        val now = clock()
        for (segment in segments) {
            val firstPhotoId = segment.photoIds.firstOrNull() ?: continue
            val candidateKey = "event:$firstPhotoId"
            val existing = db.anchorDao().getByCandidateKey(candidateKey)
            if (existing == null) {
                val anchorId = UUID.randomUUID().toString()
                val firstTime = segment.firstAwayEpochMs
                val lastTime = segment.lastAwayEpochMs
                val created = db.anchorDao().insertIgnore(
                    AnchorEntity(
                        anchorId = anchorId,
                        kind = "EVENT",
                        candidateKey = candidateKey,
                        phase = com.swc.memoryanchor.core.TripPhase.IN_PROGRESS.name,
                        primaryCity = null,
                        destLat = null,
                        destLon = null,
                        title = "未命名行程",
                        summary = null,
                        startEpochMs = firstTime,
                        endEpochMs = null,
                        lastAwayEpochMs = lastTime,
                        graceUntilEpochMs = 0L,
                        signalAtEpochMs = null,
                        generationReason = "异地连拍自动聚类",
                        perspective = com.swc.memoryanchor.contract.RecapPerspective.COMPREHENSIVE.name,
                        dataOrigin = origin.name,
                        rev = 1L,
                        publishedRev = null,
                        coverPhotoId = firstPhotoId,
                        actualTimeSpanLabel = null,
                        isColdStartFallback = false
                    )
                )
                if (created >= 0) {
                    db.anchorDao().insertMembers(
                        segment.photoIds.map {
                            AnchorMemberEntity(anchorId, it, 0.0, "trip-segment", isExcluded = false, addedManually = false)
                        }
                    )
                    // 历史批导入：静默到期立即收尾并排产成稿（§3.3③ 信号 B 直达）
                    if (lastTime != null && now - lastTime >= 36L * 3_600_000L) {
                        anchorStore.applySignal(anchorId, 1L, "tick-$anchorId-$now", TripSignal.Tick(now))
                        anchorStore.applySignal(anchorId, 1L, "gen-$anchorId-$now", TripSignal.RequestGenerate)
                    }
                }
            } else if (existing.phase == com.swc.memoryanchor.core.TripPhase.IN_PROGRESS.name) {
                // 既有行程增补异地成员（迟到旧图延迟导入仅作成员增补）
                val currentMembers = db.anchorDao().getMembers(existing.anchorId).map { it.photoId }.toSet()
                val newIds = segment.photoIds.filter { it !in currentMembers }.toSet()
                if (newIds.isNotEmpty() && lastAwayOf(segment) != null) {
                    anchorStore.applySignal(
                        existing.anchorId,
                        existing.rev,
                        "away-${existing.anchorId}-${newIds.hashCode()}",
                        TripSignal.AwayPhotos(newIds, lastAwayOf(segment)!!)
                    )
                }
            }
        }

        // ── 返乡信号评估：实拍回归晚于末张异地照则收尾（NEIGHBOR_INHERITED 不参与）──
        val inProgress = db.anchorDao().getEventsInPhase(com.swc.memoryanchor.core.TripPhase.IN_PROGRESS.name)
        for (anchor in inProgress) {
            val lastAway = anchor.lastAwayEpochMs ?: continue
            val earliestReturn = allPhotos
                .filter { it.takenAtEpochMs != null && it.takenAtEpochMs > lastAway }
                .filter {
                    val point = if (it.rawLatWgs84 != null && it.rawLonWgs84 != null) {
                        GeoPoint(it.rawLatWgs84, it.rawLonWgs84)
                    } else null
                    TripSignalClassifier.classify(point, homePoint) == TripPhotoClass.RETURN_HOME
                }
                .minByOrNull { it.takenAtEpochMs!! }
            if (earliestReturn != null) {
                anchorStore.applySignal(
                    anchor.anchorId,
                    anchor.rev,
                    "return-${anchor.anchorId}-${earliestReturn.photoId}",
                    TripSignal.ReturnHome(earliestReturn.takenAtEpochMs!!)
                )
            }
        }
    }

    private fun lastAwayOf(segment: com.swc.memoryanchor.core.TripSegment): Long? = segment.lastAwayEpochMs

    /** 手动框选直达：单日无远行也可显式建事件并排产成稿（MA-03 兜底）。 */
    suspend fun manualCreateEvent(photoIds: Set<String>, title: String?): String {
        val sorted = photoIds.sorted()
        val firstPhotoId = sorted.first()
        val candidateKey = eventKey(photoIds,title)
        db.anchorDao().getByCandidateKey(candidateKey)?.let { return it.anchorId }
        val anchorId = UUID.randomUUID().toString()
        val times = sorted.mapNotNull { db.photoDao().getById(it)?.takenAtEpochMs }
        db.anchorDao().insertIgnore(
            AnchorEntity(
                anchorId = anchorId,
                kind = "EVENT",
                candidateKey = candidateKey,
                phase = com.swc.memoryanchor.core.TripPhase.IN_PROGRESS.name,
                primaryCity = null,
                destLat = null,
                destLon = null,
                title = title ?: "手动回忆",
                summary = null,
                startEpochMs = times.minOrNull(),
                endEpochMs = null,
                lastAwayEpochMs = times.maxOrNull(),
                graceUntilEpochMs = 0L,
                signalAtEpochMs = null,
                generationReason = "用户手动框选",
                perspective = com.swc.memoryanchor.contract.RecapPerspective.COMPREHENSIVE.name,
                dataOrigin = DataOriginTag.REAL_ALBUM.name,
                rev = 1L,
                publishedRev = null,
                coverPhotoId = firstPhotoId,
                actualTimeSpanLabel = null,
                isColdStartFallback = false
            )
        )
        db.anchorDao().insertMembers(
            sorted.map { AnchorMemberEntity(anchorId, it, 0.0, "manual-pick", isExcluded = false, addedManually = true) }
        )
        return anchorId
    }

    private fun maxOfNullable(a: Long?, b: Long): Long = if (a == null) b else maxOf(a, b)
}


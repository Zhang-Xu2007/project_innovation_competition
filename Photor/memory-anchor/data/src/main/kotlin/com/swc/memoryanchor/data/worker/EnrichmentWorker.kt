package com.swc.memoryanchor.data.worker

import android.content.Context
import androidx.room.withTransaction
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.swc.memoryanchor.contract.LocationSource
import com.swc.memoryanchor.core.AnnotationKey
import com.swc.memoryanchor.core.EventRecapComposer
import com.swc.memoryanchor.core.PhotoSource
import com.swc.memoryanchor.core.PhotoUnderstandingService
import com.swc.memoryanchor.core.RecapComposeInput
import com.swc.memoryanchor.contract.ResolvedLocation
import com.swc.memoryanchor.core.TripSignal
import com.swc.memoryanchor.core.UploadPolicy
import com.swc.memoryanchor.core.UserProfilePort
import com.swc.memoryanchor.core.VisionInput
import com.swc.memoryanchor.data.db.AnnotationEntity
import com.swc.memoryanchor.data.db.BackgroundJobEntity
import com.swc.memoryanchor.data.db.MemoryAnchorDatabase
import com.swc.memoryanchor.data.repo.AnnotationTagsCodec
import com.swc.memoryanchor.data.repo.ImportRepository
import com.swc.memoryanchor.data.repo.RoomAnchorStore
import kotlinx.coroutines.flow.first
import java.util.UUID

/**
 * Worker 依赖袋：全部由 MemoryAnchorDataFactory 装配后经 EnrichmentWorkerFactory 注入，
 * 模块内零 Application / 零 WorkManagerInitializer（P1-6）。
 */
class EnrichmentDeps internal constructor(
    internal val db: MemoryAnchorDatabase,
    internal val photoSource: PhotoSource,
    internal val understandingService: PhotoUnderstandingService,
    internal val recapComposer: EventRecapComposer,
    internal val uploadPolicy: UploadPolicy,
    internal val userProfile: UserProfilePort,
    internal val anchorStore: RoomAnchorStore,
    internal val namespace: String,
    internal val clock: () -> Long = System::currentTimeMillis
)

/**
 * 排空式加注/成稿 Worker（§3.3②，P1-5 简化版）。
 *
 * 取舍记录（相对架构全量设计）：
 * - 排空循环每轮最多处理 [MAX_JOBS_PER_RUN]=20 个任务即退出，余量靠下一次调度信号/前台补扫
 *   继续清空（全量设计为循环至队列空）；不在 Worker 内自我续链，规避长驻后台限制。
 * - 逐图加注（batch=1），不实现并发 2/每批 4 张的聚合上传；
 * - 端侧 ≤1024px 压缩去 EXIF 管线未实现 —— openThumbnailStream 直传原始字节，
 *   压缩属 feature 联调期任务（此处如实标注）。
 * - 租约 120s，失败指数退避（30s × 2^attempt，封顶 30min），超过 5 次标记 FAILED 可手动重试。
 */
class EnrichmentWorker(
    context: Context,
    params: WorkerParameters,
    private val deps: EnrichmentDeps
) : CoroutineWorker(context, params) {

    companion object {
        const val UNIQUE_WORK_NAME = "memory-anchor-enrichment-drain"
        private const val MAX_JOBS_PER_RUN = 20
        private const val LEASE_DURATION_MS = 120_000L
        private const val BASE_BACKOFF_MS = 30_000L
        private const val MAX_BACKOFF_MS = 30 * 60_000L
        private const val MAX_ATTEMPTS = 5

        /** 轻量调度信号：入库/回前台时调用，REPLACE 保证信号最新（排空在 Worker 内部完成）。 */
        fun enqueueDrain(context: Context) {
            val request = OneTimeWorkRequestBuilder<EnrichmentWorker>().build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(UNIQUE_WORK_NAME, ExistingWorkPolicy.REPLACE, request)
        }
    }

    override suspend fun doWork(): Result {
        var processed = 0
        while (processed < MAX_JOBS_PER_RUN) {
            val now = deps.clock()
            val candidate = deps.db.backgroundJobDao().getClaimable(now, limit = 1).firstOrNull()
                ?: break // 队列空 → 排空完成
            val leaseToken = UUID.randomUUID().toString()
            val claimed = deps.db.backgroundJobDao().claimLease(
                jobKey = candidate.jobKey,
                leaseToken = leaseToken,
                expectedToken = candidate.leaseToken,
                leaseUntilMs = now + LEASE_DURATION_MS,
                nowMs = now
            )
            if (claimed == 0) continue // 租约被抢，换下一个
            processJob(candidate, leaseToken)
            processed++
        }
        return Result.success()
    }

    private suspend fun processJob(job: BackgroundJobEntity, leaseToken: String) {
        when (job.jobKind) {
            ImportRepository.JOB_KIND_ANNOTATE -> processAnnotate(job, leaseToken)
            RoomAnchorStore.JOB_KIND_RECAP -> processRecap(job, leaseToken)
            else -> deps.db.backgroundJobDao().completeWithLease(job.jobKey, leaseToken) // 未知种类吞掉防死循环
        }
    }

    private suspend fun processAnnotate(job: BackgroundJobEntity, leaseToken: String) {
        val photoId = job.photoId
        if (photoId == null) {
            deps.db.backgroundJobDao().abandonWithLease(job.jobKey, leaseToken, "job missing photo_id")
            return
        }
        val photo = deps.db.photoDao().getById(photoId)
        if (photo == null) {
            deps.db.backgroundJobDao().completeWithLease(job.jobKey, leaseToken) // 照片已删，任务自然消亡
            return
        }
        // P1-2 授权闸门：未授权不失败计数，延后重试等用户决定
        if (!deps.uploadPolicy.canUploadForAnalysis(photoId)) {
            deps.db.backgroundJobDao().failWithLease(
                job.jobKey, leaseToken, deps.clock() + MAX_BACKOFF_MS, "cloud consent not granted"
            )
            return
        }
        val uri = deps.db.photoDao().getSourceRefs(photoId).firstOrNull()?.uri
        if (uri == null) {
            deps.db.backgroundJobDao().abandonWithLease(job.jobKey, leaseToken, "no source uri")
            return
        }
        val cityHint = deps.db.photoDao().getPlaceFix(photoId)?.city
        val annotationKey = AnnotationKey.compute(
            namespace = deps.namespace,
            contentHash = photo.contentHash,
            normalizedInputDigest = "${photo.contentHash}:${photo.inputRev}",
            modelVersion = "v1",
            promptVersion = "v1",
            schemaVersion = "1"
        )
        // 幂等短路径：注释已存在直接激活收尾
        if (deps.db.photoDao().getAnnotation(annotationKey) != null) {
            deps.db.photoDao().setActiveAnnotation(photoId, annotationKey)
            deps.db.backgroundJobDao().completeWithLease(job.jobKey, leaseToken)
            return
        }
        val bytes = runCatching {
            deps.photoSource.openThumbnailStream(uri).use { it.readBytes() }
        }.getOrNull()
        if (bytes == null || bytes.isEmpty()) {
            retryOrAbandon(job, leaseToken, "cannot read photo bytes")
            return
        }

        val result = deps.understandingService.annotateBatch(
            listOf(VisionInput(annotationKey, bytes, photo.takenAtEpochMs, cityHint))
        )
        val annotation = result.getOrNull()?.get(annotationKey)
        if (annotation == null) {
            retryOrAbandon(job, leaseToken, "annotate failed: ${result.exceptionOrNull()?.message ?: "missing key"}")
            return
        }
        // 租约校验下事务落库：回包逐图核对 lease_token 仍活跃（§3.3②）
        val now = deps.clock()
        deps.db.withTransaction {
            val current = deps.db.backgroundJobDao().getByKey(job.jobKey)
            if (current?.leaseToken != leaseToken) return@withTransaction // 租约已易主，丢弃回包
            deps.db.photoDao().insertAnnotation(
                AnnotationEntity(
                    annotationKey = annotationKey,
                    photoId = photoId,
                    modelVersion = "v1",
                    promptVersion = "v1",
                    schemaVersion = "1",
                    inputDigest = "${photo.contentHash}:${photo.inputRev}",
                    tagsJson = AnnotationTagsCodec.encode(annotation),
                    aestheticScore = annotation.aestheticScore,
                    representativeScore = annotation.representativeScore,
                    caption = annotation.caption,
                    createdAtEpochMs = now
                )
            )
            deps.db.photoDao().setActiveAnnotation(photoId, annotationKey)
            deps.db.backgroundJobDao().completeWithLease(job.jobKey, leaseToken)
        }
    }

    private suspend fun processRecap(job: BackgroundJobEntity, leaseToken: String) {
        val anchorId = job.anchorId
        if (anchorId == null) {
            deps.db.backgroundJobDao().abandonWithLease(job.jobKey, leaseToken, "job missing anchor_id")
            return
        }
        val members = deps.db.anchorDao().getMembers(anchorId).filter { !it.isExcluded }
        if (members.isEmpty()) {
            deps.db.backgroundJobDao().abandonWithLease(job.jobKey, leaseToken, "anchor has no members")
            return
        }
        val inputs = members.mapNotNull { member ->
            val photo = deps.db.photoDao().getById(member.photoId) ?: return@mapNotNull null
            val fix = deps.db.photoDao().getPlaceFix(member.photoId)
            val ann = photo.activeAnnotationKey?.let { deps.db.photoDao().getAnnotation(it) }
            RecapComposeInput(
                photoId = photo.photoId,
                takenAtEpochMs = photo.takenAtEpochMs,
                place = fix?.let {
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
                annotation = ann?.let { AnnotationTagsCodec.decode(it) }
            )
        }
        val profile = deps.userProfile.observe().first()
        val anchorRow = deps.db.anchorDao().getById(anchorId)
        if (anchorRow == null) {
            deps.db.backgroundJobDao().completeWithLease(job.jobKey, leaseToken)
            return
        }
        val perspective = runCatching {
            com.swc.memoryanchor.contract.RecapPerspective.valueOf(anchorRow.perspective)
        }.getOrDefault(com.swc.memoryanchor.contract.RecapPerspective.COMPREHENSIVE)

        val result = deps.recapComposer.compose(job.jobKey, inputs, profile, perspective)
        val draft = result.getOrNull()
        if (draft == null) {
            retryOrAbandon(job, leaseToken, "compose failed: ${result.exceptionOrNull()?.message}")
            return
        }
        // 迟到成稿防线：RecapReady.expectedRev 与当前 rev 不符即被引擎静默丢弃（§3.3③，P0-2）
        deps.anchorStore.applySignal(
            anchorId = anchorId,
            expectedRev = job.inputRev,
            opId = "recapready-${job.jobKey}",
            signal = TripSignal.RecapReady(expectedRev = job.inputRev, recap = draft)
        )
        deps.db.backgroundJobDao().completeWithLease(job.jobKey, leaseToken)
    }

    private suspend fun retryOrAbandon(job: BackgroundJobEntity, leaseToken: String, error: String) {
        if (job.attempt + 1 >= MAX_ATTEMPTS) {
            deps.db.backgroundJobDao().abandonWithLease(job.jobKey, leaseToken, error)
        } else {
            val backoff = (BASE_BACKOFF_MS shl minOf(job.attempt, 10)).coerceAtMost(MAX_BACKOFF_MS)
            deps.db.backgroundJobDao().failWithLease(job.jobKey, leaseToken, deps.clock() + backoff, error)
        }
    }
}

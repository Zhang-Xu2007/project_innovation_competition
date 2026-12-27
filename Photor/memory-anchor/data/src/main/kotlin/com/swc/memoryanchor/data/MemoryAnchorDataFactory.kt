package com.swc.memoryanchor.data

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.swc.memoryanchor.core.AnchorStore
import com.swc.memoryanchor.core.EventRecapComposer
import com.swc.memoryanchor.core.PhotoSource
import com.swc.memoryanchor.core.PhotoUnderstandingService
import com.swc.memoryanchor.core.UploadPolicy
import com.swc.memoryanchor.core.UserProfilePort
import com.swc.memoryanchor.data.db.MemoryAnchorDatabase
import com.swc.memoryanchor.data.media.MediaStorePhotoSource
import com.swc.memoryanchor.data.prefs.MemoryAnchorSettingsStore
import com.swc.memoryanchor.data.repo.AnchorQueryRepository
import com.swc.memoryanchor.data.repo.DataStoreUploadPolicy
import com.swc.memoryanchor.data.repo.ImportRepository
import com.swc.memoryanchor.data.repo.RoomAnchorStore
import com.swc.memoryanchor.data.repo.RoomUserProfileStore
import com.swc.memoryanchor.data.repo.ThemeCardRepository
import com.swc.memoryanchor.data.worker.EnrichmentDeps
import com.swc.memoryanchor.data.worker.EnrichmentWorker
import com.swc.memoryanchor.data.worker.EnrichmentWorkerFactory

/**
 * data 模块唯一公开装配入口（§2.2）：纯构造器注入，零 DI 框架注解。
 *
 * 用法（宿主或 sandbox-app）：
 * ```kotlin
 * val factory = MemoryAnchorDataFactory.create(
 *     context = appContext,
 *     understandingService = cloudServices.photoUnderstandingService, // :cloud 或 Fixture 实现
 *     recapComposer = cloudServices.eventRecapComposer
 * )
 * // workerFactory 注册进宿主 DelegatingWorkerFactory（P1-6）；sandbox 可直接注入 WorkManager configuration
 * ```
 *
 * 公开 API 面（供 :feature / :sandbox-app 消费，全部以 core 端口类型暴露）：
 * - [photoSource]      : PhotoSource —— MediaStore/Picker 双通道读取
 * - [userProfile]      : UserProfilePort —— 画像观察与写操作（含 recordFeedback/resetImplicitInterests）
 * - [uploadPolicy]     : UploadPolicy —— 云端上传授权开关
 * - [anchorStore]      : AnchorStore —— observePackage(anchorId)/applySignal(...)
 * - [importRepository] : ImportRepository —— importBatch/manualCreateEvent（MA-01/MA-03 编排）
 * - [themeCardRepository] / [anchorQueryRepository] —— MA-04 主题卡与锚点查询/修订/成稿请求
 * - [settingsStore]    : MemoryAnchorSettingsStore —— demoFixtureMode/mediaStoreCursor 等标量
 * - [workerFactory]    : 宿主 WorkManager 注册用；[enqueueDrain] 轻量调度信号
 */
class MemoryAnchorDataFactory private constructor(
    val namespace: String,
    val photoSource: PhotoSource,
    val userProfile: UserProfilePort,
    val uploadPolicy: UploadPolicy,
    val anchorStore: AnchorStore,
    val importRepository: ImportRepository,
    val themeCardRepository: ThemeCardRepository,
    val anchorQueryRepository: AnchorQueryRepository,
    val settingsStore: MemoryAnchorSettingsStore,
    val workerFactory: EnrichmentWorkerFactory
) {

    /** 前台补扫/入库后的轻量调度信号（REPLACE 语义，排空在 Worker 内部进行）。 */
    fun enqueueDrain(context: Context) {
        val request = OneTimeWorkRequestBuilder<EnrichmentWorker>().build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(EnrichmentWorker.UNIQUE_WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }

    companion object {

        /**
         * @param namespace 隔离命名空间（v1 单参数默认 "default"）；DB 与 DataStore 文件按此隔离。
         * @param understandingService 云端视觉加注端口实现（:cloud 或 FixtureCloudServices 注入；
         *        data 模块不依赖 :cloud，经 core 端口解耦）。
         * @param recapComposer 事件成稿端口实现，同上。
         */
        fun create(
            context: Context,
            understandingService: PhotoUnderstandingService,
            recapComposer: EventRecapComposer,
            namespace: String = "default",
            clock: () -> Long = System::currentTimeMillis
        ): MemoryAnchorDataFactory {
            val appContext = context.applicationContext
            val db = MemoryAnchorDatabase.build(appContext, namespace)
            val settings = MemoryAnchorSettingsStore.create(appContext, namespace)
            val mediaStorePhotoSource = MediaStorePhotoSource(appContext, clock)
            val userProfileImpl = RoomUserProfileStore(db, settings, clock)
            val uploadPolicyImpl = DataStoreUploadPolicy(settings)
            val anchorStoreImpl = RoomAnchorStore(db, clock = clock)
            val importRepository = ImportRepository(db, settings, anchorStoreImpl, clock)
            val themeCardRepository = ThemeCardRepository(db, settings, clock)
            val anchorQueryRepository = AnchorQueryRepository(db, anchorStoreImpl, clock)

            val depsProvider: () -> EnrichmentDeps = {
                EnrichmentDeps(
                    db = db,
                    photoSource = mediaStorePhotoSource,
                    understandingService = understandingService,
                    recapComposer = recapComposer,
                    uploadPolicy = uploadPolicyImpl,
                    userProfile = userProfileImpl,
                    anchorStore = anchorStoreImpl,
                    namespace = namespace,
                    clock = clock
                )
            }
            val workerFactory = EnrichmentWorkerFactory(depsProvider)

            return MemoryAnchorDataFactory(
                namespace = namespace,
                photoSource = mediaStorePhotoSource,
                userProfile = userProfileImpl,
                uploadPolicy = uploadPolicyImpl,
                anchorStore = anchorStoreImpl,
                importRepository = importRepository,
                themeCardRepository = themeCardRepository,
                anchorQueryRepository = anchorQueryRepository,
                settingsStore = settings,
                workerFactory = workerFactory
            )
        }
    }
}

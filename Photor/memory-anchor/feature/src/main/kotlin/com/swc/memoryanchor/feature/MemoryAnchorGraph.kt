package com.swc.memoryanchor.feature

import android.content.Context
import com.swc.memoryanchor.contract.GeoPoint
import com.swc.memoryanchor.core.PhotoSource
import com.swc.memoryanchor.core.UploadPolicy
import com.swc.memoryanchor.core.UserProfilePort
import com.swc.memoryanchor.data.MemoryAnchorDataFactory
import com.swc.memoryanchor.data.prefs.MemoryAnchorSettingsStore
import com.swc.memoryanchor.data.repo.AnchorQueryRepository
import com.swc.memoryanchor.data.repo.ImportRepository
import com.swc.memoryanchor.data.repo.ThemeCardRepository

/**
 * :feature 唯一依赖图谱（§5.3 graph 参数的轻量包装落地）。
 * 由宿主/sandbox 以 MemoryAnchorDataFactory 装配后注入；feature 层不直接感知 Room/WorkManager。
 */
class MemoryAnchorGraph(
    val factory: MemoryAnchorDataFactory
) {
    val importRepository: ImportRepository get() = factory.importRepository
    val themeCardRepository: ThemeCardRepository get() = factory.themeCardRepository
    val anchorQueryRepository: AnchorQueryRepository get() = factory.anchorQueryRepository
    val settingsStore: MemoryAnchorSettingsStore get() = factory.settingsStore
    val userProfile: UserProfilePort get() = factory.userProfile
    val uploadPolicy: UploadPolicy get() = factory.uploadPolicy
    val photoSource: PhotoSource get() = factory.photoSource

    fun observePackage(anchorId: String) = factory.anchorStore.observePackage(anchorId)

    /** 入库/回前台后的排空调度信号。 */
    fun enqueueDrain(context: Context) = factory.enqueueDrain(context)

    companion object {
        /** 近似城市中心查表（演示与手动常驻城市用，v1 不接地理编码服务进 feature）。 */
        val KNOWN_CITY_CENTERS: Map<String, GeoPoint> = mapOf(
            "北京" to GeoPoint(39.9042, 116.4074),
            "北京市" to GeoPoint(39.9042, 116.4074),
            "天津" to GeoPoint(39.0842, 117.2010),
            "天津市" to GeoPoint(39.0842, 117.2010),
            "上海" to GeoPoint(31.2304, 121.4737),
            "上海市" to GeoPoint(31.2304, 121.4737),
            "广州" to GeoPoint(23.1291, 113.2644),
            "广州市" to GeoPoint(23.1291, 113.2644),
            "深圳" to GeoPoint(22.5431, 114.0579),
            "深圳市" to GeoPoint(22.5431, 114.0579),
            "成都" to GeoPoint(30.5728, 104.0668),
            "成都市" to GeoPoint(30.5728, 104.0668),
            "杭州" to GeoPoint(30.2741, 120.1551),
            "杭州市" to GeoPoint(30.2741, 120.1551)
        )
    }
}

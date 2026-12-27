package com.swc.memoryanchor.sandbox

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import com.swc.memoryanchor.contract.DataOriginTag
import com.swc.memoryanchor.contract.GeoPoint
import com.swc.memoryanchor.contract.TimeSource
import com.swc.memoryanchor.core.RawPhotoItem
import com.swc.memoryanchor.data.MemoryAnchorDataFactory
import kotlinx.coroutines.flow.first
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * Demo fixture 数据种子：首次启动若库空且 demoFixtureMode 开启，
 * 用程序生成的纯色/渐变占位图写入私有目录，再走 importBatch 真实管线灌入
 * 「天津之行」事件（照片时间设定在 5 天前，触发历史批静默收尾 → 自动排产成稿）。
 *
 * 幂等：以私有 SharedPreferences 标记 + Room 导入天然幂等（contentHash 去重）双保险。
 */
object DemoSeed {

    private const val PREFS = "memory-anchor-sandbox-demo"
    private const val KEY_SEEDED = "tianjin_trip_seeded"

    /** 天津地标坐标（WGS-84 近似值，供演示聚类与足迹连线）。 */
    private data class SeedSpot(
        val name: String,
        val poi: String,
        val lat: Double,
        val lon: Double,
        val baseColorA: Int,
        val baseColorB: Int
    )

    private val spots = listOf(
        SeedSpot("天津之眼", "天津之眼", 39.1534, 117.1803, 0xFF1A6FBF.toInt(), 0xFF0B3D91.toInt()),
        SeedSpot("五大道", "五大道文化旅游区", 39.1142, 117.2084, 0xFF2E8B57.toInt(), 0xFF145A32.toInt()),
        SeedSpot("古文化街", "古文化街", 39.1443, 117.1867, 0xFFB03A2E.toInt(), 0xFF7B241C.toInt()),
        SeedSpot("意式风情区", "意式风情区", 39.1368, 117.1999, 0xFFD4AC0D.toInt(), 0xFF9A7D0A.toInt()),
        SeedSpot("海河游船码头", "海河游船码头", 39.1290, 117.1920, 0xFF5B2C6F.toInt(), 0xFF4A235A.toInt()),
        SeedSpot("滨海图书馆", "滨海新区图书馆", 39.0221, 117.7110, 0xFF117A65.toInt(), 0xFF0E6251.toInt())
    )

    suspend fun seedIfNeeded(context: Context, factory: MemoryAnchorDataFactory) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_SEEDED, false)) return
        if (!factory.settingsStore.observeDemoFixtureMode().first()) return

        // 演示种子自动授权 + 设常驻城市（北京），使天津照片按异地聚类成行
        // No automatic consent. Only the local fixture service is bound.
        // Do not change a user’s home city to seed sample data.

        val dir = File(context.filesDir, "demo-fixture-photos").apply { mkdirs() }
        val baseTime = Instant.now().minus(5, ChronoUnit.DAYS)
            .atZone(ZoneId.systemDefault())
            .withHour(9).withMinute(30).withSecond(0).withNano(0)
            .toInstant()

        val items = spots.mapIndexed { index, spot ->
            // 每张间隔 90 分钟，形成两天行程的时间线
            val taken = baseTime.plus((index * 90L + if (index >= 3) 60 * 16 else 0L), ChronoUnit.MINUTES)
            val file = File(dir, "demo-tianjin-${index + 1}.png")
            if (!file.exists()) writeGradientPng(file, spot.baseColorA, spot.baseColorB, index)
            val bytes = file.readBytes()
            RawPhotoItem(
                uri = androidx.core.content.FileProvider.getUriForFile(context,context.packageName+".captures",file).toString(),
                volume = null,
                mediaStoreId = null,
                generation = null,
                contentHash = sha256(bytes) + "-demo-$index", // 追加索引保证占位图内容相同时也互不重复
                takenAtEpochMs = taken.toEpochMilli(),
                zoneId = ZoneId.systemDefault().id,
                timeSource = TimeSource.EXIF_ORIGINAL,
                rawWgs84 = GeoPoint(spot.lat, spot.lon),
                mimeType = "image/png"
            )
        }

        val outcome = factory.importRepository.importBatch(items, dataOrigin = DataOriginTag.DEMO_FIXTURE)

        // 逆地理在 v1 链路不入库 —— 用人工补正管线（真实 API）为种子照片写入城市/POI
        outcome.insertedPhotoIds.forEachIndexed { index, photoId ->
            val spot = spots.getOrNull(index) ?: return@forEachIndexed
            factory.anchorQueryRepository.overridePhotoLocation(
                photoId = photoId,
                city = "天津市",
                poiName = spot.poi
            )
        }

        // 主题卡冷启动快照 + 排空加注/成稿队列
        factory.themeCardRepository.refreshThemes()
        factory.enqueueDrain(context)

        prefs.edit().putBoolean(KEY_SEEDED, true).apply()
    }

    /** 程序生成渐变占位图（512x384 PNG）。 */
    private fun writeGradientPng(file: File, colorA: Int, colorB: Int, seedIndex: Int) {
        val width = 512
        val height = 384
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint().apply {
            shader = LinearGradient(
                0f, 0f, width.toFloat(), height.toFloat(),
                colorA, colorB, Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        // 简单纹理：让每张图字节互不相同
        val dotPaint = Paint().apply { color = 0x33FFFFFF }
        for (i in 0..40) {
            val x = ((seedIndex * 37 + i * 61) % width).toFloat()
            val y = ((seedIndex * 53 + i * 97) % height).toFloat()
            canvas.drawCircle(x, y, 8f + (i % 5) * 4f, dotPaint)
        }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    private fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}

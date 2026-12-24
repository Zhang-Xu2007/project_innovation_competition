package com.swc.memoryanchor.core

import com.swc.memoryanchor.contract.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TripSegmentationTest {

    private val home = GeoPoint(39.9042, 116.4074) // 北京

    /** 北纬 home 处，向南偏 km 距离（近似：1° lat ≈ 111.32 km） */
    private fun awayPoint(kmSouth: Double): GeoPoint =
        GeoPoint(home.latitude - kmSouth / 111.32, home.longitude)

    private fun photo(id: String, takenAt: Long?, kmSouth: Double?): SegmentablePhoto =
        SegmentablePhoto(id, takenAt, kmSouth?.let { awayPoint(it) })

    // ── §6.5-1：(0,0)/越界坐标绝不触发行程 ──

    @Test
    fun `classifier rejects origin zero zero as invalid`() {
        assertEquals(TripPhotoClass.INVALID, TripSignalClassifier.classify(GeoPoint(0.0, 0.0), home))
    }

    @Test
    fun `classifier rejects out of range coordinates as invalid`() {
        assertEquals(TripPhotoClass.INVALID, TripSignalClassifier.classify(GeoPoint(91.0, 116.4), home))
        assertEquals(TripPhotoClass.INVALID, TripSignalClassifier.classify(GeoPoint(39.9, -181.0), home))
        assertEquals(TripPhotoClass.INVALID, TripSignalClassifier.classify(GeoPoint(Double.NaN, 116.4), home))
    }

    @Test
    fun `zero zero coordinates never produce away segments`() {
        // 三张 (0,0) 照片密集连拍 —— 若误判为几内亚湾会触发假行程
        val photos = (1..5).map { SegmentablePhoto("p$it", 1_000_000L + it * 60_000L, GeoPoint(0.0, 0.0)) }
        assertTrue(TripSegmentation.segmentTrips(photos, home).isEmpty())
    }

    // ── §6.5-3：35/25km 滞回 ──

    @Test
    fun `hysteresis band is neutral`() {
        // 30km：滞回带内，既不是异地也不是返乡
        assertEquals(TripPhotoClass.NEUTRAL_BAND, TripSignalClassifier.classify(awayPoint(30.0), home))
        // 36km > 35km → AWAY
        assertEquals(TripPhotoClass.AWAY, TripSignalClassifier.classify(awayPoint(36.0), home))
        // 24km ≤ 25km → RETURN_HOME
        assertEquals(TripPhotoClass.RETURN_HOME, TripSignalClassifier.classify(awayPoint(24.0), home))
        // 边界：恰 35.0km 不算异地（> 才算），恰 25.0km 算返乡
        assertEquals(TripPhotoClass.NEUTRAL_BAND, TripSignalClassifier.classify(awayPoint(35.0), home))
        assertEquals(TripPhotoClass.RETURN_HOME, TripSignalClassifier.classify(awayPoint(25.0), home))
    }

    // ── 分段触发条件 ──

    @Test
    fun `three consecutive away photos form a segment`() {
        val photos = (1..3).map { photo("p$it", 1_000_000L + it * 600_000L, 100.0) }
        val segments = TripSegmentation.segmentTrips(photos, home)
        assertEquals(1, segments.size)
        assertEquals(listOf("p1", "p2", "p3"), segments[0].photoIds)
    }

    @Test
    fun `two away photos do not form a segment`() {
        val photos = (1..2).map { photo("p$it", 1_000_000L + it * 600_000L, 100.0) }
        assertTrue(TripSegmentation.segmentTrips(photos, home).isEmpty())
    }

    @Test
    fun `five away photos within one hour form a segment even without three consecutive`() {
        // 5 张异地照夹在返乡/中性照片之间 —— 连续数不足 3 但 1h 内 ≥5 张触发。
        // 实现规则：RETURN_HOME 打断 run，此处用 NEUTRAL（滞回带）穿插，不打断也不计数。
        val base = 1_000_000L
        val photos = mutableListOf<SegmentablePhoto>()
        for (i in 1..5) {
            photos.add(photo("away$i", base + i * 600_000L, 100.0))
            if (i < 5) photos.add(photo("neutral$i", base + i * 600_000L + 300_000L, 30.0))
        }
        val segments = TripSegmentation.segmentTrips(photos, home)
        assertEquals(1, segments.size)
        assertEquals(5, segments[0].photoIds.size)
    }

    @Test
    fun `return home photo ends the run`() {
        val base = 1_000_000L
        val photos = listOf(
            photo("a1", base, 100.0), photo("a2", base + 600_000L, 100.0),
            photo("home1", base + 1_200_000L, 5.0),
            photo("a3", base + 1_800_000L, 100.0)
        )
        assertTrue(TripSegmentation.segmentTrips(photos, home).isEmpty()) // 两侧 run 都只有 2 张
    }

    // ── §6.5-5：乱序批导入先排序分段 ──

    @Test
    fun `unordered batch import is sorted before segmentation`() {
        val base = 1_000_000L
        // 逆序、穿插导入 —— 排序后应发现完整 3 连拍行程
        val photos = listOf(
            photo("p3", base + 1_200_000L, 100.0),
            photo("p1", base, 100.0),
            photo("p2", base + 600_000L, 100.0)
        )
        val segments = TripSegmentation.segmentTrips(photos, home)
        assertEquals(1, segments.size)
        assertEquals(listOf("p1", "p2", "p3"), segments[0].photoIds)
    }

    @Test
    fun `null timestamps sort last and id tie breaks deterministically`() {
        val sorted = TripSegmentation.sortForImport(
            listOf(
                SegmentablePhoto("c", null, null),
                SegmentablePhoto("b", 500L, null),
                SegmentablePhoto("a", 500L, null)
            )
        )
        assertEquals(listOf("a", "b", "c"), sorted.map { it.photoId })
    }

    @Test
    fun `invalid coordinate photos do not break or count toward a run`() {
        val base = 1_000_000L
        val photos = listOf(
            photo("p1", base, 100.0),
            SegmentablePhoto("bad", base + 300_000L, GeoPoint(0.0, 0.0)),
            photo("p2", base + 600_000L, 100.0),
            photo("p3", base + 900_000L, 100.0)
        )
        val segments = TripSegmentation.segmentTrips(photos, home)
        assertEquals(1, segments.size)
        assertEquals(listOf("p1", "p2", "p3"), segments[0].photoIds)
    }
}

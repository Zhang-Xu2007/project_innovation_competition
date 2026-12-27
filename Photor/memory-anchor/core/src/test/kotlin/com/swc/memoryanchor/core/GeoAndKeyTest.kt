package com.swc.memoryanchor.core

import com.swc.memoryanchor.contract.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoAndKeyTest {

    @Test
    fun `haversine approximate distance is sane`() {
        // 北京 → 天津约 120km 级
        val d = GeoMath.haversineKm(GeoPoint(39.9042, 116.4074), GeoPoint(39.1556, 117.1799))
        assertTrue(d in 90.0..150.0)
    }

    @Test
    fun `haversine same point is zero`() {
        val p = GeoPoint(39.9042, 116.4074)
        assertEquals(0.0, GeoMath.haversineKm(p, p), 1e-9)
    }

    @Test
    fun `sanitize nulls invalid coordinates`() {
        assertNull(GeoMath.sanitizeWgs84(GeoPoint(0.0, 0.0)))
        assertNull(GeoMath.sanitizeWgs84(GeoPoint(95.0, 0.5)))
        assertNull(GeoMath.sanitizeWgs84(null))
        assertEquals(GeoPoint(39.9, 116.4), GeoMath.sanitizeWgs84(GeoPoint(39.9, 116.4)))
    }

    @Test
    fun `cluster groups near points and separates far ones`() {
        val clusters = GeoMath.cluster(
            listOf(
                GeoPoint(39.9042, 116.4074), GeoPoint(39.9045, 116.4080), // 北京两邻点
                GeoPoint(31.2304, 121.4737) // 上海远点
            ),
            radiusKm = 2.0
        )
        assertEquals(2, clusters.size)
        assertTrue(clusters.any { it.size == 2 })
    }

    @Test
    fun `annotation key matches golden sha256 vector`() {
        // echo -n 'default|abc123|digestX|model-v1|prompt-v3|1' | sha256sum
        val key = AnnotationKey.compute("default", "abc123", "digestX", "model-v1", "prompt-v3", "1")
        assertEquals("288e2d278e458f25a86e1decf3f9bb6170ad225204d1cf05becf80505c69dae2", key)
    }

    @Test
    fun `annotation key is sensitive to every segment`() {
        val base = AnnotationKey.compute("default", "h", "d", "m", "p", "1")
        assertTrue(AnnotationKey.compute("other", "h", "d", "m", "p", "1") != base)
        assertTrue(AnnotationKey.compute("default", "h2", "d", "m", "p", "1") != base)
        assertTrue(AnnotationKey.compute("default", "h", "d", "m", "p", "2") != base)
    }
}

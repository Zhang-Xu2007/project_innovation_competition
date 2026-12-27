package com.swc.memoryanchor.contract

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoPointTest {

    @Test
    fun `origin zero zero is rejected`() {
        assertFalse(GeoPoint(0.0, 0.0).isValidWgs84())
    }

    @Test
    fun `near origin inside 1e-6 band is rejected`() {
        assertFalse(GeoPoint(5e-7, -5e-7).isValidWgs84())
        assertFalse(GeoPoint(0.0, 39.9042).copy(latitude = 9e-7, longitude = 0.0).isValidWgs84())
    }

    @Test
    fun `latitude out of range is rejected`() {
        assertFalse(GeoPoint(90.0000001, 116.4074).isValidWgs84())
        assertFalse(GeoPoint(-91.0, 116.4074).isValidWgs84())
    }

    @Test
    fun `longitude out of range is rejected`() {
        assertFalse(GeoPoint(39.9042, 180.0000001).isValidWgs84())
        assertFalse(GeoPoint(39.9042, -181.0).isValidWgs84())
    }

    @Test
    fun `NaN and infinite coordinates are rejected`() {
        assertFalse(GeoPoint(Double.NaN, 116.4074).isValidWgs84())
        assertFalse(GeoPoint(39.9042, Double.NaN).isValidWgs84())
        assertFalse(GeoPoint(Double.POSITIVE_INFINITY, 116.4074).isValidWgs84())
        assertFalse(GeoPoint(39.9042, Double.NEGATIVE_INFINITY).isValidWgs84())
    }

    @Test
    fun `valid coordinates and range edges are accepted`() {
        assertTrue(GeoPoint(39.9042, 116.4074).isValidWgs84())
        assertTrue(GeoPoint(90.0, 180.0).isValidWgs84())
        assertTrue(GeoPoint(-90.0, -180.0).isValidWgs84())
        // 恰好在 1e-6 原点带边界外
        assertTrue(GeoPoint(1e-6, 1e-6).isValidWgs84())
    }
}

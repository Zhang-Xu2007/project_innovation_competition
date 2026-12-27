package com.swc.memoryanchor.core

import com.swc.memoryanchor.contract.GeoPoint
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

object GeoMath {

    private const val EARTH_RADIUS_KM = 6371.0088

    /** 大圆 Haversine 距离（千米）。 */
    fun haversineKm(a: GeoPoint, b: GeoPoint): Double {
        val dLat = Math.toRadians(b.latitude - a.latitude)
        val dLon = Math.toRadians(b.longitude - a.longitude)
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val h = sin(dLat / 2).pow(2) + cos(lat1) * cos(lat2) * sin(dLon / 2).pow(2)
        return 2 * EARTH_RADIUS_KM * asin(sqrt(h))
    }

    /** 非法坐标（含 (0,0)、越界、NaN/Inf）一律置空 —— 进入业务前唯一的合法化出口。 */
    fun sanitizeWgs84(point: GeoPoint?): GeoPoint? = point?.takeIf { it.isValidWgs84() }

    /**
     * 简单贪心聚类（供事件足迹与未定位折叠用）：
     * 按输入顺序遍历，距既有簇中心 ≤ radiusKm 则归入最近簇，否则开新簇；簇中心取成员均值。
     */
    fun cluster(points: List<GeoPoint>, radiusKm: Double): List<List<GeoPoint>> {
        val clusters = mutableListOf<MutableList<GeoPoint>>()
        val centers = mutableListOf<GeoPoint>()
        for (p in points) {
            var bestIndex = -1
            var bestDist = Double.MAX_VALUE
            centers.forEachIndexed { index, center ->
                val d = haversineKm(p, center)
                if (d <= radiusKm && d < bestDist) {
                    bestDist = d
                    bestIndex = index
                }
            }
            if (bestIndex >= 0) {
                clusters[bestIndex].add(p)
                val members = clusters[bestIndex]
                centers[bestIndex] = GeoPoint(
                    members.sumOf { it.latitude } / members.size,
                    members.sumOf { it.longitude } / members.size
                )
            } else {
                clusters.add(mutableListOf(p))
                centers.add(p)
            }
        }
        return clusters
    }
}

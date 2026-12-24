package com.swc.memoryanchor.core

import com.swc.memoryanchor.contract.LocationSource

object LocationInheritance {

    const val WINDOW_MS: Long = 2 * 3_600_000L // ±2h 邻片窗口

    enum class InheritanceOutcome { INHERIT, NO_NEIGHBOR, CONFLICT_NO_INHERIT }

    data class NeighborCandidate(
        val photoId: String,
        val takenAtEpochMs: Long,
        val city: String?,
        val source: LocationSource
    )

    data class InheritanceDecision(
        val outcome: InheritanceOutcome,
        val fromPhotoId: String? = null,
        val city: String? = null
    )

    /**
     * 无 GPS 照片的 Tier 2a 邻片继承判定（纯函数，§3.3①）：
     * - 只承认 ±2h 内「实拍/人工」可信邻片（EXIF_GPS / USER_OVERRIDE）；
     * - NEIGHBOR_INHERITED / AI_VISUAL_INFERRED 不作为证据 —— 禁止链式传染；
     * - 多张可信邻片城市冲突则不继承；
     * - 继承地点绝不参与返乡判断（由调用方以 LocationSource.NEIGHBOR_INHERITED 标记隔离）。
     */
    fun decideInheritance(
        targetTakenAtEpochMs: Long,
        neighbors: List<NeighborCandidate>
    ): InheritanceDecision {
        val trusted = neighbors.filter { cand ->
            cand.source == LocationSource.EXIF_GPS || cand.source == LocationSource.USER_OVERRIDE
        }
        val inWindow = trusted.filter { cand ->
            kotlin.math.abs(cand.takenAtEpochMs - targetTakenAtEpochMs) <= WINDOW_MS
        }
        if (inWindow.isEmpty()) return InheritanceDecision(InheritanceOutcome.NO_NEIGHBOR)

        val cities = inWindow.mapNotNull { it.city }.distinct()
        if (cities.size > 1) return InheritanceDecision(InheritanceOutcome.CONFLICT_NO_INHERIT)

        val nearest = inWindow.minByOrNull { kotlin.math.abs(it.takenAtEpochMs - targetTakenAtEpochMs) }
            ?: return InheritanceDecision(InheritanceOutcome.NO_NEIGHBOR)
        if (nearest.city == null) return InheritanceDecision(InheritanceOutcome.NO_NEIGHBOR)
        return InheritanceDecision(InheritanceOutcome.INHERIT, nearest.photoId, nearest.city)
    }
}

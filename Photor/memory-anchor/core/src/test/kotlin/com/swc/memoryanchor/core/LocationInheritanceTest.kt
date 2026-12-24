package com.swc.memoryanchor.core

import com.swc.memoryanchor.contract.LocationSource
import org.junit.Assert.assertEquals
import org.junit.Test

class LocationInheritanceTest {

    private fun neighbor(id: String, takenAt: Long, city: String?, source: LocationSource) =
        LocationInheritance.NeighborCandidate(id, takenAt, city, source)

    private val target = 10_000_000L
    private val twoHours = LocationInheritance.WINDOW_MS

    @Test
    fun `single trusted neighbor inside window inherits`() {
        val decision = LocationInheritance.decideInheritance(
            target, listOf(neighbor("n1", target + twoHours - 1, "天津市", LocationSource.EXIF_GPS))
        )
        assertEquals(LocationInheritance.InheritanceOutcome.INHERIT, decision.outcome)
        assertEquals("天津市", decision.city)
    }

    @Test
    fun `conflicting cities inside window do not inherit`() {
        val decision = LocationInheritance.decideInheritance(
            target,
            listOf(
                neighbor("n1", target - 600_000L, "天津市", LocationSource.EXIF_GPS),
                neighbor("n2", target + 600_000L, "北京市", LocationSource.EXIF_GPS)
            )
        )
        assertEquals(LocationInheritance.InheritanceOutcome.CONFLICT_NO_INHERIT, decision.outcome)
    }

    @Test
    fun `same city from multiple neighbors is not a conflict`() {
        val decision = LocationInheritance.decideInheritance(
            target,
            listOf(
                neighbor("n1", target - 600_000L, "天津市", LocationSource.EXIF_GPS),
                neighbor("n2", target + 600_000L, "天津市", LocationSource.USER_OVERRIDE)
            )
        )
        assertEquals(LocationInheritance.InheritanceOutcome.INHERIT, decision.outcome)
    }

    @Test
    fun `inherited neighbors are excluded to prevent chain propagation`() {
        // 唯一候选本身是 NEIGHBOR_INHERITED —— 禁止链式传染，不得作为证据
        val decision = LocationInheritance.decideInheritance(
            target, listOf(neighbor("n1", target, "天津市", LocationSource.NEIGHBOR_INHERITED))
        )
        assertEquals(LocationInheritance.InheritanceOutcome.NO_NEIGHBOR, decision.outcome)
    }

    @Test
    fun `ai inferred neighbors never serve as inheritance evidence`() {
        val decision = LocationInheritance.decideInheritance(
            target, listOf(neighbor("n1", target, "天津市", LocationSource.AI_VISUAL_INFERRED))
        )
        assertEquals(LocationInheritance.InheritanceOutcome.NO_NEIGHBOR, decision.outcome)
    }

    @Test
    fun `neighbors outside two hour window are ignored`() {
        val decision = LocationInheritance.decideInheritance(
            target, listOf(neighbor("n1", target + twoHours + 1, "天津市", LocationSource.EXIF_GPS))
        )
        assertEquals(LocationInheritance.InheritanceOutcome.NO_NEIGHBOR, decision.outcome)
    }

    @Test
    fun `boundary exactly two hours inherits`() {
        val decision = LocationInheritance.decideInheritance(
            target, listOf(neighbor("n1", target + twoHours, "天津市", LocationSource.EXIF_GPS))
        )
        assertEquals(LocationInheritance.InheritanceOutcome.INHERIT, decision.outcome)
    }
}

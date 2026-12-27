package com.swc.memoryanchor.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TripLifecycleEngineTest {

    private val policy = TripDetectionPolicy()
    private val engine = TripLifecycleEngine(policy)

    private fun inProgress(
        rev: Long = 1,
        lastAwayEpochMs: Long = 1_000_000L,
        graceUntilEpochMs: Long = 0L
    ) = TripState(
        phase = TripPhase.IN_PROGRESS, rev = rev,
        destinationCenter = null, lastAwayEpochMs = lastAwayEpochMs, graceUntilEpochMs = graceUntilEpochMs
    )

    private val silenceMs = policy.silenceFinishHours * 3_600_000L

    // ── §6.5-3：35/25km 滞回与静默边界（距离侧在 Segmentation 测试，此处测状态机侧）──

    @Test
    fun `tick at exactly 36h silence finishes the trip`() {
        val state = inProgress(lastAwayEpochMs = 1_000_000L)
        val change = engine.decide(state, TripSignal.Tick(1_000_000L + silenceMs))
        assertEquals(TripPhase.PENDING_FINISH, change?.next?.phase)
        assertEquals(TripFinishReason.SILENCE_FALLBACK, change?.finishReason)
    }

    @Test
    fun `tick one millisecond before 36h does not finish`() {
        val state = inProgress(lastAwayEpochMs = 1_000_000L)
        assertNull(engine.decide(state, TripSignal.Tick(1_000_000L + silenceMs - 1)))
    }

    @Test
    fun `return home signal takes priority over silence even before 36h`() {
        val state = inProgress(lastAwayEpochMs = 1_000_000L)
        val change = engine.decide(state, TripSignal.ReturnHome(1_000_000L + 60_000L))
        assertEquals(TripPhase.PENDING_FINISH, change?.next?.phase)
        assertEquals(TripFinishReason.RETURN_HOME_SIGNAL, change?.finishReason)
    }

    @Test
    fun `return home overrides user grace period`() {
        // 宽限只压制静默兜底，不压制实拍返乡优先信号
        val state = inProgress(lastAwayEpochMs = 1_000_000L, graceUntilEpochMs = Long.MAX_VALUE / 2)
        val change = engine.decide(state, TripSignal.ReturnHome(1_000_000L + 60_000L))
        assertEquals(TripPhase.PENDING_FINISH, change?.next?.phase)
        assertEquals(TripFinishReason.RETURN_HOME_SIGNAL, change?.finishReason)
    }

    @Test
    fun `late return home photo taken before last away photo is ignored`() {
        val state = inProgress(lastAwayEpochMs = 1_000_000L)
        assertNull(engine.decide(state, TripSignal.ReturnHome(999_000L)))
    }

    @Test
    fun `grace period from continue suppresses silence fallback`() {
        val lastAway = 1_000_000L
        val continued = engine.decide(
            inProgress(lastAwayEpochMs = lastAway),
            TripSignal.ContinueTrip(lastAway + silenceMs)
        )!!
        assertEquals(TripPhase.IN_PROGRESS, continued.next.phase)
        // 宽限内：即便静默已满 36h 也不收尾
        val graceTick = continued.next.graceUntilEpochMs - 1
        assertNull(engine.decide(continued.next, TripSignal.Tick(graceTick)))
        // 宽限到期后：静默兜底生效
        val afterGrace = engine.decide(continued.next, TripSignal.Tick(continued.next.graceUntilEpochMs + 1))
        assertEquals(TripPhase.PENDING_FINISH, afterGrace?.next?.phase)
    }

    @Test
    fun `continue trip from pending finish grants 36h grace back in progress`() {
        val pending = inProgress().copy(phase = TripPhase.PENDING_FINISH)
        val change = engine.decide(pending, TripSignal.ContinueTrip(5_000_000L))!!
        assertEquals(TripPhase.IN_PROGRESS, change.next.phase)
        assertEquals(5_000_000L + silenceMs, change.next.graceUntilEpochMs)
    }

    // ── §6.5-4：迟到 RecapReady 丢弃 ──

    @Test
    fun `recap ready with stale expectedRev is silently dropped`() {
        val pending = inProgress(rev = 5).copy(phase = TripPhase.PENDING_FINISH)
        val draft = EventRecapDraft("t", "s", emptyList(), emptyMap())
        assertNull(engine.decide(pending, TripSignal.RecapReady(4L, draft)))
    }

    @Test
    fun `recap ready matching rev publishes and completes`() {
        val pending = inProgress(rev = 5).copy(phase = TripPhase.PENDING_FINISH)
        val draft = EventRecapDraft("t", "s", emptyList(), emptyMap())
        val change = engine.decide(pending, TripSignal.RecapReady(5L, draft))!!
        assertEquals(TripPhase.COMPLETED, change.next.phase)
        assertEquals(draft, change.publishRecap)
    }

    @Test
    fun `recap ready is invalidated when user appended photos meanwhile`() {
        val pending = inProgress(rev = 5).copy(phase = TripPhase.PENDING_FINISH)
        // 用户在生成期间追加漏图 → rev+1 → 迟到的 RecapReady(expectedRev=5) 被丢弃
        val appended = engine.decide(pending, TripSignal.AppendPhotos(setOf("p9")))!!
        assertEquals(6L, appended.next.rev)
        val draft = EventRecapDraft("t", "s", emptyList(), emptyMap())
        assertNull(engine.decide(appended.next, TripSignal.RecapReady(5L, draft)))
    }

    // ── §6.5-5：Completed 追加保持 Completed ──

    @Test
    fun `append photos to completed stays completed`() {
        val completed = inProgress(rev = 9).copy(phase = TripPhase.COMPLETED)
        val change = engine.decide(completed, TripSignal.AppendPhotos(setOf("p1", "p2")))!!
        assertEquals(TripPhase.COMPLETED, change.next.phase)
        assertEquals(setOf("p1", "p2"), change.addPhotoIds)
    }

    @Test
    fun `away photos never reopen a completed trip`() {
        val completed = inProgress(rev = 9).copy(phase = TripPhase.COMPLETED)
        assertNull(engine.decide(completed, TripSignal.AwayPhotos(setOf("x"), 9_999_999L)))
    }

    @Test
    fun `continue trip does not reopen a completed trip`() {
        val completed = inProgress().copy(phase = TripPhase.COMPLETED)
        assertNull(engine.decide(completed, TripSignal.ContinueTrip(5_000_000L)))
    }

    // ── 续行窗口 48h ──

    @Test
    fun `away photos within 48h window resume pending trip`() {
        val lastAway = 1_000_000L
        val pending = inProgress(lastAwayEpochMs = lastAway).copy(phase = TripPhase.PENDING_FINISH)
        val within = lastAway + policy.continueWindowHours * 3_600_000L
        val change = engine.decide(pending, TripSignal.AwayPhotos(setOf("a"), within))!!
        assertEquals(TripPhase.IN_PROGRESS, change.next.phase)
        assertEquals(setOf("a"), change.addPhotoIds)
    }

    @Test
    fun `away photos beyond 48h window do not resume pending trip`() {
        val lastAway = 1_000_000L
        val pending = inProgress(lastAwayEpochMs = lastAway).copy(phase = TripPhase.PENDING_FINISH)
        val beyond = lastAway + policy.continueWindowHours * 3_600_000L + 1
        assertNull(engine.decide(pending, TripSignal.AwayPhotos(setOf("a"), beyond)))
    }

    // ── 其余状态机一致性 ──

    @Test
    fun `request generate on in progress moves to pending and enqueues job`() {
        val change = engine.decide(inProgress(), TripSignal.RequestGenerate)!!
        assertEquals(TripPhase.PENDING_FINISH, change.next.phase)
        assertTrue(change.enqueueRecapJob)
    }

    @Test
    fun `request generate on pending enqueues job without rev bump`() {
        val pending = inProgress(rev = 3).copy(phase = TripPhase.PENDING_FINISH)
        val change = engine.decide(pending, TripSignal.RequestGenerate)!!
        assertTrue(change.enqueueRecapJob)
        assertEquals(3L, change.next.rev)
    }

    @Test
    fun `recap ready in progress is dropped`() {
        val state = inProgress(rev = 5)
        val draft = EventRecapDraft("t", "s", emptyList(), emptyMap())
        assertNull(engine.decide(state, TripSignal.RecapReady(5L, draft)))
    }

    @Test
    fun `tick on pending finish does nothing`() {
        val pending = inProgress().copy(phase = TripPhase.PENDING_FINISH)
        assertNull(engine.decide(pending, TripSignal.Tick(99_000_000L)))
    }

    @Test
    fun `away photos extend in progress trip last away time monotonic`() {
        val state = inProgress(lastAwayEpochMs = 1_000_000L)
        val change = engine.decide(state, TripSignal.AwayPhotos(setOf("a"), 2_000_000L))!!
        assertEquals(2_000_000L, change.next.lastAwayEpochMs)
        // 迟到的旧图不回退 lastAway
        val late = engine.decide(change.next, TripSignal.AwayPhotos(setOf("b"), 500_000L))!!
        assertEquals(2_000_000L, late.next.lastAwayEpochMs)
    }
}

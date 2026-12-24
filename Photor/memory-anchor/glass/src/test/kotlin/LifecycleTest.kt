package com.photor.anchor.core

import com.photor.anchor.contract.*
import com.photor.anchor.core.DraftAction.*
import kotlin.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class LifecycleTest {
    private val fresh = MemoryDraft.create("d", listOf("p"), 0)
    private val start = StartAiRequest("request", RecapStyle.CASUAL, 1)
    private val pending = fresh.step(start)
    private val fence = pending.activeAiRequest!!
    private val payload = AiDraftPayload("江边", "散步", listOf("旅行"), "model")
    private val success = AiSucceeded(fence, payload, 3)
    private val failure = AiFailed(fence, DraftFailureReason.NETWORK_TIMEOUT, 3)
    private val edit = UpdateContent(title = "手写", nowMs = 4)
    private val confirm = Confirm(6)

    private fun MemoryDraft.reduce(action: DraftAction) = DraftLifecycleReducer.reduce(this, action)
    private fun MemoryDraft.step(action: DraftAction) = (reduce(action) as ReduceResult.Updated).draft
    private fun MemoryDraft.verify() = DraftCommitGate.verifyForCommit(this)
    private fun MemoryDraft.drops(action: DraftAction) {
        assertSame(this, (reduce(action) as ReduceResult.DroppedStaleAi).draft)
    }

    @Test fun confirmedAiSavesOnce() {
        val ready = pending.step(success)
        assertEquals(DraftPhase.DraftReady, ready.phase)
        assertTrue(ready.verify().isFailure)
        val confirmed = ready.step(confirm)
        confirmed.drops(success)
        val command = confirmed.verify().getOrThrow()
        val events = mutableMapOf<String, MemoryEvent>()
        val store = MemoryEventStore { c ->
            Result.success(events.getOrPut(c.draftId) {
                MemoryEvent("event", 1, c.photoIds, c.coverPhotoId, c.title, c.description,
                    c.tags, c.provenance, c.dataOrigin, null, null, null, c.draftId,
                    c.confirmedAtMs, c.confirmedAtMs)
            })
        }
        val save: suspend () -> Unit = {
            val event = store.commit(command).getOrThrow()
            assertSame(event, store.commit(command).getOrThrow())
            assertEquals("江边", event.title)
            assertEquals(ContentProvenance.AI_DRAFT_CONFIRMED, event.provenance)
        }
        var completed = false
        save.startCoroutine(Continuation(EmptyCoroutineContext) { it.getOrThrow(); completed = true })
        assertTrue(completed)
        assertEquals(1, events.size)
    }

    @Test fun timeoutAllowsManual() {
        val manual = pending.step(failure)
        assertEquals(DraftPhase.EditingManual, manual.phase)
        assertEquals(failure.reason, manual.lastError)
        assertEquals(ContentProvenance.MANUAL_CREATED,
            manual.step(edit).step(confirm).verify().getOrThrow().provenance)
    }

    @Test fun editRevokesConfirmation() {
        val confirmed = pending.step(success).step(confirm)
        val edited = confirmed.step(edit)
        assertTrue(edited.verify().isFailure)
        assertTrue(confirmed.step(ReplacePhotos(listOf("other"), 7)).verify().isFailure)
        assertTrue(confirmed.step(start).reduce(confirm) is ReduceResult.Rejected)
        assertEquals(ContentProvenance.AI_DRAFT_USER_EDITED,
            edited.step(confirm).verify().getOrThrow().provenance)
    }

    @Test fun lateSuggestionRequiresExplicitApplication() {
        val writing = pending.step(SwitchToManual(2)).step(edit)
        writing.drops(failure)
        val result = writing.step(success)
        assertEquals(writing.phase, result.phase)
        assertEquals("手写", result.title)
        assertEquals(payload, result.stashedAiSuggestion)
        assertEquals("江边", result.step(ApplyStashedAiSuggestion(5)).title)
        assertEquals("手写", result.step(DismissStashedAiSuggestion).step(confirm).verify().getOrThrow().title)
        writing.step(confirm).drops(success)
    }

    @Test fun staleResponsesAreIgnored() {
        for (wrong in listOf(fence.copy(draftId = "x"), fence.copy(targetEpoch = 0),
            fence.copy(requestId = "old"), fence.copy(photoSetDigest = "x"))) {
            pending.drops(success.copy(fence = wrong))
            pending.drops(failure.copy(fence = wrong))
        }
        pending.step(start.copy(requestId = "new")).drops(success)
        pending.step(edit).step(ReplacePhotos(listOf("new"), 5)).drops(success)
    }

    @Test fun invalidContentCannotPassEitherGate() {
        assertTrue(fresh.step(edit).reduce(Confirm(0)) is ReduceResult.Rejected)
        for (draft in listOf(fresh.step(edit.copy(title = "  ")),
            fresh.step(edit).step(ReplacePhotos(listOf("p", "p"), 5)),
            fresh.step(edit).step(ReplacePhotos(emptyList(), 5)))) {
            assertTrue(draft.reduce(confirm) is ReduceResult.Rejected)
            assertTrue(draft.copy(phase = DraftPhase.Confirmed(draft.draftEpoch)).verify().isFailure)
        }
    }
}

package com.photor.anchor.core

import com.photor.anchor.cloud.CloudAiDraftService
import com.photor.anchor.cloud.FixtureResponse
import com.photor.anchor.contract.ContentProvenance
import com.photor.anchor.data.InMemoryStore
import com.photor.anchor.data.LocalPhotoImportSource
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class MemoryAnchorServiceTest {
    private val store = InMemoryStore()
    private val photos = LocalPhotoImportSource(listOf("p", "q"))
    private val service = MemoryAnchorService(store, store, photos, CloudAiDraftService())

    @Test fun confirmedEventCanBeExportedAndDeletedWithoutPhotoLoss() = runBlocking {
        val id = service.createDraftFromPhotos().getOrThrow().draftId
        val ready = service.requestAiDraft(id).getOrThrow()
        assertEquals(DraftPhase.DraftReady, ready.phase)
        assertTrue(service.saveConfirmedDraft(id).isFailure)
        val confirmed = service.confirmDraft(id).getOrThrow()
        assertEquals(confirmed, service.confirmDraft(id).getOrThrow())
        assertTrue(store.events().isEmpty())
        assertTrue(service.exportEventPackage(id).isFailure)
        val event = service.saveConfirmedDraft(id).getOrThrow()
        assertEquals(event, service.saveConfirmedDraft(id).getOrThrow())
        val exported = service.exportEventPackage(event.eventId).getOrThrow()
        assertEquals("江边", exported.title)
        assertEquals(confirmed.updatedAtMs, exported.confirmedAtEpochMs)
        assertEquals(event.version, exported.version)
        assertTrue(exported.photos.all { it.uri == null && it.takenAtEpochMs == null })
        assertEquals(ContentProvenance.AI_DRAFT_CONFIRMED, exported.provenance)
        assertEquals(photos.importPhotoIds(), exported.photos.map { it.photoId })
        assertTrue(service.deleteMemoryEvent(event.eventId, 0).isFailure)
        assertEquals(listOf(event), store.events())
        service.deleteMemoryEvent(event.eventId, event.version).getOrThrow()
        assertTrue(service.exportEventPackage(event.eventId).isFailure)
        assertEquals(listOf("p", "q"), photos.importPhotoIds())
    }

    @Test fun timeoutPersistsManualFallbackAndEditsRevokeConfirmation() = runBlocking {
        val api = MemoryAnchorService(store, store, photos, CloudAiDraftService { FixtureResponse.Timeout })
        val id = api.createDraftFromPhotos().getOrThrow().draftId
        assertTrue(api.requestAiDraft(id).isFailure)
        val manual = store.getById(id)!!
        assertEquals(DraftFailureReason.NETWORK_TIMEOUT, manual.lastError)
        assertEquals(DraftPhase.EditingManual, manual.phase)
        api.updateDraftContent(id, title = "初稿").getOrThrow()
        api.confirmDraft(id).getOrThrow()
        api.updateDraftContent(id, title = "手写").getOrThrow()
        assertTrue(api.saveConfirmedDraft(id).isFailure)
        api.confirmDraft(id).getOrThrow()
        assertEquals("手写", api.saveConfirmedDraft(id).getOrThrow().title)
    }

    @Test fun lateSuccessOnlyStashesSuggestion() = runBlocking {
        val release = CompletableDeferred<Unit>()
        val api = MemoryAnchorService(store, store, photos, AiDraftService { fence, draft ->
            release.await()
            CloudAiDraftService().generate(fence, draft)
        })
        val id = api.createDraftFromPhotos().getOrThrow().draftId
        val pending = async(start = CoroutineStart.UNDISPATCHED) { api.requestAiDraft(id) }
        api.switchToManual(id).getOrThrow()
        api.updateDraftContent(id, title = "自己的标题").getOrThrow()
        release.complete(Unit)
        val latest = pending.await().getOrThrow()
        assertEquals(latest, store.getById(id))
        assertEquals("自己的标题", latest.title)
        assertEquals("江边", latest.stashedAiSuggestion?.title)
    }

    @Test fun invalidImportMissingDraftAndEpochConflictFail() = runBlocking {
        val empty = MemoryAnchorService(store, store, LocalPhotoImportSource(emptyList()), CloudAiDraftService())
        assertTrue(empty.createDraftFromPhotos().isFailure)
        assertTrue(service.confirmDraft("missing").exceptionOrNull() is NoSuchElementException)
        val api = MemoryAnchorService(store, store, photos, CloudAiDraftService(), newId = { "same" })
        val first = api.createDraftFromPhotos().getOrThrow()
        assertTrue(api.createDraftFromPhotos().exceptionOrNull() is ConcurrentModificationException)
        assertEquals(first, store.getById("same"))
    }

    @Test fun confirmedManualDraftDropsLateResponse() = runBlocking {
        val id = service.createDraftFromPhotos().getOrThrow().draftId
        val api = MemoryAnchorService(store, store, photos, AiDraftService { fence, draft ->
            service.switchToManual(id).getOrThrow()
            service.updateDraftContent(id, title = "保留").getOrThrow()
            service.confirmDraft(id).getOrThrow()
            CloudAiDraftService().generate(fence, draft)
        })
        assertTrue(api.requestAiDraft(id).exceptionOrNull() is ConcurrentModificationException)
        assertEquals("保留", api.saveConfirmedDraft(id).getOrThrow().title)
    }

    @Test fun competingEventEditKeepsLosingDraft() = runBlocking {
        val id = service.createDraftFromPhotos().getOrThrow().draftId
        service.updateDraftContent(id, title = "原版").getOrThrow()
        service.confirmDraft(id).getOrThrow()
        val event = service.saveConfirmedDraft(id).getOrThrow()
        for (edit in listOf("a", "b")) {
            store.beginEdit(event.eventId, edit, 1)
            service.updateDraftContent(edit, title = edit).getOrThrow()
            service.confirmDraft(edit).getOrThrow()
        }
        assertEquals("原版", service.exportEventPackage(event.eventId).getOrThrow().title)
        service.saveConfirmedDraft("a").getOrThrow()
        assertTrue(service.saveConfirmedDraft("b").isFailure)
        assertEquals("b", store.getById("b")?.title)
        assertEquals("a", service.exportEventPackage(event.eventId).getOrThrow().title)
    }
}

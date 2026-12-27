package com.photor.anchor.core

import com.photor.anchor.contract.*
import java.time.Clock
import java.util.UUID
import java.util.concurrent.CancellationException

fun interface PhotoSource {
    suspend fun importPhotoIds(): List<String>
}

data class SavedEventPhotos(val event: MemoryEvent, val photos: List<ExportedMemoryPhoto>)

interface EventRepository : MemoryEventStore {
    suspend fun savedEventPhotos(eventId: String): SavedEventPhotos {
        val event = events().single { it.eventId == eventId }
        return SavedEventPhotos(event, event.photoIds.map { ExportedMemoryPhoto(it) })
    }

    suspend fun receipt(draftId: String): MemoryEvent?
    suspend fun events(): List<MemoryEvent>
    suspend fun deleteEvent(eventId: String, expectedVersion: Long): Boolean
}

interface AiDraftFailure {
    val reason: DraftFailureReason
}

class MemoryAnchorService(
    private val drafts: DraftStore,
    private val events: EventRepository,
    private val photos: PhotoSource,
    private val ai: AiDraftService,
    private val clock: Clock = Clock.systemUTC(),
    private val newId: () -> String = { UUID.randomUUID().toString() }
) {
    suspend fun createDraftFromPhotos(origin: DataOriginTag = DataOriginTag.REAL_ALBUM) = attempt {
        val draft = MemoryDraft.create(newId(), photos.importPhotoIds(), clock.millis(), origin)
        require(draft.validPhotos()) { "Invalid photo selection" }
        persist(null, draft)
    }

    suspend fun requestAiDraft(draftId: String, style: RecapStyle? = null) = attempt {
        val current = load(draftId)
        val pending = applyAction(current, DraftAction.StartAiRequest(newId(), style ?: current.style, clock.millis()))
        val fence = checkNotNull(pending.activeAiRequest)
        val result = attempt { ai.generate(fence, pending).getOrThrow() }
        // Another action may have advanced the epoch while generate was suspended.
        val latest = load(draftId)
        result.fold(
            onSuccess = { applyAction(latest, DraftAction.AiSucceeded(fence, it, clock.millis())) },
            onFailure = {
                val reason = (it as? AiDraftFailure)?.reason ?: DraftFailureReason.SERVICE_UNAVAILABLE
                applyAction(latest, DraftAction.AiFailed(fence, reason, clock.millis()))
                throw it
            }
        )
    }

    suspend fun switchToManual(draftId: String) = attempt {
        applyAction(load(draftId), DraftAction.SwitchToManual(clock.millis()))
    }

    suspend fun updateDraftContent(
        draftId: String,
        title: String? = null,
        description: String? = null,
        tags: List<String>? = null,
        coverPhotoId: String? = null
    ) = attempt {
        applyAction(load(draftId), DraftAction.UpdateContent(title, description, tags, coverPhotoId, clock.millis()))
    }

    suspend fun confirmDraft(draftId: String) = attempt {
        applyAction(load(draftId), DraftAction.Confirm(clock.millis()))
    }

    suspend fun saveConfirmedDraft(draftId: String) = attempt {
        val draft = drafts.getById(draftId)
            ?: return@attempt events.receipt(draftId) ?: throw NoSuchElementException("Missing draft $draftId")
        val command = DraftCommitGate.verifyForCommit(draft).getOrThrow()
        events.commit(command).getOrThrow()
    }

    suspend fun savedEvents(): List<MemoryEvent> = events.events()

    suspend fun deleteMemoryEvent(eventId: String, expectedVersion: Long) = attempt {
        if (!events.deleteEvent(eventId, expectedVersion)) {
            throw ConcurrentModificationException("Event missing or version changed")
        }
    }

    suspend fun exportEventPackage(eventId: String) = attempt {
        val (event, photos) = events.savedEventPhotos(eventId)
        val times = photos.mapNotNull { it.takenAtEpochMs }
        MemoryAnchorPackage(
            eventId = event.eventId, version = event.version, confirmedAtEpochMs = event.confirmedAtMs,
            provenance = event.provenance, dataOrigin = event.dataOrigin,
            title = event.title, description = event.description, tags = event.tags.snapshot(),
            coverPhotoId = event.coverPhotoId, startEpochMs = times.minOrNull() ?: event.startEpochMs,
            endEpochMs = times.maxOrNull() ?: event.endEpochMs, locationLabel = event.locationLabel,
            photos = photos.snapshot(), aiModelTag = event.aiModelTag
        )
    }

    private suspend fun load(id: String) = drafts.getById(id) ?: throw NoSuchElementException("Missing draft $id")

    private suspend fun applyAction(current: MemoryDraft, action: DraftAction): MemoryDraft =
        when (val result = DraftLifecycleReducer.reduce(current, action)) {
            is ReduceResult.Updated -> if (result.draft === current) current else persist(current.draftEpoch, result.draft)
            is ReduceResult.Rejected -> throw IllegalStateException(result.reason)
            is ReduceResult.DroppedStaleAi -> throw ConcurrentModificationException(result.diagnostic)
        }

    private suspend fun persist(expectedEpoch: Long?, draft: MemoryDraft): MemoryDraft {
        if (!drafts.upsertWithEpochCheck(expectedEpoch, draft)) {
            throw ConcurrentModificationException("Draft epoch changed")
        }
        return draft
    }

    private inline fun <T> attempt(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }
}

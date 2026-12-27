package com.photor.anchor.data

import com.photor.anchor.core.*
import java.util.UUID

fun interface PhotoImportSource : PhotoSource {
    override suspend fun importPhotoIds(): List<String>
}

class LocalPhotoImportSource(photoIds: Iterable<String>) : PhotoImportSource {
    private val photos = photoIds.distinct().also { ids -> require(ids.none(String::isBlank)) }
    override suspend fun importPhotoIds() = photos.toList()
}

interface LocalMemoryStore : DraftStore, EventRepository {
    override suspend fun events(): List<MemoryEvent>
    suspend fun beginEdit(eventId: String, draftId: String, nowMs: Long): MemoryDraft
    override suspend fun deleteEvent(eventId: String, expectedVersion: Long): Boolean
}

/** Process-local transactions. Photo ownership stays with the import source. */
class InMemoryStore : LocalMemoryStore {
    private val lock = Any()
    private val drafts = mutableMapOf<String, MemoryDraft>()
    private val events = mutableMapOf<String, MemoryEvent>()
    private val receipts = mutableMapOf<String, MemoryEvent>()

    override suspend fun receipt(draftId: String) = synchronized(lock) { receipts[draftId] }

    override suspend fun getById(draftId: String) = synchronized(lock) { drafts[draftId] }
    override suspend fun events() = synchronized(lock) { events.values.toList() }

    override suspend fun upsertWithEpochCheck(expectedEpoch: Long?, updated: MemoryDraft) =
        synchronized(lock) {
            val id = updated.draftId
            if (id in receipts || drafts[id]?.draftEpoch != expectedEpoch ||
                (expectedEpoch != null && updated.draftEpoch <= expectedEpoch)
            ) return@synchronized false
            drafts[id] = updated
            true
        }

    override suspend fun beginEdit(eventId: String, draftId: String, nowMs: Long) = synchronized(lock) {
        check(draftId !in drafts && draftId !in receipts)
        val event = events.getValue(eventId)
        val draft = MemoryDraft.edit(draftId, event, nowMs)
        drafts[draftId] = draft
        draft
    }

    override suspend fun deleteEvent(eventId: String, expectedVersion: Long) = synchronized(lock) {
        if (events[eventId]?.version != expectedVersion) return@synchronized false
        events.remove(eventId)
        true
    }

    override suspend fun commit(command: VerifiedCommitCommand): Result<MemoryEvent> = synchronized(lock) {
        runCatching {
            val id = command.draftId
            receipts[id]?.let { return@runCatching it }
            val event = command.verifyAndBuild(drafts.getValue(id), command.targetEventId?.let(events::get))
            events[event.eventId] = event
            receipts[id] = event
            drafts.remove(id)
            event
        }
    }

}

internal fun VerifiedCommitCommand.verifyAndBuild(draft: MemoryDraft, previous: MemoryEvent?): MemoryEvent {
    val current = DraftCommitGate.verifyForCommit(draft).getOrThrow()
    check(draftId == current.draftId && draftEpoch == current.draftEpoch &&
        targetEventId == current.targetEventId && baseEventVersion == current.baseEventVersion &&
        photoIds == current.photoIds && coverPhotoId == current.coverPhotoId && title == current.title &&
        description == current.description && tags == current.tags && provenance == current.provenance &&
        dataOrigin == current.dataOrigin && aiModelTag == current.aiModelTag && confirmedAtMs == current.confirmedAtMs
    ) { "Stale draft command" }
    check(previous?.eventId == targetEventId && previous?.version == baseEventVersion) {
        "Event deleted or version changed"
    }
    return MemoryEvent(
        eventId = previous?.eventId ?: UUID.randomUUID().toString(),
        version = (previous?.version ?: 0L) + 1,
        photoIds = current.photoIds, coverPhotoId = current.coverPhotoId,
        title = current.title, description = current.description, tags = current.tags,
        provenance = current.provenance, dataOrigin = current.dataOrigin, aiModelTag = current.aiModelTag,
        startEpochMs = previous?.startEpochMs, endEpochMs = previous?.endEpochMs,
        locationLabel = previous?.locationLabel, sourceDraftId = draftId,
        confirmedAtMs = current.confirmedAtMs, updatedAtMs = current.confirmedAtMs
    )
}

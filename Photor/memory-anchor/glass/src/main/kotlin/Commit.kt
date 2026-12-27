package com.photor.anchor.core

import com.photor.anchor.contract.ContentProvenance

class VerifiedCommitCommand internal constructor(draft: MemoryDraft) {
    val draftId = draft.draftId
    val draftEpoch = draft.draftEpoch
    val targetEventId = draft.targetEventId
    val baseEventVersion = draft.baseEventVersion
    val photoIds = draft.photoIds
    val coverPhotoId = requireNotNull(draft.coverPhotoId)
    val title = draft.title.trim()
    val description = draft.description
    val tags = draft.tags
    val dataOrigin = draft.dataOrigin
    val aiModelTag = draft.aiModelTag
    val confirmedAtMs = draft.updatedAtMs
    val provenance = when (draft.sourceKind) {
        DraftSourceKind.AI_GENERATED -> ContentProvenance.AI_DRAFT_CONFIRMED
        DraftSourceKind.AI_EDITED -> ContentProvenance.AI_DRAFT_USER_EDITED
        else -> ContentProvenance.MANUAL_CREATED
    }
}

object DraftCommitGate {
    fun verifyForCommit(draft: MemoryDraft): Result<VerifiedCommitCommand> = runCatching {
        check((draft.phase as? DraftPhase.Confirmed)?.confirmedAtEpoch == draft.draftEpoch)
        check(draft.updatedAtMs > 0)
        check(draft.activeAiRequest == null && draft.validPhotos() && draft.title.isNotBlank())
        VerifiedCommitCommand(draft)
    }
}

interface DraftStore {
    suspend fun getById(draftId: String): MemoryDraft?
    suspend fun upsertWithEpochCheck(expectedEpoch: Long?, updated: MemoryDraft): Boolean
}

fun interface AiDraftService {
    suspend fun generate(fence: AiFence, draft: MemoryDraft): Result<AiDraftPayload>
}

fun interface MemoryEventStore {
    /**
     * 同一 draftId 重试返回原事件。首次写入须在同一事务内校验当前确认态、
     * draftEpoch 和目标事件版本，写入事件并消费草稿。拒绝过期凭证。
     */
    suspend fun commit(command: VerifiedCommitCommand): Result<MemoryEvent>
}

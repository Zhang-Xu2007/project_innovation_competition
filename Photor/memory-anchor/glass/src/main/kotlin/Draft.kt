package com.photor.anchor.core

import com.photor.anchor.contract.*
import kotlinx.serialization.Serializable

// ── 1. 严格分离的两大领域聚合 ──

enum class DraftSourceKind { EMPTY, AI_GENERATED, AI_EDITED, MANUAL }
enum class DraftFailureReason { CONSENT_REQUIRED, NETWORK_TIMEOUT, RATE_LIMITED, SERVICE_UNAVAILABLE, INVALID_RESPONSE }

@Serializable
data class AiFence(val draftId: String, val targetEpoch: Long, val requestId: String, val photoSetDigest: String)
@Serializable
data class AiDraftPayload(val title: String, val description: String, val tags: List<String>, val modelTag: String)

@Serializable
sealed interface DraftPhase {
    @Serializable data object PhotoSelected : DraftPhase
    @Serializable data class AiGenerating(val requestId: String, val targetEpoch: Long) : DraftPhase
    @Serializable data object DraftReady : DraftPhase
    @Serializable data object EditingDraft : DraftPhase
    @Serializable data object EditingManual : DraftPhase
    @Serializable data class Confirmed(val confirmedAtEpoch: Long) : DraftPhase
}

@ConsistentCopyVisibility
@Serializable
data class MemoryDraft internal constructor(
    val draftId: String,
    val targetEventId: String? = null,      // 非空代表正在编辑已保存的正式记忆副本
    val baseEventVersion: Long? = null,     // 乐观锁基线版本
    val draftEpoch: Long = 1L,              // 单调递增围栏号
    val phase: DraftPhase = DraftPhase.PhotoSelected,
    val photoIds: List<String>,
    val coverPhotoId: String? = photoIds.firstOrNull(),
    val title: String = "",
    val description: String = "",
    val tags: List<String> = emptyList(),
    val style: RecapStyle = RecapStyle.POETIC,
    val sourceKind: DraftSourceKind = DraftSourceKind.EMPTY,
    val dataOrigin: DataOriginTag = DataOriginTag.REAL_ALBUM,
    val activeAiRequest: AiFence? = null,
    internal val suggestionFence: AiFence? = null,
    val stashedAiSuggestion: AiDraftPayload? = null,
    val lastError: DraftFailureReason? = null,
    val updatedAtMs: Long,
    val aiModelTag: String? = null
) {
    val photoSetDigest: String get() = photoIds.joinToString("") { "${it.length}:$it" }

    companion object {
        fun edit(draftId: String, event: MemoryEvent, nowMs: Long): MemoryDraft {
            require(draftId.isNotBlank())
            return MemoryDraft(
                draftId = draftId, targetEventId = event.eventId, baseEventVersion = event.version,
                phase = DraftPhase.EditingDraft, photoIds = event.photoIds.snapshot(),
                coverPhotoId = event.coverPhotoId, title = event.title, description = event.description,
                tags = event.tags.snapshot(), dataOrigin = event.dataOrigin, aiModelTag = event.aiModelTag, updatedAtMs = nowMs,
                sourceKind = when (event.provenance) {
                    ContentProvenance.AI_DRAFT_CONFIRMED -> DraftSourceKind.AI_GENERATED
                    ContentProvenance.AI_DRAFT_USER_EDITED -> DraftSourceKind.AI_EDITED
                    ContentProvenance.MANUAL_CREATED -> DraftSourceKind.MANUAL
                }
            )
        }

        fun create(draftId: String, photoIds: List<String>, nowMs: Long, origin: DataOriginTag = DataOriginTag.REAL_ALBUM): MemoryDraft {
            require(draftId.isNotBlank())
            return MemoryDraft(draftId, photoIds = photoIds.snapshot(), updatedAtMs = nowMs, dataOrigin = origin)
        }
    }
}

@Serializable
data class MemoryEvent(
    val eventId: String,
    val version: Long,
    val photoIds: List<String>,
    val coverPhotoId: String,
    val title: String,
    val description: String,
    val tags: List<String>,
    val provenance: ContentProvenance,
    val dataOrigin: DataOriginTag,
    val startEpochMs: Long?,
    val endEpochMs: Long?,
    val locationLabel: String?,
    val sourceDraftId: String,
    val confirmedAtMs: Long,
    val updatedAtMs: Long,
    val aiModelTag: String? = null
)

// ── 2. 纯函数草稿状态机与迟到/失败围栏 ──

sealed interface DraftAction {
    data class ReplacePhotos(val photoIds: List<String>, val nowMs: Long) : DraftAction
    data class StartAiRequest(val requestId: String, val style: RecapStyle, val nowMs: Long) : DraftAction
    data class AiSucceeded(val fence: AiFence, val payload: AiDraftPayload, val nowMs: Long) : DraftAction
    data class AiFailed(val fence: AiFence, val reason: DraftFailureReason, val nowMs: Long) : DraftAction
    data class SwitchToManual(val nowMs: Long) : DraftAction
    data class ApplyStashedAiSuggestion(val nowMs: Long) : DraftAction
    data object DismissStashedAiSuggestion : DraftAction
    data class UpdateContent(val title: String? = null, val description: String? = null, val tags: List<String>? = null, val coverPhotoId: String? = null, val nowMs: Long) : DraftAction
    data class Confirm(val nowMs: Long) : DraftAction
}

sealed interface ReduceResult {
    data class Updated(val draft: MemoryDraft) : ReduceResult
    data class Rejected(val draft: MemoryDraft, val reason: String) : ReduceResult
    data class DroppedStaleAi(val draft: MemoryDraft, val diagnostic: String) : ReduceResult
}

internal fun <T> List<T>.snapshot(): List<T> = java.util.Collections.unmodifiableList(ArrayList(this))

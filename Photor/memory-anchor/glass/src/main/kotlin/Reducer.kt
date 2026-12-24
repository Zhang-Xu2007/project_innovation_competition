package com.photor.anchor.core

import com.photor.anchor.core.DraftAction.*
import com.photor.anchor.core.DraftPhase.*
import com.photor.anchor.core.ReduceResult.*

internal fun MemoryDraft.validPhotos() =
    photoIds.isNotEmpty() && photoIds.toSet().size == photoIds.size &&
        photoIds.none { it.isBlank() } && coverPhotoId in photoIds

object DraftLifecycleReducer {
    fun reduce(current: MemoryDraft, action: DraftAction): ReduceResult = with(current) {
        val next = draftEpoch + 1
        fun advance(state: DraftPhase, time: Long) = copy(
            phase = state, draftEpoch = next, updatedAtMs = time, lastError = null,
            activeAiRequest = null, suggestionFence = null, stashedAiSuggestion = null
        )
        fun edit(state: DraftPhase, time: Long) = advance(state, time).copy(
            suggestionFence = activeAiRequest ?: suggestionFence,
            stashedAiSuggestion = stashedAiSuggestion,
            sourceKind = when (sourceKind) {
                DraftSourceKind.AI_GENERATED, DraftSourceKind.AI_EDITED -> DraftSourceKind.AI_EDITED
                else -> DraftSourceKind.MANUAL
            }
        )
        fun applyAi(payload: AiDraftPayload, time: Long) = Updated(
            advance(DraftReady, time).copy(
                title = payload.title, description = payload.description,
                tags = payload.tags.snapshot(), aiModelTag = payload.modelTag, sourceKind = DraftSourceKind.AI_GENERATED
            )
        )
        fun stale() = DroppedStaleAi(current, "stale_ai_dropped")
        when (action) {
            is StartAiRequest -> {
                if (!validPhotos() || action.requestId.isBlank()) return Rejected(current, "照片或请求编号无效")
                val fence = AiFence(draftId, next, action.requestId, photoSetDigest)
                Updated(advance(AiGenerating(action.requestId, next), action.nowMs).copy(
                    style = action.style, activeAiRequest = fence
                ))
            }
            is AiSucceeded -> when (action.fence) {
                activeAiRequest -> applyAi(action.payload, action.nowMs)
                suggestionFence -> Updated(copy(
                    draftEpoch = next, updatedAtMs = action.nowMs, suggestionFence = null,
                    stashedAiSuggestion = action.payload.copy(tags = action.payload.tags.snapshot())
                ))
                else -> stale()
            }
            is AiFailed -> if (action.fence != activeAiRequest) stale()
                else Updated(advance(EditingManual, action.nowMs).copy(lastError = action.reason))
            is SwitchToManual -> Updated(edit(EditingManual, action.nowMs))
            is UpdateContent -> {
                if (action.coverPhotoId != null && action.coverPhotoId !in photoIds)
                    return Rejected(current, "封面必须来自当前照片")
                val state = if (phase == EditingManual || sourceKind == DraftSourceKind.EMPTY)
                    EditingManual else EditingDraft
                Updated(edit(state, action.nowMs).copy(
                    title = action.title ?: title, description = action.description ?: description,
                    tags = action.tags?.snapshot() ?: tags, coverPhotoId = action.coverPhotoId ?: coverPhotoId
                ))
            }
            is ReplacePhotos -> {
                val photos = action.photoIds.snapshot()
                Updated(advance(EditingDraft, action.nowMs).copy(
                    photoIds = photos, coverPhotoId = coverPhotoId?.takeIf { it in photos } ?: photos.firstOrNull(),
                    sourceKind = if (sourceKind == DraftSourceKind.AI_GENERATED) DraftSourceKind.AI_EDITED else sourceKind
                ))
            }
            is ApplyStashedAiSuggestion -> stashedAiSuggestion?.let { applyAi(it, action.nowMs) }
                ?: Rejected(current, "没有可用建议")
            DismissStashedAiSuggestion -> if (stashedAiSuggestion == null) Rejected(current, "没有可用建议")
                else Updated(copy(stashedAiSuggestion = null, draftEpoch = next))
            is Confirm -> when {
                action.nowMs <= 0 -> Rejected(current, "确认时间无效")
                !validPhotos() || title.isBlank() -> Rejected(current, "请保留照片并填写标题")
                activeAiRequest != null -> Rejected(current, "生成中，请先切换手动")
                phase is Confirmed -> Updated(current)
                else -> Updated(advance(Confirmed(next), action.nowMs))
            }
        }
    }
}

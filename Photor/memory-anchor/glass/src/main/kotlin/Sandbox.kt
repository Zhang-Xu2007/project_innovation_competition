package com.photor.anchor.sandbox

import com.photor.anchor.cloud.CloudAiDraftService
import com.photor.anchor.core.MemoryEvent
import com.photor.anchor.core.MemoryAnchorService
import com.photor.anchor.core.PhotoSource
import com.photor.anchor.data.LocalMemoryStore
import com.photor.anchor.data.LocalPhotoImportSource

fun sandboxService(
    store: LocalMemoryStore,
    source: PhotoSource = LocalPhotoImportSource(listOf("sample-river", "sample-bridge"))
): MemoryAnchorService = MemoryAnchorService(
    drafts = store,
    events = store,
    photos = source,
    ai = CloudAiDraftService()
)

/** Small, platform-neutral state model used by the phone entry point and JVM tests. */
enum class WorkbenchScreen { EMPTY, EDITING, SAVED_LIST, DETAIL }
data class WorkbenchState(
    val screen: WorkbenchScreen = WorkbenchScreen.EMPTY,
    val draftId: String? = null,
    val saved: List<MemoryEvent> = emptyList(),
    val detail: MemoryEvent? = null,
    val message: String = ""
)

class PhoneWorkbench(private val service: MemoryAnchorService) {
    var state: WorkbenchState = WorkbenchState()
        private set

    suspend fun pickPhotos() {
        val draft = service.createDraftFromPhotos(com.photor.anchor.contract.DataOriginTag.DEMO_FIXTURE).getOrThrow()
        state = state.copy(screen = WorkbenchScreen.EDITING, draftId = draft.draftId, message = "已选 ${draft.photoIds.size} 张照片")
    }
    suspend fun generateAiDraft() {
        val id = requireNotNull(state.draftId)
        service.requestAiDraft(id).getOrThrow()
        state = state.copy(screen = WorkbenchScreen.EDITING, message = "AI 草稿已生成，可编辑")
    }
    suspend fun edit(title: String, description: String, tags: List<String>) {
        val id = requireNotNull(state.draftId)
        service.updateDraftContent(id, title = title, description = description, tags = tags).getOrThrow()
        state = state.copy(message = "已更新内容")
    }
    suspend fun confirm() {
        service.confirmDraft(requireNotNull(state.draftId)).getOrThrow()
        state = state.copy(message = "已确认")
    }
    suspend fun save() {
        service.saveConfirmedDraft(requireNotNull(state.draftId)).getOrThrow()
        state = state.copy(screen = WorkbenchScreen.SAVED_LIST, saved = service.savedEvents(), message = "已保存")
    }
    suspend fun openDetail(eventId: String): MemoryEvent {
        val event = service.savedEvents().single { it.eventId == eventId }
        state = state.copy(screen = WorkbenchScreen.DETAIL, detail = event)
        return event
    }
}

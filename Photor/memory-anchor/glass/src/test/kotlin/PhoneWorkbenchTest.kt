package com.photor.anchor.sandbox

import com.photor.anchor.data.InMemoryStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneWorkbenchTest {
    @Test fun phoneFlowSupportsPickAiEditConfirmSaveListAndDetail() = runBlocking {
        val workbench = PhoneWorkbench(sandboxService(InMemoryStore()))
        workbench.pickPhotos()
        workbench.generateAiDraft()
        assertEquals(WorkbenchScreen.EDITING, workbench.state.screen)
        workbench.edit(title = "江边散步", description = "桥边的风很轻", tags = listOf("散步"))
        workbench.confirm()
        workbench.save()
        assertEquals(WorkbenchScreen.SAVED_LIST, workbench.state.screen)
        assertEquals(1, workbench.state.saved.size)
        val detail = workbench.openDetail(workbench.state.saved.single().eventId)
        assertEquals("江边散步", detail.title)
        assertTrue(detail.photoIds.isNotEmpty())
    }
}

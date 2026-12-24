package com.swc.memoryanchor.core

import com.swc.memoryanchor.core.UserEditKeys.AlignmentOutcome
import org.junit.Assert.assertEquals
import org.junit.Test

class UserEditKeysTest {

    @Test
    fun `stable logical keys are built deterministically`() {
        assertEquals("section:2024-12-12:EVENING", UserEditKeys.sectionKey("2024-12-12", "EVENING"))
        assertEquals("section:undated:UNDATED", UserEditKeys.sectionKey(null, "UNDATED"))
        assertEquals("knowledge:天津之眼:LANDMARK", UserEditKeys.knowledgeKey("天津之眼", "LANDMARK"))
    }

    // ── §6.5-6：局部重排对位 / 隐藏 / 孤立 3 用例 ──

    @Test
    fun `edit whose target still exists after re-chaptering stays aligned`() {
        val edits = listOf(
            UserEditKeys.EditRecord("e1", "section:2024-12-12:EVENING", "heading", "我的夜晚", hidden = false)
        )
        val present = setOf("section:2024-12-12:EVENING", "section:2024-12-13:MORNING")
        val results = UserEditKeys.realign(edits, present)
        assertEquals(AlignmentOutcome.ALIGNED, results.single().outcome)
    }

    @Test
    fun `hidden edit on surviving target keeps hidden semantics`() {
        val edits = listOf(
            UserEditKeys.EditRecord("e2", "knowledge:天津之眼:LANDMARK", "insight", null, hidden = true)
        )
        val present = setOf("knowledge:天津之眼:LANDMARK")
        val results = UserEditKeys.realign(edits, present)
        assertEquals(AlignmentOutcome.HIDDEN, results.single().outcome)
    }

    @Test
    fun `edit whose target vanished after re-chaptering becomes orphaned not silently lost`() {
        // AI 局部重排后原 Day1 EVENING 章节消失 —— 修订必须孤立待确认，绝不错贴相邻天
        val edits = listOf(
            UserEditKeys.EditRecord("e3", "section:2024-12-12:EVENING", "heading", "我的夜晚", hidden = false)
        )
        val present = setOf("section:2024-12-13:MORNING")
        val results = UserEditKeys.realign(edits, present)
        assertEquals(AlignmentOutcome.ORPHANED, results.single().outcome)
    }
}

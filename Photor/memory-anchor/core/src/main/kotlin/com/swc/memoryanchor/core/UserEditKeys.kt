package com.swc.memoryanchor.core

/**
 * 人工修订的稳定逻辑键与局部重排对位（§3.3③，P1-3）。
 * 章节键 section:<localDay>:<daySlot>；知识键 knowledge:<entityName>:<entityType>。
 * 局部重排后按同一套逻辑键重判：命中 → 对位/隐藏；落空 → 孤立修订（进待确认区，绝不静默丢失）。
 */
object UserEditKeys {

    fun sectionKey(localDay: String?, daySlot: String): String =
        "section:${localDay ?: "undated"}:$daySlot"

    fun knowledgeKey(entityName: String, entityType: String): String =
        "knowledge:$entityName:$entityType"

    enum class AlignmentOutcome { ALIGNED, HIDDEN, ORPHANED }

    data class EditRecord(
        val editId: String,
        val targetKey: String,
        val field: String,
        val value: String?,
        val hidden: Boolean
    )

    data class AlignmentResult(
        val editId: String,
        val outcome: AlignmentOutcome,
        val targetKey: String
    )

    /**
     * 依据新一轮 AI 重排产出的目标键集合，对人工修订逐条重判：
     * - 目标存在且未隐藏 → ALIGNED（对位成功）；
     * - 目标存在且用户选择隐藏 → HIDDEN（保留隐藏语义）；
     * - 目标消失 → ORPHANED（孤立，进待确认区，避免错贴相邻天或静默丢失）。
     */
    fun realign(edits: List<EditRecord>, presentTargetKeys: Set<String>): List<AlignmentResult> =
        edits.map { edit ->
            val outcome = when {
                edit.targetKey !in presentTargetKeys -> AlignmentOutcome.ORPHANED
                edit.hidden -> AlignmentOutcome.HIDDEN
                else -> AlignmentOutcome.ALIGNED
            }
            AlignmentResult(edit.editId, outcome, edit.targetKey)
        }
}

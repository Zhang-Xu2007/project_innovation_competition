package com.swc.memoryanchor.data.repo

import kotlinx.serialization.encodeToString
import com.swc.memoryanchor.contract.PhotoAnnotation
import com.swc.memoryanchor.data.db.AnnotationEntity
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * annotation.tags_json 内部编码格式：结构化 JSON 对象而非平铺数组，
 * 保证 landmarks/foods/peopleClues/activities/moodTone 可逆往返（评分/说明另有专列）。
 * EnrichmentWorker 写、RoomAnchorStore/ThemeCardRepository 读，必须共用同一编解码。
 */
internal object AnnotationTagsCodec {

    @Serializable
    private data class TagsPayload(
        val landmarks: List<String> = emptyList(),
        val foods: List<String> = emptyList(),
        val peopleClues: List<String> = emptyList(),
        val activities: List<String> = emptyList(),
        val moodTone: String = ""
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encode(annotation: PhotoAnnotation): String = json.encodeToString(
        TagsPayload(
            landmarks = annotation.landmarks,
            foods = annotation.foods,
            peopleClues = annotation.peopleClues,
            activities = annotation.activities,
            moodTone = annotation.moodTone
        )
    )

    fun decode(entity: AnnotationEntity): PhotoAnnotation {
        val payload = runCatching { json.decodeFromString<TagsPayload>(entity.tagsJson) }
            .getOrDefault(TagsPayload())
        return PhotoAnnotation(
            landmarks = payload.landmarks,
            foods = payload.foods,
            peopleClues = payload.peopleClues,
            activities = payload.activities,
            moodTone = payload.moodTone,
            aestheticScore = entity.aestheticScore,
            representativeScore = entity.representativeScore,
            caption = entity.caption
        )
    }

    /** 章节级 tags 仍是平铺字符串数组（与 AI 注释无关的渲染标签）。 */
    fun encodeStringList(tags: List<String>): String = json.encodeToString(tags)

    fun decodeStringList(tagsJson: String): List<String> = runCatching {
        json.decodeFromString<List<String>>(tagsJson)
    }.getOrDefault(emptyList())
}

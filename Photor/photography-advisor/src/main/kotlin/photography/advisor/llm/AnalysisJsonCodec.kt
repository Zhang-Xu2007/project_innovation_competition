package photography.advisor.llm

import java.util.Locale
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import photography.advisor.model.AdjustmentDirection
import photography.advisor.model.AdjustmentTarget
import photography.advisor.model.AnalysisSource
import photography.advisor.model.DiagnosticIssue
import photography.advisor.model.EditingAdjustment
import photography.advisor.model.FilterCatalogItem
import photography.advisor.model.FilterRecommendation
import photography.advisor.model.IssueActionType
import photography.advisor.model.IssueCategory
import photography.advisor.model.IssueSeverity
import photography.advisor.model.ObjectiveMetrics
import photography.advisor.model.OfflineDemoPreset
import photography.advisor.model.PhotoAnalysisResult
import photography.advisor.model.SceneType

class AnalysisCodecException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

data class ExtractedCompletion(
    val content: String,
    val modelId: String
)

/**
 * Single-file JSON codec for filter catalog assets, OpenAI-compatible chat payloads,
 * and hardened validation/sanitization of multimodal model outputs.
 */
object AnalysisJsonCodec {

    private val LEADING_BULLET_REGEX = Regex("^([\\-*•]+|\\d+[.、)）])\\s*")
    private val TRAILING_COMMA_REGEX = Regex(",\\s*([}\\]])")

    fun parseFilterCatalog(jsonText: String): List<FilterCatalogItem> {
        val root = try {
            JSONObject(jsonText)
        } catch (e: JSONException) {
            throw AnalysisCodecException("Invalid filter_catalog.json root object", e)
        }
        val filtersArray = root.optJSONArray("filters")
            ?: throw AnalysisCodecException("filter_catalog.json missing 'filters' array")

        val items = ArrayList<FilterCatalogItem>(filtersArray.length())
        val seenIds = HashSet<String>()
        for (i in 0 until filtersArray.length()) {
            val obj = filtersArray.optJSONObject(i)
                ?: throw AnalysisCodecException("Filter entry at index $i is not a JSON object")
            val filterId = optNonEmptyString(obj, "filterId", "id")
            val displayName = optNonEmptyString(obj, "displayName", "display_name")
            val styleSummary = optNonEmptyString(obj, "styleSummary", "style_summary")
            val bestFor = optNonEmptyString(obj, "bestFor", "best_for")
            val avoidWhen = optNonEmptyString(obj, "avoidWhen", "avoid_when")

            if (filterId.isEmpty() || displayName.isEmpty() ||
                styleSummary.isEmpty() || bestFor.isEmpty() || avoidWhen.isEmpty()
            ) {
                throw AnalysisCodecException("Filter entry at index $i missing required catalog fields")
            }
            if (!seenIds.add(filterId)) {
                throw AnalysisCodecException("Duplicate filterId in catalog: $filterId")
            }
            val scenesArray = obj.optJSONArray("suitableScenes") ?: obj.optJSONArray("suitable_scenes")
            val scenes = buildList {
                if (scenesArray != null) {
                    for (s in 0 until scenesArray.length()) {
                        val rawScene = scenesArray.optString(s, "").trim()
                        parseEnumOrNull<SceneType>(rawScene)?.let { add(it) }
                    }
                }
            }
            if (scenes.isEmpty()) {
                throw AnalysisCodecException("Filter '$filterId' has no valid suitableScenes")
            }
            items.add(
                FilterCatalogItem(
                    filterId = filterId,
                    displayName = displayName,
                    suitableScenes = scenes,
                    styleSummary = styleSummary,
                    bestFor = bestFor,
                    avoidWhen = avoidWhen
                )
            )
        }
        if (items.isEmpty()) {
            throw AnalysisCodecException("filter_catalog.json contains zero filters")
        }
        return items
    }

    fun parseOfflineDemoPresets(
        jsonText: String,
        allowedFilters: List<FilterCatalogItem>
    ): Map<SceneType, OfflineDemoPreset> {
        val root = try {
            JSONObject(jsonText)
        } catch (e: JSONException) {
            throw AnalysisCodecException("Invalid offline_demo_presets.json root object", e)
        }
        val presetsArray = root.optJSONArray("presets")
            ?: throw AnalysisCodecException("offline_demo_presets.json missing 'presets' array")

        val catalogById = allowedFilters.associateBy { it.filterId }
        val result = LinkedHashMap<SceneType, OfflineDemoPreset>()

        for (i in 0 until presetsArray.length()) {
            val obj = presetsArray.optJSONObject(i)
                ?: throw AnalysisCodecException("Offline preset at index $i is not a JSON object")
            val rawScene = optNonEmptyString(obj, "sceneType", "scene_type")
            val sceneType = parseEnumOrNull<SceneType>(rawScene)
                ?: throw AnalysisCodecException("Invalid sceneType '$rawScene' in offline preset at index $i")
            if (result.containsKey(sceneType)) {
                throw AnalysisCodecException("Duplicate sceneType '${sceneType.name}' in offline_demo_presets.json")
            }
            val summary = optNonEmptyString(obj, "summary")
            if (summary.isEmpty()) {
                throw AnalysisCodecException("Offline preset '${sceneType.name}' missing summary")
            }

            val strengths = readCleanedStringList(optArray(obj, "strengths"), maxItems = 5)
            val issues = parseIssues(optArray(obj, "issues"))
            val shootingSuggestions = readCleanedStringList(
                optArray(obj, "shootingSuggestions", "shooting_suggestions"),
                maxItems = 5
            )
            val editingAdjustments = parseEditingAdjustments(
                optArray(obj, "editingAdjustments", "editing_adjustments")
            )

            val rawFilters = optArray(obj, "recommendedFilters", "recommended_filters")
                ?: throw AnalysisCodecException("Offline preset '${sceneType.name}' missing recommendedFilters")
            val validatedFilters = mutableListOf<FilterRecommendation>()
            val seenFilterIds = HashSet<String>()
            for (f in 0 until rawFilters.length()) {
                val filterObj = rawFilters.optJSONObject(f) ?: continue
                val filterId = optNonEmptyString(filterObj, "filterId", "filter_id")
                val catalogItem = catalogById[filterId]
                    ?: throw AnalysisCodecException(
                        "Offline preset '${sceneType.name}' references unknown filterId '$filterId'"
                    )
                if (!seenFilterIds.add(catalogItem.filterId)) continue
                val reason = optNonEmptyString(filterObj, "reason").ifEmpty { catalogItem.styleSummary }
                validatedFilters.add(
                    FilterRecommendation(
                        filterId = catalogItem.filterId,
                        displayName = catalogItem.displayName,
                        reason = reason
                    )
                )
            }
            if (validatedFilters.isEmpty()) {
                throw AnalysisCodecException("Offline preset '${sceneType.name}' has zero valid filters")
            }

            result[sceneType] = OfflineDemoPreset(
                sceneType = sceneType,
                summary = summary,
                strengths = strengths,
                issues = issues,
                shootingSuggestions = shootingSuggestions,
                editingAdjustments = editingAdjustments,
                recommendedFilters = validatedFilters.take(3)
            )
        }

        val missingScenes = SceneType.entries.filter { it !in result }
        if (missingScenes.isNotEmpty()) {
            throw AnalysisCodecException(
                "offline_demo_presets.json missing presets for scenes: ${missingScenes.joinToString { it.name }}"
            )
        }
        return result
    }

    fun encodeChatCompletionRequest(
        config: VisionLlmConfig,
        request: VisionLlmRequest,
        imageBase64: String
    ): String {
        val imageDataUrl = "data:${request.imagePayload.mimeType};base64,$imageBase64"

        val textPart = JSONObject()
            .put("type", "text")
            .put("text", request.userPrompt)

        val imageUrlObj = JSONObject()
            .put("url", imageDataUrl)

        val imagePart = JSONObject()
            .put("type", "image_url")
            .put("image_url", imageUrlObj)

        val userContent = JSONArray()
            .put(textPart)
            .put(imagePart)

        val systemMessage = JSONObject()
            .put("role", "system")
            .put("content", request.systemPrompt)

        val userMessage = JSONObject()
            .put("role", "user")
            .put("content", userContent)

        val payload = JSONObject()
            .put("model", config.model)
            .put("messages", JSONArray().put(systemMessage).put(userMessage))
            .put("temperature", config.temperature)
            .put("max_tokens", config.maxTokens)

        if (config.enforceJsonObjectResponseFormat) {
            val qwen=config.baseUrl.trimEnd('/')=="http://127.0.0.1:11434/v1" && config.model=="qwen3-vl:4b-instruct"
            payload.put("response_format", if(qwen) LocalAdvisorFormat.create() else JSONObject().put("type", "json_object"))
        }

        return payload.toString()
    }

    fun extractChatCompletionContent(responseBody: String, fallbackModel: String): ExtractedCompletion {
        val root = try {
            JSONObject(responseBody)
        } catch (e: JSONException) {
            throw AnalysisCodecException("Model HTTP response is not valid JSON", e)
        }

        val modelId = root.optString("model", "").trim().ifEmpty { fallbackModel }
        val choices = root.optJSONArray("choices")
        if (choices == null || choices.length() == 0) {
            throw AnalysisCodecException("Model response missing non-empty 'choices' array")
        }
        val firstChoice = choices.optJSONObject(0)
            ?: throw AnalysisCodecException("First choice entry is not a JSON object")
        val message = firstChoice.optJSONObject("message")
            ?: throw AnalysisCodecException("First choice missing 'message' object")

        val rawContentAny = message.opt("content")
            ?: throw AnalysisCodecException("Message missing 'content'")

        val contentText = when (rawContentAny) {
            is String -> rawContentAny
            is JSONArray -> {
                val sb = StringBuilder()
                for (i in 0 until rawContentAny.length()) {
                    val part = rawContentAny.opt(i)
                    when (part) {
                        is String -> sb.append(part)
                        is JSONObject -> {
                            val text = part.optString("text", "")
                            if (text.isNotEmpty()) sb.append(text)
                        }
                    }
                }
                sb.toString()
            }
            else -> throw AnalysisCodecException("Unsupported message content type")
        }.trim()

        if (contentText.isEmpty()) {
            throw AnalysisCodecException("Model message content is empty")
        }
        return ExtractedCompletion(content = contentText, modelId = modelId)
    }

    fun parseAndValidateAnalysisResult(
        rawModelContent: String,
        objectiveMetrics: ObjectiveMetrics,
        allowedFilters: List<FilterCatalogItem>,
        source: AnalysisSource = AnalysisSource.CLOUD_LLM
    ): PhotoAnalysisResult {
        val root = parseRootJsonObject(rawModelContent)

        val rawSummary = root.opt("summary")
        if (rawSummary !is String) {
            throw AnalysisCodecException("Model JSON field 'summary' must be a non-empty string")
        }
        val summary = rawSummary.trim()
        if (summary.isEmpty()) {
            throw AnalysisCodecException("Model JSON missing required non-empty field 'summary'")
        }

        val sceneType = parseEnumOrFallback(
            raw = optNonEmptyString(root, "sceneType", "scene_type"),
            fallback = SceneType.OTHER
        )

        val strengths = readCleanedStringList(
            array = optArray(root, "strengths"),
            maxItems = 5
        )
        val shootingSuggestions = readCleanedStringList(
            array = optArray(root, "shootingSuggestions", "shooting_suggestions", "shooting_tips"),
            maxItems = 5
        )
        val issues = parseIssues(optArray(root, "issues"))
        val editingAdjustments = parseEditingAdjustments(
            optArray(root, "editingAdjustments", "editing_adjustments")
        )
        val recommendedFilters = parseRecommendedFilters(
            array = optArray(root, "recommendedFilters", "recommended_filters"),
            allowedFilters = allowedFilters
        )
        if (allowedFilters.isNotEmpty() && recommendedFilters.isEmpty()) {
            throw AnalysisCodecException(
                "Model output contains zero valid whitelisted filters from filter_catalog"
            )
        }

        return PhotoAnalysisResult(
            sceneType = sceneType,
            summary = summary,
            strengths = strengths,
            issues = issues,
            shootingSuggestions = shootingSuggestions,
            editingAdjustments = editingAdjustments,
            recommendedFilters = recommendedFilters,
            objectiveMetrics = objectiveMetrics,
            source = source
        )
    }

    private fun parseRootJsonObject(rawText: String): JSONObject {
        val candidate = extractJsonObjectText(rawText)
        try {
            return JSONObject(candidate)
        } catch (_: JSONException) {
            val repaired = repairJsonCandidate(candidate)
            return try {
                JSONObject(repaired)
            } catch (e: JSONException) {
                throw AnalysisCodecException("Model output is not a valid JSON object", e)
            }
        }
    }

    /**
     * Extracts the balanced outermost JSON object from text that may contain markdown fences
     * or conversational preamble/epilogue.
     */
    internal fun extractJsonObjectText(rawText: String): String {
        val stripped = rawText.trim().trimStart('\uFEFF')
        var start = -1
        var depth = 0
        var inString = false
        var escaped = false

        for (i in stripped.indices) {
            val ch = stripped[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
                continue
            }
            when (ch) {
                '"' -> inString = true
                '{' -> {
                    if (depth == 0) start = i
                    depth++
                }
                '}' -> {
                    if (depth > 0) {
                        depth--
                        if (depth == 0 && start >= 0) {
                            return stripped.substring(start, i + 1)
                        }
                    }
                }
            }
        }
        throw AnalysisCodecException("Could not locate balanced JSON object in model output")
    }

    /**
     * Conservative repair pass for common LLM punctuation quirks (full-width JSON structural
     * delimiters outside string literals, plus trailing commas before '}' or ']').
     */
    private fun repairJsonCandidate(json: String): String {
        val normalized = StringBuilder(json.length)
        var inString = false
        var escaped = false

        for (ch in json) {
            if (inString) {
                if (escaped) {
                    escaped = false
                    normalized.append(ch)
                } else if (ch == '\\') {
                    escaped = true
                    normalized.append(ch)
                } else if (ch == '"' || ch == '”') {
                    inString = false
                    normalized.append('"')
                } else {
                    normalized.append(ch)
                }
                continue
            }
            when (ch) {
                '"', '“', '”' -> {
                    inString = true
                    normalized.append('"')
                }
                '：' -> normalized.append(':')
                '，' -> normalized.append(',')
                else -> normalized.append(ch)
            }
        }
        return TRAILING_COMMA_REGEX.replace(normalized.toString(), "$1")
    }

    private fun parseIssues(array: JSONArray?): List<DiagnosticIssue> {
        if (array == null) return emptyList()
        val result = mutableListOf<DiagnosticIssue>()
        val seenKeys = HashSet<String>()

        for (i in 0 until array.length()) {
            if (result.size >= 8) break
            val obj = array.optJSONObject(i) ?: continue
            val title = optNonEmptyString(obj, "title")
            val evidence = optNonEmptyString(obj, "evidence", "detail")
            val suggestion = optNonEmptyString(obj, "suggestion")
            if (title.isEmpty() && evidence.isEmpty() && suggestion.isEmpty()) continue

            val category = parseEnumOrFallback(
                raw = optNonEmptyString(obj, "category"),
                fallback = IssueCategory.OTHER
            )
            val severity = parseEnumOrFallback(
                raw = optNonEmptyString(obj, "severity"),
                fallback = IssueSeverity.MEDIUM
            )
            val actionType = parseEnumOrFallback(
                raw = optNonEmptyString(obj, "actionType", "action_type"),
                fallback = IssueActionType.POST_EDIT
            )

            val resolvedTitle = title.ifEmpty { category.name }
            val dedupKey = "${category.name}|${resolvedTitle.lowercase(Locale.ROOT)}"
            if (!seenKeys.add(dedupKey)) continue

            result.add(
                DiagnosticIssue(
                    category = category,
                    severity = severity,
                    actionType = actionType,
                    title = resolvedTitle,
                    evidence = evidence.ifEmpty { resolvedTitle },
                    suggestion = suggestion.ifEmpty { evidence.ifEmpty { resolvedTitle } }
                )
            )
        }
        return result
    }

    private fun parseEditingAdjustments(array: JSONArray?): List<EditingAdjustment> {
        if (array == null) return emptyList()
        val result = mutableListOf<EditingAdjustment>()
        val seenTargets = HashSet<AdjustmentTarget>()

        for (i in 0 until array.length()) {
            if (result.size >= 8) break
            val obj = array.optJSONObject(i) ?: continue
            val target = parseEnumOrNull<AdjustmentTarget>(optNonEmptyString(obj, "target")) ?: continue
            val direction = parseEnumOrFallback(
                raw = optNonEmptyString(obj, "direction"),
                fallback = AdjustmentDirection.ADJUST
            )
            val reason = optNonEmptyString(obj, "reason")
            if (reason.isEmpty()) continue
            if (!seenTargets.add(target)) {
                // Keep first valid adjustment per target to eliminate duplicate/conflicting entries.
                continue
            }

            result.add(
                EditingAdjustment(
                    target = target,
                    direction = direction,
                    reason = reason,
                    suggestedValue = null
                )
            )
        }
        return result
    }

    private fun parseRecommendedFilters(
        array: JSONArray?,
        allowedFilters: List<FilterCatalogItem>
    ): List<FilterRecommendation> {
        if (array == null) return emptyList()
        val catalogById = allowedFilters.associateBy { it.filterId }
        val result = mutableListOf<FilterRecommendation>()
        val seenIds = HashSet<String>()

        for (i in 0 until array.length()) {
            if (result.size >= 3) break
            val obj = array.optJSONObject(i) ?: continue
            val rawId = optNonEmptyString(obj, "filterId", "filter_id")
            if (rawId.isEmpty()) continue

            val catalogItem = catalogById[rawId]
                ?: catalogById[rawId.uppercase(Locale.ROOT)]
                ?: continue
            if (!seenIds.add(catalogItem.filterId)) continue

            val reason = optNonEmptyString(obj, "reason")
                .ifEmpty { catalogItem.styleSummary }

            result.add(
                FilterRecommendation(
                    filterId = catalogItem.filterId,
                    displayName = catalogItem.displayName,
                    reason = reason
                )
            )
        }
        return result
    }

    private fun readCleanedStringList(array: JSONArray?, maxItems: Int): List<String> {
        if (array == null) return emptyList()
        val result = mutableListOf<String>()
        val seen = HashSet<String>()
        for (i in 0 until array.length()) {
            if (result.size >= maxItems) break
            val raw = array.optString(i, "").trim()
            val cleaned = LEADING_BULLET_REGEX.replace(raw, "").trim()
            if (cleaned.isEmpty()) continue
            val normKey = cleaned.lowercase(Locale.ROOT)
            if (seen.add(normKey)) {
                result.add(cleaned)
            }
        }
        return result
    }

    private fun optArray(obj: JSONObject, vararg keys: String): JSONArray? {
        for (key in keys) {
            val arr = obj.optJSONArray(key)
            if (arr != null) return arr
        }
        return null
    }

    private fun optNonEmptyString(obj: JSONObject, vararg keys: String): String {
        for (key in keys) {
            if (!obj.has(key) || obj.isNull(key)) continue
            val value = obj.optString(key, "").trim()
            if (value.isNotEmpty() && !value.equals("null", ignoreCase = true)) {
                return value
            }
        }
        return ""
    }

    private inline fun <reified T : Enum<T>> parseEnumOrNull(raw: String): T? {
        val normalized = raw.trim().uppercase(Locale.ROOT).replace('-', '_').replace(' ', '_')
        if (normalized.isEmpty()) return null
        return enumValues<T>().firstOrNull { it.name == normalized }
    }

    private inline fun <reified T : Enum<T>> parseEnumOrFallback(raw: String, fallback: T): T {
        return parseEnumOrNull<T>(raw) ?: fallback
    }
}

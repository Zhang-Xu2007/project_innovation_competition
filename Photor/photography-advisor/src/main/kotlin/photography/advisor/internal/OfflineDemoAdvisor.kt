package photography.advisor.internal

import java.util.Locale
import photography.advisor.model.AnalysisRequest
import photography.advisor.model.AnalysisSource
import photography.advisor.model.FilterCatalogItem
import photography.advisor.model.FilterRecommendation
import photography.advisor.model.ObjectiveMetrics
import photography.advisor.model.OfflineDemoPreset
import photography.advisor.model.PhotoAnalysisResult
import photography.advisor.model.SceneType

/**
 * Deterministic, zero-network offline demo advisor.
 *
 * Uses measured 6 neutral pixel statistics strictly to dispatch reproducible demo presets for
 * offline presentation; it never claims to perform cloud multimodal vision inference.
 */
class OfflineDemoAdvisor {

    fun analyze(
        request: AnalysisRequest,
        metrics: ObjectiveMetrics,
        skills: PhotographySkillBundle
    ): PhotoAnalysisResult {
        val matchedScene = selectSceneDeterministically(metrics)
        val preset = skills.offlineDemoPresets[matchedScene]
            ?: skills.offlineDemoPresets[SceneType.OTHER]
            ?: throw IllegalStateException("Missing offline demo presets for ${matchedScene.name} and OTHER")

        val resolvedFilters = resolveFiltersWithStylePreference(
            preset = preset,
            stylePreference = request.stylePreference,
            catalog = skills.filterCatalog
        )

        val metricsSummary = String.format(
            Locale.US,
            "（离线演示模式 · 非云端AI视觉推理；基于本机像素实测：平均亮度 %.2f、高光占比 %.1f%%、暗部占比 %.1f%%、饱和度 %.2f、红蓝比 %.2f）",
            metrics.meanLuminance,
            metrics.brightPixelRatio * 100f,
            metrics.darkPixelRatio * 100f,
            metrics.meanSaturation,
            metrics.redBlueRatio
        )

        val sanitizedAdjustments = preset.editingAdjustments.map { adj ->
            adj.copy(suggestedValue = null)
        }

        return PhotoAnalysisResult(
            sceneType = preset.sceneType,
            summary = "${preset.summary} $metricsSummary",
            strengths = preset.strengths,
            issues = preset.issues,
            shootingSuggestions = preset.shootingSuggestions,
            editingAdjustments = sanitizedAdjustments,
            recommendedFilters = resolvedFilters,
            objectiveMetrics = metrics,
            source = AnalysisSource.OFFLINE_DEMO
        )
    }

    /**
     * Deterministic, reproducible rule-based preset routing from the 6 neutral pixel metrics.
     */
    internal fun selectSceneDeterministically(metrics: ObjectiveMetrics): SceneType {
        // Dark overall frame with noticeable shadow area -> NIGHT demo preset
        if (metrics.meanLuminance < 0.28f && metrics.darkPixelRatio > 0.35f) {
            return SceneType.NIGHT
        }
        // High dynamic spread with bright sky/highlight presence and crisp saturation -> LANDSCAPE demo preset
        if (metrics.luminanceSpread >= 0.55f &&
            (metrics.brightPixelRatio >= 0.08f || metrics.meanSaturation >= 0.32f) &&
            metrics.redBlueRatio <= 1.20f
        ) {
            return SceneType.LANDSCAPE
        }
        // Warm tone & moderate-to-high saturation -> FOOD demo preset
        if (metrics.redBlueRatio >= 1.22f && metrics.meanSaturation >= 0.28f) {
            return SceneType.FOOD
        }
        // Low saturation or slightly cool structural tone -> ARCHITECTURE demo preset
        if (metrics.meanSaturation < 0.18f || (metrics.redBlueRatio < 0.90f && metrics.luminanceSpread >= 0.30f)) {
            return SceneType.ARCHITECTURE
        }
        // Balanced midtone luminance with moderate warmth/saturation -> PORTRAIT demo preset
        if (metrics.meanLuminance in 0.32f..0.72f && metrics.redBlueRatio in 0.95f..1.25f) {
            return SceneType.PORTRAIT
        }
        return SceneType.OTHER
    }

    private fun resolveFiltersWithStylePreference(
        preset: OfflineDemoPreset,
        stylePreference: String?,
        catalog: List<FilterCatalogItem>
    ): List<FilterRecommendation> {
        val catalogById = catalog.associateBy { it.filterId }
        val baseFilters = preset.recommendedFilters.filter { it.filterId in catalogById }
        val pref = stylePreference?.trim().orEmpty()
        if (pref.isEmpty()) {
            return baseFilters.take(3)
        }

        val preferredId = matchCatalogFilterForStyle(pref)
        val preferredCatalog = preferredId?.let { catalogById[it] } ?: return baseFilters.take(3)

        val merged = mutableListOf(
            FilterRecommendation(
                filterId = preferredCatalog.filterId,
                displayName = preferredCatalog.displayName,
                reason = "结合离线风格偏好「${pref.take(24)}」优先匹配（${preferredCatalog.styleSummary}）"
            )
        )
        for (item in baseFilters) {
            if (item.filterId != preferredCatalog.filterId && merged.size < 3) {
                merged.add(item)
            }
        }
        return merged
    }

    private fun matchCatalogFilterForStyle(pref: String): String? {
        val lower = pref.lowercase(Locale.ROOT)
        return when {
            lower.contains("黑白") || lower.contains("极简") || lower.contains("bw") -> "MINIMAL_BW"
            lower.contains("冷") || lower.contains("电影") || lower.contains("暗调") -> "COOL_CINEMA"
            lower.contains("胶片") || lower.contains("复古") || lower.contains("日系") || lower.contains("暖") -> "WARM_FILM"
            lower.contains("人像") || lower.contains("柔和") -> "SOFT_PORTRAIT"
            lower.contains("美食") -> "FOOD_WARM_FRESH"
            lower.contains("夜景") || lower.contains("霓虹") -> "NIGHT_NEON_BALANCE"
            lower.contains("风光") || lower.contains("清透") -> "LANDSCAPE_VIVID"
            lower.contains("自然") || lower.contains("通透") -> "NATURAL_CLEAN"
            else -> null
        }
    }
}

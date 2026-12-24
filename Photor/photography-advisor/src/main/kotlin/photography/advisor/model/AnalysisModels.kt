package photography.advisor.model

enum class SceneType {
    PORTRAIT,
    LANDSCAPE,
    FOOD,
    NIGHT,
    ARCHITECTURE,
    OTHER
}

enum class IssueCategory {
    EXPOSURE,
    COMPOSITION,
    COLOR,
    LIGHTING,
    SHARPNESS,
    FRAMING,
    PERSPECTIVE,
    OTHER
}

enum class IssueSeverity {
    LOW,
    MEDIUM,
    HIGH
}

enum class IssueActionType {
    RESHOOT,
    POST_EDIT,
    BOTH
}

enum class AdjustmentTarget {
    EXPOSURE,
    HIGHLIGHTS,
    SHADOWS,
    CONTRAST,
    WHITE_BALANCE,
    SATURATION,
    CROP_STRAIGHTEN,
    SHARPNESS,
    NOISE_REDUCTION
}

enum class AdjustmentDirection {
    INCREASE,
    DECREASE,
    ADJUST,
    KEEP
}

enum class AnalysisSource {
    CLOUD_LLM,
    OFFLINE_DEMO
}

enum class PrivacyBlockReason {
    CONSENT_REQUIRED,
    PRIVACY_FILTER_UNSATISFIED,
    PRIVACY_REDACTION_FAILED
}

enum class AnalysisErrorType(
    val defaultRetryable: Boolean,
    val defaultUserMessage: String
) {
    IMAGE_READ_FAILED(
        defaultRetryable = false,
        defaultUserMessage = "无法读取或解码所选照片，请确认文件未损坏后重试。"
    ),
    IMAGE_PERMISSION_DENIED(
        defaultRetryable = false,
        defaultUserMessage = "没有读取该照片的权限，请检查系统相册授权。"
    ),
    CONFIGURATION_ERROR(
        defaultRetryable = false,
        defaultUserMessage = "分析服务配置不完整或资源缺失，请联系开发者检查配置。"
    ),
    AUTH_ERROR(
        defaultRetryable = false,
        defaultUserMessage = "模型服务鉴权失败，请检查 API 凭据是否有效。"
    ),
    RATE_LIMITED(
        defaultRetryable = true,
        defaultUserMessage = "当前请求过于频繁，请稍后再试。"
    ),
    TIMEOUT(
        defaultRetryable = true,
        defaultUserMessage = "分析请求超时，请检查网络后重试。"
    ),
    NETWORK_ERROR(
        defaultRetryable = true,
        defaultUserMessage = "网络连接异常或服务暂不可用，请稍后重试。"
    ),
    INVALID_MODEL_RESPONSE(
        defaultRetryable = true,
        defaultUserMessage = "模型返回内容解析失败，建议重试一次。"
    )
}

/**
 * Input request for analyzing a single photo.
 *
 * @property imageUri Android URI string (e.g., `content://...` or `file://...`).
 * @property stylePreference Optional user style preference (e.g., "日系清淡" or "电影暗调").
 * @property userIntent Optional user shooting intent or question.
 * @property localeTag BCP-47 language tag for natural-language advice fields.
 */
data class AnalysisRequest(
    val imageUri: String,
    val stylePreference: String? = null,
    val userIntent: String? = null,
    val localeTag: String = "zh-CN"
)

/**
 * Six neutral, deterministic pixel-level metrics computed without subjective quality judgments.
 */
data class ObjectiveMetrics(
    val meanLuminance: Float,
    val brightPixelRatio: Float,
    val darkPixelRatio: Float,
    val luminanceSpread: Float,
    val meanSaturation: Float,
    val redBlueRatio: Float
)

data class FilterCatalogItem(
    val filterId: String,
    val displayName: String,
    val suitableScenes: List<SceneType>,
    val styleSummary: String,
    val bestFor: String,
    val avoidWhen: String
)

data class FilterRecommendation(
    val filterId: String,
    val displayName: String,
    val reason: String
)

data class DiagnosticIssue(
    val category: IssueCategory,
    val severity: IssueSeverity,
    val actionType: IssueActionType,
    val title: String,
    val evidence: String,
    val suggestion: String
)

data class EditingAdjustment(
    val target: AdjustmentTarget,
    val direction: AdjustmentDirection,
    val reason: String,
    val suggestedValue: Float? = null
)

data class OfflineDemoPreset(
    val sceneType: SceneType,
    val summary: String,
    val strengths: List<String>,
    val issues: List<DiagnosticIssue>,
    val shootingSuggestions: List<String>,
    val editingAdjustments: List<EditingAdjustment>,
    val recommendedFilters: List<FilterRecommendation>
)

data class PhotoAnalysisResult(
    val sceneType: SceneType,
    val summary: String,
    val strengths: List<String>,
    val issues: List<DiagnosticIssue>,
    val shootingSuggestions: List<String>,
    val editingAdjustments: List<EditingAdjustment>,
    val recommendedFilters: List<FilterRecommendation>,
    val objectiveMetrics: ObjectiveMetrics,
    val source: AnalysisSource = AnalysisSource.CLOUD_LLM
)

sealed interface PhotoAnalysisOutcome {
    data class Success(val result: PhotoAnalysisResult) : PhotoAnalysisOutcome

    data class PrivacyBlocked(
        val reason: PrivacyBlockReason,
        val userMessage: String,
        val objectiveMetrics: ObjectiveMetrics? = null
    ) : PhotoAnalysisOutcome

    data class Failure(
        val errorType: AnalysisErrorType,
        val userMessage: String = errorType.defaultUserMessage,
        val retryable: Boolean = errorType.defaultRetryable,
        val technicalDetail: String? = null,
        val objectiveMetrics: ObjectiveMetrics? = null,
        val cause: Throwable? = null
    ) : PhotoAnalysisOutcome
}

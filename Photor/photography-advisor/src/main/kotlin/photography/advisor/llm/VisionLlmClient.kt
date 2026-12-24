package photography.advisor.llm

import photography.advisor.api.EncodedImagePayload
import photography.advisor.model.AnalysisErrorType

/**
 * Configuration for an OpenAI-compatible multimodal chat completions endpoint.
 * Never hardcode long-lived API keys into source code or BuildConfig.
 */
data class VisionLlmConfig(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val connectTimeoutMs: Long = 15_000L,
    val readTimeoutMs: Long = 45_000L,
    val writeTimeoutMs: Long = 30_000L,
    val callTimeoutMs: Long = 60_000L,
    val maxTokens: Int = 1_200,
    val temperature: Double = 0.2,
    val enforceJsonObjectResponseFormat: Boolean = true,
    val extraHeaders: Map<String, String> = emptyMap()
) {
    override fun toString(): String {
        val maskedKey = if (apiKey.isBlank()) "<blank>" else "***"
        val maskedHeaders = if (extraHeaders.isEmpty()) {
            "{}"
        } else {
            extraHeaders.keys.joinToString(prefix = "{", postfix = "}") { "$it=***" }
        }
        return "VisionLlmConfig(baseUrl=$baseUrl, apiKey=$maskedKey, model=$model, " +
            "connectTimeoutMs=$connectTimeoutMs, readTimeoutMs=$readTimeoutMs, " +
            "writeTimeoutMs=$writeTimeoutMs, callTimeoutMs=$callTimeoutMs, " +
            "maxTokens=$maxTokens, temperature=$temperature, " +
            "enforceJsonObjectResponseFormat=$enforceJsonObjectResponseFormat, " +
            "extraHeaders=$maskedHeaders)"
    }
}

data class VisionLlmRequest(
    val systemPrompt: String,
    val userPrompt: String,
    val imagePayload: EncodedImagePayload
)

data class VisionLlmResponse(
    val rawContent: String,
    val modelId: String
)

class VisionLlmException(
    val errorType: AnalysisErrorType,
    override val message: String,
    override val cause: Throwable? = null
) : RuntimeException(message, cause)

interface VisionLlmClient {
    suspend fun analyzeImage(request: VisionLlmRequest): VisionLlmResponse
}

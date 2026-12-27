package photography.advisor.api

import android.content.Context
import okhttp3.OkHttpClient
import photography.advisor.image.AndroidImagePreprocessor
import photography.advisor.image.ImagePreprocessor
import photography.advisor.image.PreprocessConfig
import photography.advisor.internal.AndroidSkillAssetLoader
import photography.advisor.internal.DefaultPhotographyAdvisor
import photography.advisor.internal.OfflineDemoAdvisor
import photography.advisor.internal.PromptBuilder
import photography.advisor.internal.SkillAssetLoader
import photography.advisor.llm.OpenAiCompatibleClient
import photography.advisor.llm.VisionLlmConfig
import photography.advisor.metrics.ImageMetricsCalculator

/**
 * One-line factory for wiring [PhotographyAdvisor] inside the host Android application.
 * Supports reusing the host app's shared [OkHttpClient] instance and optional [PrivacyProcessor].
 */
object PhotographyAdvisorFactory {

    fun create(
        context: Context,
        hostBridge: AdvisorHostBridge,
        llmConfig: VisionLlmConfig,
        privacyProcessor: PrivacyProcessor? = null,
        okHttpClient: OkHttpClient? = null,
        preprocessConfig: PreprocessConfig = PreprocessConfig()
    ): PhotographyAdvisor {
        val appContext = context.applicationContext ?: context
        return createWithComponents(
            hostBridge = hostBridge,
            skillAssetLoader = AndroidSkillAssetLoader(appContext),
            imagePreprocessor = AndroidImagePreprocessor(appContext, preprocessConfig),
            llmConfig = llmConfig,
            privacyProcessor = privacyProcessor,
            okHttpClient = okHttpClient
        )
    }

    internal fun createWithComponents(
        hostBridge: AdvisorHostBridge,
        skillAssetLoader: SkillAssetLoader,
        imagePreprocessor: ImagePreprocessor,
        llmConfig: VisionLlmConfig,
        privacyProcessor: PrivacyProcessor? = null,
        okHttpClient: OkHttpClient? = null
    ): PhotographyAdvisor {
        val llmClient = createLlmClient(llmConfig, okHttpClient)
        return DefaultPhotographyAdvisor(
            hostBridge = hostBridge,
            skillAssetLoader = skillAssetLoader,
            imagePreprocessor = imagePreprocessor,
            metricsCalculator = ImageMetricsCalculator(),
            privacyProcessor = privacyProcessor,
            promptBuilder = PromptBuilder(),
            visionLlmClient = llmClient,
            offlineDemoAdvisor = OfflineDemoAdvisor()
        )
    }

    internal fun createLlmClient(
        llmConfig: VisionLlmConfig,
        okHttpClient: OkHttpClient? = null
    ): OpenAiCompatibleClient {
        return if (okHttpClient != null) {
            OpenAiCompatibleClient(llmConfig, okHttpClient)
        } else {
            OpenAiCompatibleClient(llmConfig)
        }
    }
}

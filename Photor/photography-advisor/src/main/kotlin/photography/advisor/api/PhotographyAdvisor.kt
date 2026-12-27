package photography.advisor.api

import android.content.Context
import android.net.Uri
import okhttp3.OkHttpClient
import photography.advisor.image.PreprocessConfig
import photography.advisor.llm.VisionLlmConfig
import photography.advisor.model.AnalysisRequest
import photography.advisor.model.PhotoAnalysisOutcome

/**
 * Single asynchronous entry point for the AI Photography Advisor module.
 */
interface PhotographyAdvisor {

    suspend fun analyze(request: AnalysisRequest): PhotoAnalysisOutcome

    suspend fun analyze(
        imageUri: Uri,
        stylePreference: String? = null,
        userIntent: String? = null,
        localeTag: String = "zh-CN"
    ): PhotoAnalysisOutcome = analyze(
        AnalysisRequest(
            imageUri = imageUri.toString(),
            stylePreference = stylePreference,
            userIntent = userIntent,
            localeTag = localeTag
        )
    )

    companion object {
        fun create(
            context: Context,
            hostBridge: AdvisorHostBridge,
            llmConfig: VisionLlmConfig,
            privacyProcessor: PrivacyProcessor? = null,
            okHttpClient: OkHttpClient? = null,
            preprocessConfig: PreprocessConfig = PreprocessConfig()
        ): PhotographyAdvisor = PhotographyAdvisorFactory.create(
            context = context,
            hostBridge = hostBridge,
            llmConfig = llmConfig,
            privacyProcessor = privacyProcessor,
            okHttpClient = okHttpClient,
            preprocessConfig = preprocessConfig
        )
    }
}

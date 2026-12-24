package photography.advisor.internal

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import photography.advisor.api.AdvisorHostBridge
import photography.advisor.api.PhotographyAdvisor
import photography.advisor.api.PrivacyProcessor
import photography.advisor.image.ImagePreprocessor
import photography.advisor.image.PreprocessedImage
import photography.advisor.llm.AnalysisCodecException
import photography.advisor.llm.AnalysisJsonCodec
import photography.advisor.llm.VisionLlmClient
import photography.advisor.llm.VisionLlmException
import photography.advisor.llm.VisionLlmRequest
import photography.advisor.metrics.ImageMetricsCalculator
import photography.advisor.model.AnalysisErrorType
import photography.advisor.model.AnalysisRequest
import photography.advisor.model.AnalysisSource
import photography.advisor.model.ObjectiveMetrics
import photography.advisor.model.PhotoAnalysisOutcome
import photography.advisor.model.PrivacyBlockReason

/**
 * Default end-to-end orchestration pipeline supporting both:
 * - Online multimodal LLM analysis (strict consent & privacy redaction gates)
 * - Offline demo mode (zero network, no cloud consent required, real local pixel metrics + preset routing)
 */
class DefaultPhotographyAdvisor(
    private val hostBridge: AdvisorHostBridge,
    private val skillAssetLoader: SkillAssetLoader,
    private val imagePreprocessor: ImagePreprocessor,
    private val metricsCalculator: ImageMetricsCalculator,
    private val privacyProcessor: PrivacyProcessor? = null,
    private val promptBuilder: PromptBuilder = PromptBuilder(),
    private val visionLlmClient: VisionLlmClient,
    private val offlineDemoAdvisor: OfflineDemoAdvisor = OfflineDemoAdvisor(),
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default
) : PhotographyAdvisor {

    override suspend fun analyze(request: AnalysisRequest): PhotoAnalysisOutcome {
        if (request.imageUri.isBlank()) {
            return PhotoAnalysisOutcome.Failure(
                errorType = AnalysisErrorType.IMAGE_READ_FAILED,
                technicalDetail = "imageUri must not be blank"
            )
        }

        val isOfflineDemo = try {
            hostBridge.isOfflineDemoMode()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return PhotoAnalysisOutcome.Failure(
                errorType = AnalysisErrorType.CONFIGURATION_ERROR,
                technicalDetail = "Failed to query offline demo flag: ${e.message ?: "unknown error"}",
                cause = e
            )
        }

        if (isOfflineDemo) {
            return analyzeOfflineDemo(request)
        }

        val hasConsent = try {
            hostBridge.hasCloudAnalysisConsent()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return PhotoAnalysisOutcome.Failure(
                errorType = AnalysisErrorType.CONFIGURATION_ERROR,
                technicalDetail = "Failed to query cloud analysis consent: ${e.message ?: "unknown error"}",
                cause = e
            )
        }

        if (!hasConsent) {
            return PhotoAnalysisOutcome.PrivacyBlocked(
                reason = PrivacyBlockReason.CONSENT_REQUIRED,
                userMessage = "需要您授权云端影像分析后才能使用在线 AI 点评，或切换至离线演示模式。"
            )
        }

        val privacyFilterEnabled = try {
            hostBridge.isPrivacyFilterEnabled()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return PhotoAnalysisOutcome.Failure(
                errorType = AnalysisErrorType.CONFIGURATION_ERROR,
                technicalDetail = "Failed to query privacy filter policy: ${e.message ?: "unknown error"}",
                cause = e
            )
        }

        if (privacyFilterEnabled && privacyProcessor == null) {
            return PhotoAnalysisOutcome.PrivacyBlocked(
                reason = PrivacyBlockReason.PRIVACY_FILTER_UNSATISFIED,
                userMessage = "隐私保护已开启，但当前未配置可用的脱敏处理器，已阻止上传。"
            )
        }

        val skills = loadSkillsOrFailure() ?: return assetLoadFailure()
        val preprocessed = preprocessOrFailure(request.imageUri)
            .let { result ->
                when (result) {
                    is PreprocessStep.Ok -> result.image
                    is PreprocessStep.Fail -> return result.failure
                }
            }

        val objectiveMetrics = computeMetrics(preprocessed)
            ?: return PhotoAnalysisOutcome.Failure(
                errorType = AnalysisErrorType.IMAGE_READ_FAILED,
                technicalDetail = "Failed to compute pixel metrics"
            )

        val uploadPayload = if (privacyFilterEnabled) {
            val processor = privacyProcessor ?: return PhotoAnalysisOutcome.PrivacyBlocked(
                reason = PrivacyBlockReason.PRIVACY_FILTER_UNSATISFIED,
                userMessage = "隐私保护已开启，但当前未配置可用的脱敏处理器，已阻止上传。",
                objectiveMetrics = objectiveMetrics
            )
            val privacyResult = try {
                processor.process(preprocessed.uploadPayload)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return PhotoAnalysisOutcome.PrivacyBlocked(
                    reason = PrivacyBlockReason.PRIVACY_REDACTION_FAILED,
                    userMessage = "照片脱敏处理失败，为保护您的隐私已中止上传。",
                    objectiveMetrics = objectiveMetrics
                )
            }
            if (!privacyResult.redacted || privacyResult.payload.jpegBytes.isEmpty()) {
                return PhotoAnalysisOutcome.PrivacyBlocked(
                    reason = PrivacyBlockReason.PRIVACY_REDACTION_FAILED,
                    userMessage = "照片脱敏结果无效或未完成脱敏，已阻止上传。",
                    objectiveMetrics = objectiveMetrics
                )
            }
            privacyResult.payload
        } else {
            // Privacy filter disabled: skip privacyProcessor (JPEG re-encoding already stripped EXIF).
            preprocessed.uploadPayload
        }

        val builtPrompt = withContext(defaultDispatcher) {
            promptBuilder.build(
                request = request,
                metrics = objectiveMetrics,
                skills = skills
            )
        }

        val llmResponse = try {
            visionLlmClient.analyzeImage(
                VisionLlmRequest(
                    systemPrompt = builtPrompt.systemPrompt,
                    userPrompt = builtPrompt.userPrompt,
                    imagePayload = uploadPayload
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: VisionLlmException) {
            return PhotoAnalysisOutcome.Failure(
                errorType = e.errorType,
                userMessage = e.errorType.defaultUserMessage,
                retryable = e.errorType.defaultRetryable,
                technicalDetail = e.message,
                objectiveMetrics = objectiveMetrics,
                cause = e
            )
        } catch (e: Exception) {
            return PhotoAnalysisOutcome.Failure(
                errorType = AnalysisErrorType.NETWORK_ERROR,
                userMessage = AnalysisErrorType.NETWORK_ERROR.defaultUserMessage,
                retryable = true,
                technicalDetail = e.message ?: "Unexpected error during multimodal analysis",
                objectiveMetrics = objectiveMetrics,
                cause = e
            )
        }

        val parsedResult = try {
            withContext(defaultDispatcher) {
                AnalysisJsonCodec.parseAndValidateAnalysisResult(
                    rawModelContent = llmResponse.rawContent,
                    objectiveMetrics = objectiveMetrics,
                    allowedFilters = skills.filterCatalog,
                    source = AnalysisSource.CLOUD_LLM
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: AnalysisCodecException) {
            return PhotoAnalysisOutcome.Failure(
                errorType = AnalysisErrorType.INVALID_MODEL_RESPONSE,
                userMessage = AnalysisErrorType.INVALID_MODEL_RESPONSE.defaultUserMessage,
                retryable = true,
                technicalDetail = e.message ?: "Model response failed JSON validation",
                objectiveMetrics = objectiveMetrics,
                cause = e
            )
        }

        return PhotoAnalysisOutcome.Success(parsedResult)
    }

    private suspend fun analyzeOfflineDemo(request: AnalysisRequest): PhotoAnalysisOutcome {
        val skills = loadSkillsOrFailure() ?: return assetLoadFailure()
        val preprocessed = preprocessOrFailure(request.imageUri)
            .let { result ->
                when (result) {
                    is PreprocessStep.Ok -> result.image
                    is PreprocessStep.Fail -> return result.failure
                }
            }

        val objectiveMetrics = computeMetrics(preprocessed)
            ?: return PhotoAnalysisOutcome.Failure(
                errorType = AnalysisErrorType.IMAGE_READ_FAILED,
                technicalDetail = "Failed to compute pixel metrics in offline mode"
            )

        return try {
            val result = withContext(defaultDispatcher) {
                offlineDemoAdvisor.analyze(
                    request = request,
                    metrics = objectiveMetrics,
                    skills = skills
                )
            }
            PhotoAnalysisOutcome.Success(result)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PhotoAnalysisOutcome.Failure(
                errorType = AnalysisErrorType.CONFIGURATION_ERROR,
                technicalDetail = "Failed to generate offline demo result: ${e.message ?: "unknown error"}",
                objectiveMetrics = objectiveMetrics,
                cause = e
            )
        }
    }

    private suspend fun loadSkillsOrFailure(): PhotographySkillBundle? {
        return try {
            skillAssetLoader.load()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private fun assetLoadFailure(): PhotoAnalysisOutcome.Failure =
        PhotoAnalysisOutcome.Failure(
            errorType = AnalysisErrorType.CONFIGURATION_ERROR,
            technicalDetail = "Failed to load photography skill assets"
        )

    private sealed interface PreprocessStep {
        data class Ok(val image: PreprocessedImage) : PreprocessStep
        data class Fail(val failure: PhotoAnalysisOutcome.Failure) : PreprocessStep
    }

    private suspend fun preprocessOrFailure(imageUri: String): PreprocessStep {
        return try {
            PreprocessStep.Ok(imagePreprocessor.preprocess(imageUri))
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            PreprocessStep.Fail(
                PhotoAnalysisOutcome.Failure(
                    errorType = AnalysisErrorType.IMAGE_PERMISSION_DENIED,
                    technicalDetail = e.message ?: "Permission denied reading image URI",
                    cause = e
                )
            )
        } catch (e: Exception) {
            PreprocessStep.Fail(
                PhotoAnalysisOutcome.Failure(
                    errorType = AnalysisErrorType.IMAGE_READ_FAILED,
                    technicalDetail = e.message ?: "Failed to decode or preprocess image",
                    cause = e
                )
            )
        }
    }

    private suspend fun computeMetrics(preprocessed: PreprocessedImage): ObjectiveMetrics? {
        return try {
            withContext(defaultDispatcher) {
                metricsCalculator.calculate(preprocessed.metricsBuffer)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }
}

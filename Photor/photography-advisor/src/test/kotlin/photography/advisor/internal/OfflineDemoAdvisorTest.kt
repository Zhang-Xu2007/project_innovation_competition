package photography.advisor.internal

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import photography.advisor.api.AdvisorHostBridge
import photography.advisor.api.EncodedImagePayload
import photography.advisor.image.ImagePreprocessor
import photography.advisor.image.PixelBuffer
import photography.advisor.image.PreprocessedImage
import photography.advisor.llm.VisionLlmClient
import photography.advisor.llm.VisionLlmRequest
import photography.advisor.llm.VisionLlmResponse
import photography.advisor.metrics.ImageMetricsCalculator
import photography.advisor.model.AnalysisErrorType
import photography.advisor.model.AnalysisRequest
import photography.advisor.model.AnalysisSource
import photography.advisor.model.ObjectiveMetrics
import photography.advisor.model.PhotoAnalysisOutcome
import photography.advisor.model.SceneType

class OfflineDemoAdvisorTest {

    private val offlineAdvisor = OfflineDemoAdvisor()

    @Test
    fun `deterministic routing covers all 6 scene types and honors catalog whitelist`() = runTest {
        val skills = ClasspathSkillAssetLoader().load()
        val allowedIds = skills.filterCatalog.map { it.filterId }.toSet()

        val testCases = listOf(
            SceneType.NIGHT to ObjectiveMetrics(0.15f, 0.04f, 0.62f, 0.45f, 0.30f, 0.95f),
            SceneType.LANDSCAPE to ObjectiveMetrics(0.55f, 0.12f, 0.05f, 0.72f, 0.48f, 0.96f),
            SceneType.FOOD to ObjectiveMetrics(0.54f, 0.02f, 0.04f, 0.40f, 0.52f, 1.45f),
            SceneType.ARCHITECTURE to ObjectiveMetrics(0.48f, 0.03f, 0.10f, 0.42f, 0.10f, 0.98f),
            SceneType.PORTRAIT to ObjectiveMetrics(0.50f, 0.01f, 0.06f, 0.38f, 0.32f, 1.08f),
            SceneType.OTHER to ObjectiveMetrics(0.82f, 0.02f, 0.01f, 0.25f, 0.35f, 1.05f)
        )

        for ((expectedScene, metrics) in testCases) {
            val result = offlineAdvisor.analyze(
                request = AnalysisRequest(imageUri = "content://demo/${expectedScene.name}"),
                metrics = metrics,
                skills = skills
            )
            assertEquals(expectedScene, result.sceneType)
            assertEquals(AnalysisSource.OFFLINE_DEMO, result.source)
            assertEquals(metrics, result.objectiveMetrics)
            assertTrue(result.summary.contains("离线演示模式"))
            assertTrue(result.editingAdjustments.all { it.suggestedValue == null })
            assertTrue(result.recommendedFilters.isNotEmpty())
            assertTrue(result.recommendedFilters.all { it.filterId in allowedIds })
        }
    }

    @Test
    fun `stylePreference in offline mode selects matching catalog filter within whitelist`() = runTest {
        val skills = ClasspathSkillAssetLoader().load()
        val allowedIds = skills.filterCatalog.map { it.filterId }.toSet()
        val metrics = ObjectiveMetrics(0.50f, 0.01f, 0.06f, 0.38f, 0.32f, 1.08f)

        val result = offlineAdvisor.analyze(
            request = AnalysisRequest(imageUri = "content://demo/1", stylePreference = "极简黑白"),
            metrics = metrics,
            skills = skills
        )

        assertEquals("MINIMAL_BW", result.recommendedFilters.first().filterId)
        assertTrue(result.recommendedFilters.all { it.filterId in allowedIds })
    }

    @Test
    fun `offline demo pipeline makes zero network calls even when consent is false and privacy filter is enabled`() = runTest {
        var llmCallCount = 0
        val countingLlmClient = object : VisionLlmClient {
            override suspend fun analyzeImage(request: VisionLlmRequest): VisionLlmResponse {
                llmCallCount++
                throw AssertionError("VisionLlmClient must never be called in offline demo mode")
            }
        }
        val advisor = DefaultPhotographyAdvisor(
            hostBridge = AdvisorHostBridge.offlineDemo(),
            skillAssetLoader = ClasspathSkillAssetLoader(),
            imagePreprocessor = object : ImagePreprocessor {
                override suspend fun preprocess(imageUri: String): PreprocessedImage {
                    val warmPixel = (0xFF shl 24) or (220 shl 16) or (140 shl 8) or 80
                    return PreprocessedImage(
                        originalWidth = 1024,
                        originalHeight = 768,
                        metricsBuffer = PixelBuffer(16, 16, IntArray(256) { warmPixel }),
                        uploadPayload = EncodedImagePayload(byteArrayOf(1, 2, 3), 1024, 768)
                    )
                }
            },
            metricsCalculator = ImageMetricsCalculator(),
            privacyProcessor = null,
            visionLlmClient = countingLlmClient
        )

        val outcome = advisor.analyze(AnalysisRequest("content://demo/warm_food"))

        assertTrue(outcome is PhotoAnalysisOutcome.Success)
        val result = (outcome as PhotoAnalysisOutcome.Success).result
        assertEquals(0, llmCallCount)
        assertEquals(AnalysisSource.OFFLINE_DEMO, result.source)
        assertEquals(SceneType.FOOD, result.sceneType)
        assertTrue(result.objectiveMetrics.redBlueRatio > 1.5f)
    }

    @Test
    fun `offline demo still reports IMAGE_READ_FAILED and IMAGE_PERMISSION_DENIED on bad inputs`() = runTest {
        var llmCallCount = 0
        val countingLlmClient = object : VisionLlmClient {
            override suspend fun analyzeImage(request: VisionLlmRequest): VisionLlmResponse {
                llmCallCount++
                throw AssertionError("VisionLlmClient must never be called in offline demo mode")
            }
        }
        val badDecodeAdvisor = DefaultPhotographyAdvisor(
            hostBridge = AdvisorHostBridge.offlineDemo(),
            skillAssetLoader = ClasspathSkillAssetLoader(),
            imagePreprocessor = object : ImagePreprocessor {
                override suspend fun preprocess(imageUri: String): PreprocessedImage {
                    throw IllegalArgumentException("Corrupted JPEG")
                }
            },
            metricsCalculator = ImageMetricsCalculator(),
            visionLlmClient = countingLlmClient
        )
        val readFail = badDecodeAdvisor.analyze(AnalysisRequest("content://bad/1"))
        assertTrue(readFail is PhotoAnalysisOutcome.Failure)
        readFail as PhotoAnalysisOutcome.Failure
        assertEquals(AnalysisErrorType.IMAGE_READ_FAILED, readFail.errorType)
        assertEquals(false, readFail.retryable)
        assertNull(readFail.objectiveMetrics)
        assertEquals(0, llmCallCount)

        val deniedAdvisor = DefaultPhotographyAdvisor(
            hostBridge = AdvisorHostBridge.offlineDemo(),
            skillAssetLoader = ClasspathSkillAssetLoader(),
            imagePreprocessor = object : ImagePreprocessor {
                override suspend fun preprocess(imageUri: String): PreprocessedImage {
                    throw SecurityException("READ_MEDIA_IMAGES denied")
                }
            },
            metricsCalculator = ImageMetricsCalculator(),
            visionLlmClient = countingLlmClient
        )
        val permFail = deniedAdvisor.analyze(AnalysisRequest("content://denied/1"))
        assertTrue(permFail is PhotoAnalysisOutcome.Failure)
        permFail as PhotoAnalysisOutcome.Failure
        assertEquals(AnalysisErrorType.IMAGE_PERMISSION_DENIED, permFail.errorType)
        assertEquals(false, permFail.retryable)
        assertEquals(0, llmCallCount)
    }
}

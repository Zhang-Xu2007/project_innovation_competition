package photography.advisor.internal

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import photography.advisor.api.AdvisorHostBridge
import photography.advisor.api.EncodedImagePayload
import photography.advisor.api.PrivacyProcessResult
import photography.advisor.api.PrivacyProcessor
import photography.advisor.image.ImagePreprocessor
import photography.advisor.image.PixelBuffer
import photography.advisor.image.PreprocessedImage
import photography.advisor.llm.OpenAiCompatibleClient
import photography.advisor.llm.VisionLlmClient
import photography.advisor.llm.VisionLlmConfig
import photography.advisor.llm.VisionLlmRequest
import photography.advisor.llm.VisionLlmResponse
import photography.advisor.metrics.ImageMetricsCalculator
import photography.advisor.model.AdjustmentTarget
import photography.advisor.model.AnalysisErrorType
import photography.advisor.model.AnalysisRequest
import photography.advisor.model.AnalysisSource
import photography.advisor.model.IssueActionType
import photography.advisor.model.PhotoAnalysisOutcome
import photography.advisor.model.PrivacyBlockReason
import photography.advisor.model.SceneType

class DefaultPhotographyAdvisorTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `end to end online pipeline runs single llm call and returns validated result`() = runTest {
        val modelJson = """
            {
              "sceneType": "FOOD",
              "summary": "餐盘构图清晰，但白平衡略偏冷。",
              "strengths": ["主体居中突出", "桌面无多余杂物"],
              "issues": [
                {
                  "category": "COLOR",
                  "severity": "MEDIUM",
                  "actionType": "POST_EDIT",
                  "title": "色温略冷",
                  "evidence": "白色餐盘与米饭呈现轻微冷青调",
                  "suggestion": "适度向暖色调校白平衡"
                }
              ],
              "shootingSuggestions": ["尝试45度俯拍增强食物立体感"],
              "editingAdjustments": [
                {
                  "target": "WHITE_BALANCE",
                  "direction": "INCREASE",
                  "reason": "恢复食材温润色泽",
                  "suggestedValue": 18.0
                }
              ],
              "recommendedFilters": [
                { "filterId": "FOOD_WARM_FRESH", "reason": "提鲜去冷调，匹配美食场景。" },
                { "filterId": "HALLUCINATED_FILTER", "reason": "Should be dropped." }
              ]
            }
        """.trimIndent()
        val chatResponse = """
            {
              "model": "vision-v1",
              "choices": [{ "message": { "content": ${JSONObject.quote(modelJson)} } }]
            }
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(chatResponse))

        val preprocessor = FakePreprocessor()
        val realClient = OpenAiCompatibleClient(
            VisionLlmConfig(
                baseUrl = server.url("/v1").toString(),
                apiKey = "ephemeral-test-key",
                model = "vision-v1"
            )
        )
        val countingClient = CountingVisionClient(realClient)

        val advisor = DefaultPhotographyAdvisor(
            hostBridge = AdvisorHostBridge.of(
                hasCloudAnalysisConsent = true,
                isOfflineDemoMode = false,
                isPrivacyFilterEnabled = true
            ),
            skillAssetLoader = ClasspathSkillAssetLoader(),
            imagePreprocessor = preprocessor,
            metricsCalculator = ImageMetricsCalculator(),
            privacyProcessor = object : PrivacyProcessor {
                override suspend fun process(payload: EncodedImagePayload): PrivacyProcessResult {
                    return PrivacyProcessResult(payload = payload, redacted = true)
                }
            },
            promptBuilder = PromptBuilder(),
            visionLlmClient = countingClient
        )

        val outcome = advisor.analyze(
            AnalysisRequest(
                imageUri = "content://media/external/images/media/101",
                stylePreference = "暖调有食欲",
                userIntent = "帮我看看午餐照怎么调"
            )
        )

        assertTrue(outcome is PhotoAnalysisOutcome.Success)
        val result = (outcome as PhotoAnalysisOutcome.Success).result
        assertEquals(1, countingClient.callCount)
        assertEquals(1, server.requestCount)
        assertEquals(SceneType.FOOD, result.sceneType)
        assertEquals(AnalysisSource.CLOUD_LLM, result.source)
        assertEquals(1, result.issues.size)
        assertEquals(IssueActionType.POST_EDIT, result.issues[0].actionType)
        assertEquals(1, result.editingAdjustments.size)
        assertEquals(AdjustmentTarget.WHITE_BALANCE, result.editingAdjustments[0].target)
        assertNull(result.editingAdjustments[0].suggestedValue)
        assertEquals(1, result.recommendedFilters.size)
        assertEquals("FOOD_WARM_FRESH", result.recommendedFilters[0].filterId)
        assertEquals("诱人美食", result.recommendedFilters[0].displayName)
        assertEquals(1.0f, result.objectiveMetrics.redBlueRatio, 0.02f)
    }

    @Test
    fun `returns PrivacyBlocked when consent missing or privacy filter unsatisfied or redaction fails`() = runTest {
        val preprocessor = FakePreprocessor()
        val countingClient = CountingVisionClient(UnexpectedCallClient())

        // 1. Consent missing
        val consentBlockedAdvisor = DefaultPhotographyAdvisor(
            hostBridge = AdvisorHostBridge.of(hasCloudAnalysisConsent = false, isOfflineDemoMode = false),
            skillAssetLoader = ClasspathSkillAssetLoader(),
            imagePreprocessor = preprocessor,
            metricsCalculator = ImageMetricsCalculator(),
            privacyProcessor = RedactingPrivacyProcessor(),
            visionLlmClient = countingClient
        )
        val consentOutcome = consentBlockedAdvisor.analyze(AnalysisRequest("content://media/1"))
        assertTrue(consentOutcome is PhotoAnalysisOutcome.PrivacyBlocked)
        assertEquals(PrivacyBlockReason.CONSENT_REQUIRED, (consentOutcome as PhotoAnalysisOutcome.PrivacyBlocked).reason)
        assertEquals(0, preprocessor.callCount)
        assertEquals(0, countingClient.callCount)

        // 2. Privacy filter enabled but no PrivacyProcessor provided
        val unsatisfiedAdvisor = DefaultPhotographyAdvisor(
            hostBridge = AdvisorHostBridge.of(
                hasCloudAnalysisConsent = true,
                isOfflineDemoMode = false,
                isPrivacyFilterEnabled = true
            ),
            skillAssetLoader = ClasspathSkillAssetLoader(),
            imagePreprocessor = preprocessor,
            metricsCalculator = ImageMetricsCalculator(),
            privacyProcessor = null,
            visionLlmClient = countingClient
        )
        val unsatisfiedOutcome = unsatisfiedAdvisor.analyze(AnalysisRequest("content://media/1"))
        assertTrue(unsatisfiedOutcome is PhotoAnalysisOutcome.PrivacyBlocked)
        assertEquals(
            PrivacyBlockReason.PRIVACY_FILTER_UNSATISFIED,
            (unsatisfiedOutcome as PhotoAnalysisOutcome.PrivacyBlocked).reason
        )
        assertEquals(0, preprocessor.callCount)

        // 3. Privacy redaction processor throws -> PrivacyBlocked with preserved metrics
        val redactionFailAdvisor = DefaultPhotographyAdvisor(
            hostBridge = AdvisorHostBridge.of(
                hasCloudAnalysisConsent = true,
                isOfflineDemoMode = false,
                isPrivacyFilterEnabled = true
            ),
            skillAssetLoader = ClasspathSkillAssetLoader(),
            imagePreprocessor = preprocessor,
            metricsCalculator = ImageMetricsCalculator(),
            privacyProcessor = object : PrivacyProcessor {
                override suspend fun process(payload: EncodedImagePayload): PrivacyProcessResult {
                    throw IllegalStateException("Redaction detector crashed")
                }
            },
            visionLlmClient = countingClient
        )
        val redactionFailOutcome = redactionFailAdvisor.analyze(AnalysisRequest("content://media/1"))
        assertTrue(redactionFailOutcome is PhotoAnalysisOutcome.PrivacyBlocked)
        val blocked = redactionFailOutcome as PhotoAnalysisOutcome.PrivacyBlocked
        assertEquals(PrivacyBlockReason.PRIVACY_REDACTION_FAILED, blocked.reason)
        assertNotNull(blocked.objectiveMetrics)
        assertEquals(0, countingClient.callCount)

        // 4. Privacy filter enabled and processor returns redacted = false -> fail-closed PrivacyBlocked & 0 LLM calls
        val unredactedAdvisor = DefaultPhotographyAdvisor(
            hostBridge = AdvisorHostBridge.of(
                hasCloudAnalysisConsent = true,
                isOfflineDemoMode = false,
                isPrivacyFilterEnabled = true
            ),
            skillAssetLoader = ClasspathSkillAssetLoader(),
            imagePreprocessor = preprocessor,
            metricsCalculator = ImageMetricsCalculator(),
            privacyProcessor = object : PrivacyProcessor {
                override suspend fun process(payload: EncodedImagePayload): PrivacyProcessResult {
                    return PrivacyProcessResult(payload = payload, redacted = false)
                }
            },
            visionLlmClient = countingClient
        )
        val unredactedOutcome = unredactedAdvisor.analyze(AnalysisRequest("content://media/1"))
        assertTrue(unredactedOutcome is PhotoAnalysisOutcome.PrivacyBlocked)
        assertEquals(
            PrivacyBlockReason.PRIVACY_REDACTION_FAILED,
            (unredactedOutcome as PhotoAnalysisOutcome.PrivacyBlocked).reason
        )
        assertEquals(0, countingClient.callCount)

        // 5. Privacy filter enabled and processor returns empty jpegBytes -> fail-closed PrivacyBlocked & 0 LLM calls
        val emptyBytesAdvisor = DefaultPhotographyAdvisor(
            hostBridge = AdvisorHostBridge.of(
                hasCloudAnalysisConsent = true,
                isOfflineDemoMode = false,
                isPrivacyFilterEnabled = true
            ),
            skillAssetLoader = ClasspathSkillAssetLoader(),
            imagePreprocessor = preprocessor,
            metricsCalculator = ImageMetricsCalculator(),
            privacyProcessor = object : PrivacyProcessor {
                override suspend fun process(payload: EncodedImagePayload): PrivacyProcessResult {
                    return PrivacyProcessResult(payload = payload.copy(jpegBytes = ByteArray(0)), redacted = true)
                }
            },
            visionLlmClient = countingClient
        )
        val emptyBytesOutcome = emptyBytesAdvisor.analyze(AnalysisRequest("content://media/1"))
        assertTrue(emptyBytesOutcome is PhotoAnalysisOutcome.PrivacyBlocked)
        assertEquals(
            PrivacyBlockReason.PRIVACY_REDACTION_FAILED,
            (emptyBytesOutcome as PhotoAnalysisOutcome.PrivacyBlocked).reason
        )
        assertEquals(0, countingClient.callCount)
    }

    @Test
    fun `skips privacy processor when privacyFilterEnabled is false`() = runTest {
        var processorCalls = 0
        val modelJson = """
            {
              "sceneType": "OTHER",
              "summary": "光影自然，构图平稳。",
              "recommendedFilters": [{"filterId": "NATURAL_CLEAN", "reason": "保持自然质感"}]
            }
        """.trimIndent()
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"choices":[{"message":{"content":${JSONObject.quote(modelJson)}}}]}"""
            )
        )
        val countingClient = CountingVisionClient(
            OpenAiCompatibleClient(
                VisionLlmConfig(baseUrl = server.url("/v1").toString(), apiKey = "k", model = "m")
            )
        )
        val advisor = DefaultPhotographyAdvisor(
            hostBridge = AdvisorHostBridge.of(
                hasCloudAnalysisConsent = true,
                isOfflineDemoMode = false,
                isPrivacyFilterEnabled = false
            ),
            skillAssetLoader = ClasspathSkillAssetLoader(),
            imagePreprocessor = FakePreprocessor(),
            metricsCalculator = ImageMetricsCalculator(),
            privacyProcessor = object : PrivacyProcessor {
                override suspend fun process(payload: EncodedImagePayload): PrivacyProcessResult {
                    processorCalls++
                    throw AssertionError("PrivacyProcessor must not run when privacyFilterEnabled=false")
                }
            },
            visionLlmClient = countingClient
        )

        val outcome = advisor.analyze(AnalysisRequest("content://media/1"))
        assertTrue(outcome is PhotoAnalysisOutcome.Success)
        assertEquals(0, processorCalls)
        assertEquals(1, countingClient.callCount)
    }

    @Test
    fun `maps all network and http error types with accurate retryable flags`() = runTest {
        val scenarios = listOf(
            Triple(MockResponse().setResponseCode(401).setBody("{}"), AnalysisErrorType.AUTH_ERROR, false),
            Triple(MockResponse().setResponseCode(429).setBody("{}"), AnalysisErrorType.RATE_LIMITED, true),
            Triple(MockResponse().setResponseCode(500).setBody("{}"), AnalysisErrorType.NETWORK_ERROR, true),
            Triple(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE), AnalysisErrorType.TIMEOUT, true)
        )

        for ((mockResp, expectedType, expectedRetryable) in scenarios) {
            server.enqueue(mockResp)
            val advisor = DefaultPhotographyAdvisor(
                hostBridge = AdvisorHostBridge.alwaysAllowed(),
                skillAssetLoader = ClasspathSkillAssetLoader(),
                imagePreprocessor = FakePreprocessor(),
                metricsCalculator = ImageMetricsCalculator(),
                privacyProcessor = RedactingPrivacyProcessor(),
                visionLlmClient = OpenAiCompatibleClient(
                    VisionLlmConfig(
                        baseUrl = server.url("/v1").toString(),
                        apiKey = "k",
                        model = "m",
                        connectTimeoutMs = 400L,
                        readTimeoutMs = 200L,
                        callTimeoutMs = 400L
                    )
                )
            )
            val outcome = advisor.analyze(AnalysisRequest("content://media/1"))
            assertTrue(outcome is PhotoAnalysisOutcome.Failure)
            val failure = outcome as PhotoAnalysisOutcome.Failure
            assertEquals(expectedType, failure.errorType)
            assertEquals(expectedRetryable, failure.retryable)
            assertTrue(failure.userMessage.isNotBlank())
            assertNotNull(failure.objectiveMetrics)
        }
    }

    @Test
    fun `returns IMAGE_READ_FAILED IMAGE_PERMISSION_DENIED CONFIGURATION_ERROR and INVALID_MODEL_RESPONSE with correct retryable`() = runTest {
        // Blank URI -> IMAGE_READ_FAILED (non-retryable)
        val blankAdvisor = DefaultPhotographyAdvisor(
            hostBridge = AdvisorHostBridge.alwaysAllowed(),
            skillAssetLoader = ClasspathSkillAssetLoader(),
            imagePreprocessor = FakePreprocessor(),
            metricsCalculator = ImageMetricsCalculator(),
            visionLlmClient = UnexpectedCallClient()
        )
        val blankOutcome = blankAdvisor.analyze(AnalysisRequest("   ")) as PhotoAnalysisOutcome.Failure
        assertEquals(AnalysisErrorType.IMAGE_READ_FAILED, blankOutcome.errorType)
        assertEquals(false, blankOutcome.retryable)

        // SecurityException -> IMAGE_PERMISSION_DENIED (non-retryable)
        val deniedAdvisor = DefaultPhotographyAdvisor(
            hostBridge = AdvisorHostBridge.alwaysAllowed(),
            skillAssetLoader = ClasspathSkillAssetLoader(),
            imagePreprocessor = object : ImagePreprocessor {
                override suspend fun preprocess(imageUri: String): PreprocessedImage {
                    throw SecurityException("No permission")
                }
            },
            metricsCalculator = ImageMetricsCalculator(),
            visionLlmClient = UnexpectedCallClient()
        )
        val deniedOutcome = deniedAdvisor.analyze(AnalysisRequest("content://media/1")) as PhotoAnalysisOutcome.Failure
        assertEquals(AnalysisErrorType.IMAGE_PERMISSION_DENIED, deniedOutcome.errorType)
        assertEquals(false, deniedOutcome.retryable)
        assertNull(deniedOutcome.objectiveMetrics)

        // Asset loader failure -> CONFIGURATION_ERROR (non-retryable)
        val assetFailAdvisor = DefaultPhotographyAdvisor(
            hostBridge = AdvisorHostBridge.alwaysAllowed(),
            skillAssetLoader = object : SkillAssetLoader {
                override suspend fun load(): PhotographySkillBundle {
                    throw IllegalStateException("Missing asset")
                }
            },
            imagePreprocessor = FakePreprocessor(),
            metricsCalculator = ImageMetricsCalculator(),
            visionLlmClient = UnexpectedCallClient()
        )
        val assetOutcome = assetFailAdvisor.analyze(AnalysisRequest("content://media/1")) as PhotoAnalysisOutcome.Failure
        assertEquals(AnalysisErrorType.CONFIGURATION_ERROR, assetOutcome.errorType)
        assertEquals(false, assetOutcome.retryable)

        // Malformed model JSON -> INVALID_MODEL_RESPONSE (retryable)
        val badJsonAdvisor = DefaultPhotographyAdvisor(
            hostBridge = AdvisorHostBridge.alwaysAllowed(),
            skillAssetLoader = ClasspathSkillAssetLoader(),
            imagePreprocessor = FakePreprocessor(),
            metricsCalculator = ImageMetricsCalculator(),
            visionLlmClient = object : VisionLlmClient {
                override suspend fun analyzeImage(request: VisionLlmRequest): VisionLlmResponse {
                    return VisionLlmResponse(rawContent = "not-json", modelId = "mock")
                }
            }
        )
        val badJsonOutcome = badJsonAdvisor.analyze(AnalysisRequest("content://media/1")) as PhotoAnalysisOutcome.Failure
        assertEquals(AnalysisErrorType.INVALID_MODEL_RESPONSE, badJsonOutcome.errorType)
        assertEquals(true, badJsonOutcome.retryable)
        assertNotNull(badJsonOutcome.objectiveMetrics)
    }

    @Test(expected = CancellationException::class)
    fun `rethrows CancellationException instead of wrapping into Failure`() = runTest {
        val advisor = DefaultPhotographyAdvisor(
            hostBridge = object : AdvisorHostBridge {
                override suspend fun isOfflineDemoMode(): Boolean = throw CancellationException("Caller cancelled")
                override suspend fun hasCloudAnalysisConsent(): Boolean = true
            },
            skillAssetLoader = ClasspathSkillAssetLoader(),
            imagePreprocessor = FakePreprocessor(),
            metricsCalculator = ImageMetricsCalculator(),
            privacyProcessor = RedactingPrivacyProcessor(),
            visionLlmClient = UnexpectedCallClient()
        )

        advisor.analyze(AnalysisRequest("content://media/1"))
    }

    private class RedactingPrivacyProcessor : PrivacyProcessor {
        override suspend fun process(payload: EncodedImagePayload): PrivacyProcessResult =
            PrivacyProcessResult(payload = payload, redacted = true)
    }

    private class FakePreprocessor : ImagePreprocessor {
        var callCount = 0
        override suspend fun preprocess(imageUri: String): PreprocessedImage {
            callCount++
            val argb = IntArray(32 * 32) { (0xFF shl 24) or (128 shl 16) or (128 shl 8) or 128 }
            return PreprocessedImage(
                originalWidth = 4000,
                originalHeight = 3000,
                metricsBuffer = PixelBuffer(32, 32, argb),
                uploadPayload = EncodedImagePayload(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()), 1024, 768)
            )
        }
    }

    private class CountingVisionClient(
        private val delegate: VisionLlmClient
    ) : VisionLlmClient {
        var callCount = 0
        override suspend fun analyzeImage(request: VisionLlmRequest): VisionLlmResponse {
            callCount++
            return delegate.analyzeImage(request)
        }
    }

    private class UnexpectedCallClient : VisionLlmClient {
        override suspend fun analyzeImage(request: VisionLlmRequest): VisionLlmResponse {
            throw AssertionError("VisionLlmClient must not be called in this test")
        }
    }
}

package photography.advisor.llm

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import photography.advisor.api.EncodedImagePayload
import photography.advisor.api.PhotographyAdvisorFactory
import photography.advisor.model.AnalysisErrorType

class OpenAiCompatibleClientTest {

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
    fun `sends bearer token base64 image and parses string choice content`() = runTest {
        val mockBody = """
            {
              "id": "chatcmpl-1",
              "model": "gpt-4o-mini-2024",
              "choices": [
                {
                  "index": 0,
                  "message": {
                    "role": "assistant",
                    "content": "{\"sceneType\":\"LANDSCAPE\",\"summary\":\"Clean shot.\"}"
                  }
                }
              ]
            }
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(mockBody))

        val config = VisionLlmConfig(
            baseUrl = server.url("/v1").toString(),
            apiKey = "test-secret-token",
            model = "gpt-4o-mini"
        )
        val client = OpenAiCompatibleClient(config)
        val payload = EncodedImagePayload(byteArrayOf(1, 2, 3, 4), width = 64, height = 64)

        val response = client.analyzeImage(
            VisionLlmRequest(
                systemPrompt = "You are a photo coach.",
                userPrompt = "Analyze this.",
                imagePayload = payload
            )
        )

        assertEquals("gpt-4o-mini-2024", response.modelId)
        assertTrue(response.rawContent.contains("\"sceneType\":\"LANDSCAPE\""))

        val recorded = server.takeRequest()
        assertEquals("/v1/chat/completions", recorded.path)
        assertEquals("Bearer test-secret-token", recorded.getHeader("Authorization"))
        val sentJson = JSONObject(recorded.body.readUtf8())
        assertEquals("gpt-4o-mini", sentJson.getString("model"))
        val userContent = sentJson.getJSONArray("messages").getJSONObject(1).getJSONArray("content")
        val imageUrl = userContent.getJSONObject(1).getJSONObject("image_url").getString("url")
        assertTrue(imageUrl.startsWith("data:image/jpeg;base64,"))
    }

    @Test
    fun `reuses external OkHttpClient connectionPool and dispatcher via PhotographyAdvisorFactory`() {
        val sharedPool = ConnectionPool(3, 2, TimeUnit.MINUTES)
        val sharedClient = OkHttpClient.Builder()
            .connectionPool(sharedPool)
            .build()

        val created = PhotographyAdvisorFactory.createLlmClient(
            llmConfig = VisionLlmConfig(
                baseUrl = server.url("/v1").toString(),
                apiKey = "k",
                model = "m",
                readTimeoutMs = 12_345L
            ),
            okHttpClient = sharedClient
        )

        assertSame(sharedPool, created.httpClient.connectionPool)
        assertSame(sharedClient.dispatcher, created.httpClient.dispatcher)
        assertEquals(12_345, created.httpClient.readTimeoutMillis)
    }

    @Test
    fun `maps http 401 403 429 500 and timeout to expected AnalysisErrorType`() = runTest {
        val statusesAndExpected = listOf(
            401 to AnalysisErrorType.AUTH_ERROR,
            403 to AnalysisErrorType.AUTH_ERROR,
            429 to AnalysisErrorType.RATE_LIMITED,
            500 to AnalysisErrorType.NETWORK_ERROR,
            503 to AnalysisErrorType.NETWORK_ERROR
        )
        for ((code, expectedType) in statusesAndExpected) {
            server.enqueue(MockResponse().setResponseCode(code).setBody("""{"error":"secret_upstream_token_$code"}"""))
            val client = OpenAiCompatibleClient(
                VisionLlmConfig(
                    baseUrl = server.url("/v1").toString(),
                    apiKey = "token",
                    model = "m1"
                )
            )
            var caught: VisionLlmException? = null
            try {
                client.analyzeImage(VisionLlmRequest("s", "u", EncodedImagePayload(byteArrayOf(1), 1, 1)))
            } catch (e: VisionLlmException) {
                caught = e
            }
            assertEquals("HTTP $code mapping", expectedType, caught?.errorType)
            assertFalse(
                "Exception message must not expose raw HTTP response body",
                caught?.message?.contains("secret_upstream_token") == true
            )
        }

        // Socket timeout test
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val timeoutClient = OpenAiCompatibleClient(
            VisionLlmConfig(
                baseUrl = server.url("/v1").toString(),
                apiKey = "token",
                model = "m1",
                connectTimeoutMs = 500L,
                readTimeoutMs = 200L,
                callTimeoutMs = 500L
            )
        )
        var timeoutEx: VisionLlmException? = null
        try {
            timeoutClient.analyzeImage(VisionLlmRequest("s", "u", EncodedImagePayload(byteArrayOf(1), 1, 1)))
        } catch (e: VisionLlmException) {
            timeoutEx = e
        }
        assertEquals(AnalysisErrorType.TIMEOUT, timeoutEx?.errorType)
    }

    @Test
    fun `maps malformed completion envelope to INVALID_MODEL_RESPONSE`() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"choices":[]}"""))
        val client = OpenAiCompatibleClient(
            VisionLlmConfig(
                baseUrl = server.url("/v1").toString(),
                apiKey = "token",
                model = "m1"
            )
        )

        var caught: VisionLlmException? = null
        try {
            client.analyzeImage(VisionLlmRequest("s", "u", EncodedImagePayload(byteArrayOf(1), 1, 1)))
        } catch (e: VisionLlmException) {
            caught = e
        }

        assertEquals(AnalysisErrorType.INVALID_MODEL_RESPONSE, caught?.errorType)
    }

    @Test
    fun `rejects invalid config with CONFIGURATION_ERROR and zero network calls`() = runTest {
        val badConfigs = listOf(
            VisionLlmConfig(baseUrl = "ftp://invalid.host/v1", apiKey = "k", model = "m"),
            VisionLlmConfig(baseUrl = server.url("/v1").toString(), apiKey = "   ", model = "m"),
            VisionLlmConfig(baseUrl = server.url("/v1").toString(), apiKey = "k", model = "  ")
        )
        for (cfg in badConfigs) {
            val client = OpenAiCompatibleClient(cfg)
            var caught: VisionLlmException? = null
            try {
                client.analyzeImage(VisionLlmRequest("s", "u", EncodedImagePayload(byteArrayOf(1), 1, 1)))
            } catch (e: VisionLlmException) {
                caught = e
            }
            assertEquals(AnalysisErrorType.CONFIGURATION_ERROR, caught?.errorType)
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `config toString masks secrets and extraHeaders cannot override reserved headers`() = runTest {
        val secretApiKey = "sk-super-secret-live-key-12345"
        val secretHeaderVal = "secret-custom-header-value"
        val config = VisionLlmConfig(
            baseUrl = server.url("/v1").toString(),
            apiKey = secretApiKey,
            model = "gpt-4o-mini",
            extraHeaders = mapOf(
                "Authorization" to "Bearer hijacked",
                "authorization" to "Bearer hijacked2",
                "content-type" to "text/plain",
                "X-Custom-Trace" to secretHeaderVal
            )
        )
        val rendered = config.toString()
        assertFalse(rendered.contains(secretApiKey))
        assertFalse(rendered.contains(secretHeaderVal))
        assertTrue(rendered.contains("apiKey=***"))

        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"choices":[{"message":{"content":"{\"sceneType\":\"OTHER\",\"summary\":\"Ok\"}"}}]}"""
            )
        )
        val client = OpenAiCompatibleClient(config)
        client.analyzeImage(VisionLlmRequest("s", "u", EncodedImagePayload(byteArrayOf(1), 1, 1)))

        val recorded = server.takeRequest()
        assertEquals("Bearer $secretApiKey", recorded.getHeader("Authorization"))
        assertTrue(recorded.getHeader("Content-Type")?.startsWith("application/json") == true)
        assertEquals(secretHeaderVal, recorded.getHeader("X-Custom-Trace"))
    }

    @Test
    fun `rejects oversized response body exceeding 1 MiB`() = runTest {
        val oversized = "x".repeat(OpenAiCompatibleClient.MAX_RESPONSE_BODY_BYTES + 128)
        server.enqueue(MockResponse().setResponseCode(200).setBody(oversized))
        val client = OpenAiCompatibleClient(
            VisionLlmConfig(baseUrl = server.url("/v1").toString(), apiKey = "k", model = "m")
        )

        var caught: VisionLlmException? = null
        try {
            client.analyzeImage(VisionLlmRequest("s", "u", EncodedImagePayload(byteArrayOf(1), 1, 1)))
        } catch (e: VisionLlmException) {
            caught = e
        }
        assertEquals(AnalysisErrorType.INVALID_MODEL_RESPONSE, caught?.errorType)
    }
}

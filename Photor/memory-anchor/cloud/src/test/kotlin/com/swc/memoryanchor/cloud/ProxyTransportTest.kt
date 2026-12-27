package com.swc.memoryanchor.cloud

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 回环 MockWebServer 传输行为测试（非外部网络）。 */
class ProxyTransportTest {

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

    private fun transport(backoffBaseMs: Long = 1L) = ProxyHttpTransport(
        CloudAiConfig(
            proxyBaseUrl = server.url("/").toString().trimEnd('/'),
            connectTimeoutMs = 2000, readTimeoutMs = 2000, callTimeoutMs = 5000,
            maxRetries = 3, backoffBaseMs = backoffBaseMs, jitterRatio = 0.0
        )
    )

    @Test
    fun `idempotency key header equals annotation key`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"annotations":{}}"""))
        transport().post("/annotate", "{}", "anno-key-xyz")
        val recorded = server.takeRequest()
        assertEquals("anno-key-xyz", recorded.headers["Idempotency-Key"])
    }

    @Test
    fun `4xx permanent failure performs no retry`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(400).setBody("bad request"))
        var error: Exception? = null
        try {
            transport().post("/annotate", "{}", "k")
        } catch (e: Exception) {
            error = e
        }
        assertTrue(error is ProxyHttpTransport.PermanentHttpException)
        assertEquals(1, server.requestCount) // 绝不重试
    }

    @Test
    fun `5xx retries within budget then succeeds`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500).setBody("err"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
        val body = transport(backoffBaseMs = 1L).post("/annotate", "{}", "k")
        assertEquals("ok", body)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `persistent 5xx exhausts retry budget`() = runBlocking {
        repeat(4) { server.enqueue(MockResponse().setResponseCode(503).setBody("err")) }
        var error: Exception? = null
        try {
            transport(backoffBaseMs = 1L).post("/annotate", "{}", "k")
        } catch (e: Exception) {
            error = e
        }
        assertTrue(error is ProxyHttpTransport.RetryableHttpException)
        assertEquals(4, server.requestCount) // 1 次原始 + 3 次重试上限
    }

    @Test
    fun `429 with retry after is retried`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(429).setBody("slow down")
                .addHeader("Retry-After", "0")
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
        val body = transport(backoffBaseMs = 1L).post("/annotate", "{}", "k")
        assertEquals("ok", body)
        assertEquals(2, server.requestCount)
    }
}

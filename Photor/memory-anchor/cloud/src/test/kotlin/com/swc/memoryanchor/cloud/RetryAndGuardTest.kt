package com.swc.memoryanchor.cloud

import com.swc.memoryanchor.contract.Evidence
import com.swc.memoryanchor.contract.KnowledgeEntityType
import com.swc.memoryanchor.contract.KnowledgeVerificationLevel
import com.swc.memoryanchor.contract.PlaceInsight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class RetryAndGuardTest {

    private val config = CloudAiConfig(
        proxyBaseUrl = "http://unused",
        maxRetries = 3, backoffBaseMs = 500L, backoffMaxMs = 8_000L, jitterRatio = 0.3
    )

    // ── 失败分类 ──

    @Test
    fun `http status classification`() {
        assertEquals(FailureKind.PERMANENT_4XX, RetryPlan.classifyHttpStatus(400))
        assertEquals(FailureKind.PERMANENT_4XX, RetryPlan.classifyHttpStatus(404))
        assertEquals(FailureKind.RATE_LIMITED, RetryPlan.classifyHttpStatus(429))
        assertEquals(FailureKind.RETRYABLE_5XX, RetryPlan.classifyHttpStatus(500))
        assertEquals(FailureKind.RETRYABLE_5XX, RetryPlan.classifyHttpStatus(503))
        assertEquals(FailureKind.UNKNOWN, RetryPlan.classifyHttpStatus(200))
    }

    // ── 退避间隔计算 ──

    @Test
    fun `backoff grows exponentially and caps at max`() {
        val rng = Random(42)
        val a0 = RetryPlan.computeBackoffMs(0, 500, 8_000, 0.0, rng)
        val a1 = RetryPlan.computeBackoffMs(1, 500, 8_000, 0.0, rng)
        val a2 = RetryPlan.computeBackoffMs(2, 500, 8_000, 0.0, rng)
        val a5 = RetryPlan.computeBackoffMs(5, 500, 8_000, 0.0, rng)
        assertEquals(500L, a0)
        assertEquals(1000L, a1)
        assertEquals(2000L, a2)
        assertEquals(8_000L, a5) // 封顶
    }

    @Test
    fun `jitter stays within symmetric band`() {
        val rng = Random(7)
        repeat(50) {
            val d = RetryPlan.computeBackoffMs(1, 500, 8_000, 0.3, rng)
            assertTrue(d in 700L..1300L)
        }
    }

    @Test
    fun `4xx permanent failure never retries`() {
        assertNull(RetryPlan.delayBeforeRetryMs(0, FailureKind.PERMANENT_4XX, null, config))
    }

    @Test
    fun `retry budget exhausted returns null`() {
        // maxRetries = 3：attempt 3 已达上限
        assertNull(RetryPlan.delayBeforeRetryMs(3, FailureKind.RETRYABLE_5XX, null, config))
        assertNull(RetryPlan.delayBeforeRetryMs(3, FailureKind.RETRYABLE_TIMEOUT, null, config))
    }

    @Test
    fun `timeout is retryable within budget`() {
        assertTrue(RetryPlan.isRetryable(FailureKind.RETRYABLE_TIMEOUT))
        val d = RetryPlan.delayBeforeRetryMs(0, FailureKind.RETRYABLE_TIMEOUT, null, config)
        assertTrue(d != null && d > 0)
    }

    @Test
    fun `429 honors retry after header over exponential backoff`() {
        val delay = RetryPlan.delayBeforeRetryMs(0, FailureKind.RATE_LIMITED, "7", config)
        assertEquals(7000L, delay)
    }

    @Test
    fun `429 without retry after falls back to backoff`() {
        val delay = RetryPlan.delayBeforeRetryMs(0, FailureKind.RATE_LIMITED, null, config)
        assertTrue(delay != null && delay in 0L..2000L)
    }

    // ── 防幻觉降级 ──

    private fun insight(sources: List<Evidence>) = PlaceInsight(
        insightId = "i", entityName = "天津之眼", entityType = KnowledgeEntityType.LANDMARK,
        briefText = "b", poeticLine = "p", sources = sources,
        verificationLevel = KnowledgeVerificationLevel.VERIFIED_REFERENCE
    )

    @Test
    fun `insight without evidence degrades to unverified impression only`() {
        val downgraded = HallucinationGuard.downgradeOne(insight(emptyList()))
        assertEquals(KnowledgeVerificationLevel.UNVERIFIED_IMPRESSION_ONLY, downgraded.verificationLevel)
        assertTrue(downgraded.sources.isEmpty())
    }

    @Test
    fun `insight with non whitelisted source degrades`() {
        val evil = insight(listOf(Evidence("https://random-blog.example.com/x", "个人博客", 0L)))
        val downgraded = HallucinationGuard.downgradeOne(evil)
        assertEquals(KnowledgeVerificationLevel.UNVERIFIED_IMPRESSION_ONLY, downgraded.verificationLevel)
    }

    @Test
    fun `insight with whitelisted sources stays verified`() {
        val trusted = insight(listOf(Evidence("https://zh.wikipedia.org/wiki/x", "维基百科", 0L)))
        val kept = HallucinationGuard.downgradeOne(trusted)
        assertEquals(KnowledgeVerificationLevel.VERIFIED_REFERENCE, kept.verificationLevel)
    }

    @Test
    fun `mixed evidence with one untrusted source degrades whole insight`() {
        val mixed = insight(
            listOf(
                Evidence("https://zh.wikipedia.org/wiki/x", "维基百科", 0L),
                Evidence("https://unknown.site/y", "未知来源", 0L)
            )
        )
        assertEquals(
            KnowledgeVerificationLevel.UNVERIFIED_IMPRESSION_ONLY,
            HallucinationGuard.downgradeOne(mixed).verificationLevel
        )
    }
}

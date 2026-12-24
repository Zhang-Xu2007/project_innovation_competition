package com.swc.memoryanchor.cloud

import kotlin.math.min
import kotlin.random.Random

/** 失败分类：4xx 永久失败不再重试；5xx/超时可退避重试；429 限流须遵守 Retry-After。 */
enum class FailureKind { PERMANENT_4XX, RETRYABLE_5XX, RETRYABLE_TIMEOUT, RATE_LIMITED, UNKNOWN }

object RetryPlan {

    fun classifyHttpStatus(code: Int): FailureKind = when {
        code == 429 -> FailureKind.RATE_LIMITED
        code in 400..499 -> FailureKind.PERMANENT_4XX
        code in 500..599 -> FailureKind.RETRYABLE_5XX
        else -> FailureKind.UNKNOWN
    }

    /** attempt 从 0 起算；指数退避 base·2^attempt，封顶 backoffMaxMs，加对称抖动。 */
    fun computeBackoffMs(
        attempt: Int,
        backoffBaseMs: Long,
        backoffMaxMs: Long,
        jitterRatio: Double,
        random: Random = Random.Default
    ): Long {
        val raw = backoffBaseMs shl attempt.coerceAtMost(10)
        val capped = min(raw, backoffMaxMs)
        val jitterRange = (capped * jitterRatio).toLong()
        val jitter = if (jitterRange > 0) random.nextLong(-jitterRange, jitterRange + 1) else 0L
        return (capped + jitter).coerceAtLeast(0L)
    }

    /** 429 时服务端 Retry-After（秒）优先于指数退避。 */
    fun delayBeforeRetryMs(
        attempt: Int,
        kind: FailureKind,
        retryAfterHeader: String?,
        config: CloudAiConfig,
        random: Random = Random.Default
    ): Long? {
        if (kind == FailureKind.PERMANENT_4XX || kind == FailureKind.UNKNOWN) return null
        if (attempt >= config.maxRetries) return null // 已达重试预算上限
        if (kind == FailureKind.RATE_LIMITED) {
            val serverDelay = retryAfterHeader?.trim()?.toLongOrNull()
            if (serverDelay != null) return serverDelay * 1000L
        }
        return computeBackoffMs(attempt, config.backoffBaseMs, config.backoffMaxMs, config.jitterRatio, random)
    }

    /** 尝试次数预算：上限 maxRetries 次重试（即最多 1 + maxRetries 次请求）。 */
    fun isRetryable(kind: FailureKind): Boolean =
        kind == FailureKind.RETRYABLE_5XX || kind == FailureKind.RETRYABLE_TIMEOUT || kind == FailureKind.RATE_LIMITED
}

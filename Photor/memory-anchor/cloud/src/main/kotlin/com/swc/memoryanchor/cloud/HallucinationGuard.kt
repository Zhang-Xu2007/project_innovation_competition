package com.swc.memoryanchor.cloud

import com.swc.memoryanchor.contract.Evidence
import com.swc.memoryanchor.contract.KnowledgeVerificationLevel
import com.swc.memoryanchor.contract.PlaceInsight

/**
 * 防幻觉降级解析（§6.3 红线）：
 * 代理回包中的洞察若无白名单可信证据（Evidence 为空或 URL 不在白名单域名内），
 * 一律强制降级为 UNVERIFIED_IMPRESSION_ONLY —— 只输出画面印象，零历史年代编造。
 */
object HallucinationGuard {

    /** 默认白名单域名（v1 演示集）；接入真源时由部署配置注入。 */
    val DEFAULT_WHITELIST = listOf("zh.wikipedia.org", "en.wikipedia.org", "baike.baidu.com", "fixture.demo")

    fun isWhitelisted(url: String, whitelist: List<String> = DEFAULT_WHITELIST): Boolean =
        whitelist.any { domain -> url.contains(domain) }

    fun downgradeIfUnverified(
        insights: List<PlaceInsight>,
        whitelist: List<String> = DEFAULT_WHITELIST
    ): List<PlaceInsight> = insights.map { downgradeOne(it, whitelist) }

    fun downgradeOne(
        insight: PlaceInsight,
        whitelist: List<String> = DEFAULT_WHITELIST
    ): PlaceInsight {
        val hasTrustedEvidence = insight.sources.isNotEmpty() && insight.sources.all { isWhitelisted(it.url, whitelist) }
        return if (hasTrustedEvidence) insight
        else insight.copy(
            verificationLevel = KnowledgeVerificationLevel.UNVERIFIED_IMPRESSION_ONLY,
            sources = emptyList() // 不可信证据不出现在交付物中
        )
    }

    /** 合成纯画面印象：无任何史实断言的兜底洞察。 */
    fun impressionOnly(insight: PlaceInsight): PlaceInsight =
        insight.copy(
            verificationLevel = KnowledgeVerificationLevel.UNVERIFIED_IMPRESSION_ONLY,
            sources = emptyList()
        )
}

/** Evidence 构造辅助：供代理解析层使用。 */
fun evidenceOrNull(url: String?, title: String?, checkedAtEpochMs: Long): Evidence? =
    if (url.isNullOrBlank() || title.isNullOrBlank()) null else Evidence(url, title, checkedAtEpochMs)

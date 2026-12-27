package com.swc.memoryanchor.cloud

import com.swc.memoryanchor.core.EventRecapComposer
import com.swc.memoryanchor.core.PhotoUnderstandingService
import com.swc.memoryanchor.core.PlaceKnowledgeEnricher
import com.swc.memoryanchor.core.ReverseGeocodingService

/** 云端 AI 代理配置：客户端只持有轻量代理端点，严禁供应商 Key 进包。 */
data class CloudAiConfig(
    val proxyBaseUrl: String,
    val connectTimeoutMs: Long = 10_000L,
    val readTimeoutMs: Long = 30_000L,
    val callTimeoutMs: Long = 45_000L,
    val maxRetries: Int = 3,
    val backoffBaseMs: Long = 500L,
    val backoffMaxMs: Long = 8_000L,
    val jitterRatio: Double = 0.3
)

/** 四个云端能力端口的成组句柄。 */
data class CloudServices(
    val photoUnderstanding: PhotoUnderstandingService,
    val placeKnowledgeEnricher: PlaceKnowledgeEnricher,
    val eventRecapComposer: EventRecapComposer,
    val reverseGeocoding: ReverseGeocodingService
)

object CloudServiceFactory {
    /**
     * demoFixtureMode = true → 无网络确定性假数据（sandbox 演示）；
     * 否则装配 OkHttp 代理客户端（指数退避 + 幂等键 + 防幻觉降级）。
     */
    fun create(config: CloudAiConfig, demoFixtureMode: Boolean): CloudServices =
        if (demoFixtureMode) FixtureCloudServices.asServices() else ProxyCloudServices.create(config)
}

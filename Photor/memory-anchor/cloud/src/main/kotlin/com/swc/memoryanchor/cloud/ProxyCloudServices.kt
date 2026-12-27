package com.swc.memoryanchor.cloud

import kotlinx.serialization.encodeToString
import com.swc.memoryanchor.contract.CoordinateSystem
import com.swc.memoryanchor.contract.DaySlot
import com.swc.memoryanchor.contract.Evidence
import com.swc.memoryanchor.contract.GeoPoint
import com.swc.memoryanchor.contract.KnowledgeEntityType
import com.swc.memoryanchor.contract.KnowledgeVerificationLevel
import com.swc.memoryanchor.contract.LocationSource
import com.swc.memoryanchor.contract.PhotoAnnotation
import com.swc.memoryanchor.contract.PlaceInsight
import com.swc.memoryanchor.contract.RecapChapter
import com.swc.memoryanchor.contract.RecapPerspective
import com.swc.memoryanchor.contract.RecapStyle
import com.swc.memoryanchor.contract.ResolvedLocation
import com.swc.memoryanchor.core.EventRecapComposer
import com.swc.memoryanchor.core.EventRecapDraft
import com.swc.memoryanchor.core.PhotoUnderstandingService
import com.swc.memoryanchor.core.PlaceKnowledgeEnricher
import com.swc.memoryanchor.core.RecapComposeInput
import com.swc.memoryanchor.core.ReverseGeocodingService
import com.swc.memoryanchor.core.UserProfileSnapshot
import com.swc.memoryanchor.core.VisionInput
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

// ── 代理线路协议 DTO（v1 最小无服务器代理；客户端与代理双端共享此形状）──

@Serializable
internal data class WirePhotoAnnotation(
    val landmarks: List<String> = emptyList(),
    val foods: List<String> = emptyList(),
    val peopleClues: List<String> = emptyList(),
    val activities: List<String> = emptyList(),
    val moodTone: String = "",
    val aestheticScore: Double = 0.0,
    val representativeScore: Double = 0.0,
    val caption: String = ""
)

@Serializable
internal data class WireAnnotateResponse(val annotations: Map<String, WirePhotoAnnotation> = emptyMap())

@Serializable
internal data class WireEvidence(val url: String, val title: String, val checkedAtEpochMs: Long)

@Serializable
internal data class WireInsight(
    val insightId: String,
    val entityName: String,
    val entityType: String,
    val briefText: String,
    val poeticLine: String,
    val sources: List<WireEvidence> = emptyList()
)

@Serializable
internal data class WireEnrichResponse(val insights: List<WireInsight> = emptyList())

@Serializable
internal data class WireChapter(
    val chapterId: String,
    val localDay: String? = null,
    val daySlot: String,
    val heading: String,
    val photoIds: List<String> = emptyList(),
    val prose: String,
    val poeticQuote: String? = null,
    val tags: List<String> = emptyList()
)

@Serializable
internal data class WireComposeResponse(
    val title: String,
    val summary: String,
    val chapters: List<WireChapter> = emptyList(),
    val highlights: Map<String, List<String>> = emptyMap()
)

@Serializable
internal data class WireResolvedLocation(
    val city: String? = null,
    val district: String? = null,
    val poiName: String? = null,
    val confidence: Double = 0.0
)

internal class ProxyHttpTransport(private val config: CloudAiConfig) {

    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(config.connectTimeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(config.readTimeoutMs, TimeUnit.MILLISECONDS)
        .callTimeout(config.callTimeoutMs, TimeUnit.MILLISECONDS)
        .build()

    class PermanentHttpException(val code: Int) : IOException("permanent http $code")
    class RetryableHttpException(val code: Int) : IOException("retryable http $code")

    /**
     * POST JSON，携带 Idempotency-Key = annotationKey；
     * 5xx/超时/429（遵守 Retry-After）指数退避加抖动（上限 maxRetries 次），4xx 立即永久失败。
     */
    suspend fun post(path: String, bodyJson: String, idempotencyKey: String): String {
        var attempt = 0
        var lastError: IOException? = null
        while (true) {
            val request = Request.Builder()
                .url(config.proxyBaseUrl.trimEnd('/') + path)
                .header("Idempotency-Key", idempotencyKey)
                .post(bodyJson.toRequestBody("application/json".toMediaType()))
                .build()
            var failureKind: FailureKind? = null
            var retryAfter: String? = null
            try {
                client.newCall(request).execute().use { response ->
                    when {
                        response.isSuccessful -> return requireNotNull(response.body).string()
                        else -> {
                            failureKind = RetryPlan.classifyHttpStatus(response.code)
                            retryAfter = response.header("Retry-After")
                            lastError = if (failureKind == FailureKind.PERMANENT_4XX) {
                                PermanentHttpException(response.code)
                            } else {
                                RetryableHttpException(response.code)
                            }
                        }
                    }
                }
            } catch (e: IOException) {
                failureKind = FailureKind.RETRYABLE_TIMEOUT
                lastError = e
            }

            val kind = failureKind ?: FailureKind.UNKNOWN
            if (kind == FailureKind.PERMANENT_4XX) throw lastError!!
            val delayMs = RetryPlan.delayBeforeRetryMs(attempt, kind, retryAfter, config)
                ?: throw lastError ?: IOException("unknown transport failure")
            delay(delayMs)
            attempt++
        }
    }
}

/** OkHttp 代理客户端四接口实现。 */
object ProxyCloudServices {

    fun create(config: CloudAiConfig): CloudServices {
        val transport = ProxyHttpTransport(config)
        return CloudServices(
            photoUnderstanding = ProxyPhotoUnderstanding(config, transport),
            placeKnowledgeEnricher = ProxyPlaceKnowledge(config, transport),
            eventRecapComposer = ProxyRecapComposer(config, transport),
            reverseGeocoding = ProxyReverseGeocoding(config, transport)
        )
    }

    internal class ProxyPhotoUnderstanding(
        private val config: CloudAiConfig,
        private val transport: ProxyHttpTransport
    ) : PhotoUnderstandingService {
        override suspend fun annotateBatch(batch: List<VisionInput>): Result<Map<String, PhotoAnnotation>> = runCatching {
            val aggregateKey = batch.joinToString("+") { it.annotationKey }
            // v1 线路协议：bytes 以 base64 编码随批次上送（代理侧再投递多模态模型）
            val items = batch.joinToString(",") { input ->
                val b64 = java.util.Base64.getEncoder().encodeToString(input.jpegBytes)
                """{"annotationKey":"${input.annotationKey}","jpegBase64":"$b64","takenAtEpochMs":${input.takenAtEpochMs ?: "null"},"cityHint":${input.cityHint?.let { "\"$it\"" } ?: "null"}}"""
            }
            val body = transport.post("/annotate", """{"items":[$items]}""", aggregateKey)
            val parsed = transport.json.decodeFromString<WireAnnotateResponse>(body)
            parsed.annotations.mapValues { (_, w) ->
                PhotoAnnotation(
                    landmarks = w.landmarks, foods = w.foods, peopleClues = w.peopleClues,
                    activities = w.activities, moodTone = w.moodTone,
                    aestheticScore = w.aestheticScore, representativeScore = w.representativeScore,
                    caption = w.caption
                )
            }
        }
    }

    internal class ProxyPlaceKnowledge(
        private val config: CloudAiConfig,
        private val transport: ProxyHttpTransport
    ) : PlaceKnowledgeEnricher {
        override suspend fun enrich(
            key: String, entityName: String, entityType: KnowledgeEntityType,
            cityName: String?, style: RecapStyle
        ): Result<List<PlaceInsight>> = runCatching {
            val body = transport.post(
                "/enrich",
                """{"entityName":"$entityName","entityType":"${entityType.name}","cityName":${cityName?.let { "\"$it\"" } ?: "null"},"style":"${style.name}"}""",
                key
            )
            val parsed = transport.json.decodeFromString<WireEnrichResponse>(body)
            val insights = parsed.insights.map { w ->
                PlaceInsight(
                    insightId = w.insightId,
                    entityName = w.entityName,
                    entityType = runCatching { KnowledgeEntityType.valueOf(w.entityType) }
                        .getOrDefault(KnowledgeEntityType.LANDMARK),
                    briefText = w.briefText,
                    poeticLine = w.poeticLine,
                    sources = w.sources.map { Evidence(it.url, it.title, it.checkedAtEpochMs) },
                    verificationLevel = KnowledgeVerificationLevel.VERIFIED_REFERENCE
                )
            }
            // 防幻觉降级：无白名单可信证据一律 UNVERIFIED_IMPRESSION_ONLY
            HallucinationGuard.downgradeIfUnverified(insights)
        }
    }

    internal class ProxyRecapComposer(
        private val config: CloudAiConfig,
        private val transport: ProxyHttpTransport
    ) : EventRecapComposer {
        override suspend fun compose(
            key: String, inputs: List<RecapComposeInput>,
            profile: UserProfileSnapshot, perspective: RecapPerspective
        ): Result<EventRecapDraft> = runCatching {
            val items = inputs.joinToString(",") { input ->
                """{"photoId":"${input.photoId}","takenAtEpochMs":${input.takenAtEpochMs ?: "null"},"city":${input.place?.city?.let { "\"$it\"" } ?: "null"},"caption":${input.annotation?.caption?.let { "\"$it\"" } ?: "null"}}"""
            }
            val body = transport.post(
                "/compose",
                """{"perspective":"${perspective.name}","style":"${profile.preferredStyle.name}","items":[$items]}""",
                key
            )
            val parsed = transport.json.decodeFromString<WireComposeResponse>(body)
            EventRecapDraft(
                title = parsed.title,
                summary = parsed.summary,
                chapters = parsed.chapters.map { w ->
                    RecapChapter(
                        chapterId = w.chapterId,
                        localDay = w.localDay,
                        daySlot = runCatching { DaySlot.valueOf(w.daySlot) }.getOrDefault(DaySlot.UNDATED),
                        heading = w.heading,
                        photoIds = w.photoIds,
                        prose = w.prose,
                        poeticQuote = w.poeticQuote,
                        tags = w.tags
                    )
                },
                highlights = parsed.highlights
            )
        }
    }

    internal class ProxyReverseGeocoding(
        private val config: CloudAiConfig,
        private val transport: ProxyHttpTransport
    ) : ReverseGeocodingService {
        override val targetCrs: CoordinateSystem = CoordinateSystem.WGS84

        override suspend fun resolve(pointInTargetCrs: GeoPoint): Result<ResolvedLocation?> = runCatching {
            val key = "geocode:${pointInTargetCrs.latitude},${pointInTargetCrs.longitude}"
            val body = transport.post(
                "/reverse-geocode",
                """{"latitude":${pointInTargetCrs.latitude},"longitude":${pointInTargetCrs.longitude},"crs":"${targetCrs.name}"}""",
                key
            )
            val w = transport.json.decodeFromString<WireResolvedLocation>(body)
            if (w.city == null) null else ResolvedLocation(
                city = w.city, district = w.district, poiName = w.poiName,
                source = LocationSource.EXIF_GPS, confidence = w.confidence
            )
        }
    }
}

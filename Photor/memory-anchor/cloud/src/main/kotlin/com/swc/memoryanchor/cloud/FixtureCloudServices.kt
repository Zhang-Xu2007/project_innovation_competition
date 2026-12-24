package com.swc.memoryanchor.cloud

import com.swc.memoryanchor.contract.CoordinateSystem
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
import com.swc.memoryanchor.contract.DaySlot
import com.swc.memoryanchor.core.EventRecapComposer
import com.swc.memoryanchor.core.EventRecapDraft
import com.swc.memoryanchor.core.PhotoUnderstandingService
import com.swc.memoryanchor.core.PlaceKnowledgeEnricher
import com.swc.memoryanchor.core.RecapComposeInput
import com.swc.memoryanchor.core.ReverseGeocodingService
import com.swc.memoryanchor.core.UserProfileSnapshot
import com.swc.memoryanchor.core.VisionInput

/**
 * Demo fixture 模式：四接口的确定性假数据实现，零网络、同输入同输出，
 * 覆盖地标/美食/人物/活动/情绪字段，供 sandbox 演示与联调用。
 * DataOriginTag.DEMO_FIXTURE 由上层标注，本实现只负责确定性。
 */
object FixtureCloudServices {

    fun asServices() = CloudServices(
        photoUnderstanding = FixturePhotoUnderstanding,
        placeKnowledgeEnricher = FixturePlaceKnowledge,
        eventRecapComposer = FixtureRecapComposer,
        reverseGeocoding = FixtureReverseGeocoding
    )

    private val landmarkPool = listOf("天津之眼", "五大道", "古文化街", "意式风情区", "海河游船码头")
    private val foodPool = listOf("煎饼果子", "锅巴菜", "狗不理包子", "十八街麻花", "耳朵眼炸糕")
    private val peoplePool = listOf("家人合影", "同窗好友", "伴侣同行", "独自留影")
    private val activityPool = listOf("登高远眺", "河边漫步", "街区闲逛", "夜景打卡")
    private val moodPool = listOf("温暖惬意", "宁静悠远", "欢欣雀跃", "怀旧绵长")

    private fun stableIndex(seed: String, mod: Int): Int =
        (seed.hashCode() and Int.MAX_VALUE) % mod

    object FixtureReverseGeocoding : ReverseGeocodingService {
        override val targetCrs: CoordinateSystem = CoordinateSystem.WGS84

        override suspend fun resolve(pointInTargetCrs: GeoPoint): Result<ResolvedLocation?> = runCatching {
            if (!pointInTargetCrs.isValidWgs84()) return@runCatching null
            // 以坐标网格做确定性映射：天津周边坐标 → 天津，其他 → 北京兜底
            val inTianjin = pointInTargetCrs.latitude in 38.5..40.2 && pointInTargetCrs.longitude in 116.8..118.2 &&
                kotlin.math.abs(pointInTargetCrs.latitude - 39.15) < 0.5
            val idx = stableIndex("${pointInTargetCrs.latitude},${pointInTargetCrs.longitude}", landmarkPool.size)
            if (inTianjin) {
                ResolvedLocation(
                    city = "天津市", district = "河北区", poiName = landmarkPool[idx],
                    source = LocationSource.EXIF_GPS, confidence = 0.95
                )
            } else {
                ResolvedLocation(
                    city = "北京市", district = "东城区", poiName = null,
                    source = LocationSource.EXIF_GPS, confidence = 0.9
                )
            }
        }
    }

    object FixturePhotoUnderstanding : PhotoUnderstandingService {
        override suspend fun annotateBatch(batch: List<VisionInput>): Result<Map<String, PhotoAnnotation>> = runCatching {
            batch.associate { input ->
                val idx = stableIndex(input.annotationKey, landmarkPool.size)
                val fIdx = stableIndex(input.annotationKey.reversed(), foodPool.size)
                input.annotationKey to PhotoAnnotation(
                    landmarks = listOf(landmarkPool[idx]),
                    foods = listOf(foodPool[fIdx], foodPool[(fIdx + 2) % foodPool.size]),
                    peopleClues = listOf(peoplePool[idx % peoplePool.size]),
                    activities = listOf(activityPool[fIdx % activityPool.size]),
                    moodTone = moodPool[(idx + fIdx) % moodPool.size],
                    aestheticScore = 0.6 + (idx % 3) * 0.1,
                    representativeScore = 0.55 + (fIdx % 4) * 0.1,
                    caption = "${landmarkPool[idx]}前的${moodPool[(idx + fIdx) % moodPool.size]}一刻"
                )
            }
        }
    }

    object FixturePlaceKnowledge : PlaceKnowledgeEnricher {
        override suspend fun enrich(
            key: String, entityName: String, entityType: KnowledgeEntityType,
            cityName: String?, style: RecapStyle
        ): Result<List<PlaceInsight>> = runCatching {
            val idx = stableIndex(key + entityName, 2)
            val (brief, line) = when (entityType) {
                KnowledgeEntityType.LANDMARK -> when (idx) {
                    0 -> "「$entityName」是${cityName ?: "当地"}著名的城市地标，承载着几代人的城市记忆。" to "轮转的光影里，藏着一座城的温柔。"
                    else -> "「$entityName」静立于${cityName ?: "此地"}一隅，见证了岁月与烟火的流转。" to "砖石无言，却把时光说给了风听。"
                }
                KnowledgeEntityType.FOOD -> when (idx) {
                    0 -> "「$entityName」是${cityName ?: "当地"}人舌尖上的老味道，讲究现做现吃。" to "一口人间烟火，最抚凡人心。"
                    else -> "「$entityName」的香气穿过老街，是${cityName ?: "此地"}最地道的味觉名片。" to "味觉记得的，比记忆更长久。"
                }
            }
            listOf(
                PlaceInsight(
                    insightId = "fixture-insight-${entityName.hashCode() and Int.MAX_VALUE}",
                    entityName = entityName,
                    entityType = entityType,
                    briefText = brief,
                    poeticLine = line,
                    sources = listOf(
                        Evidence(
                            url = "https://fixture.demo/encyclopedia/${entityName.hashCode() and Int.MAX_VALUE}",
                            title = "演示百科词条（Fixture）",
                            checkedAtEpochMs = 1_734_000_000_000L
                        )
                    ),
                    verificationLevel = KnowledgeVerificationLevel.VERIFIED_REFERENCE
                )
            )
        }
    }

    object FixtureRecapComposer : EventRecapComposer {
        override suspend fun compose(
            key: String, inputs: List<RecapComposeInput>,
            profile: UserProfileSnapshot, perspective: RecapPerspective
        ): Result<EventRecapDraft> = runCatching {
            val datedInputs = inputs.filter { it.takenAtEpochMs != null }
            val cities = inputs.mapNotNull { it.place?.city }.distinct()
            val cityLabel = cities.firstOrNull() ?: "未定位之地"
            val landmarks = inputs.flatMap { it.annotation?.landmarks ?: emptyList() }.distinct()
            val foods = inputs.flatMap { it.annotation?.foods ?: emptyList() }.distinct()
            val people = inputs.flatMap { it.annotation?.peopleClues ?: emptyList() }.distinct()

            val slots = listOf(DaySlot.MORNING, DaySlot.AFTERNOON, DaySlot.EVENING)
            val chapters = datedInputs.groupBy { input ->
                val hour = ((input.takenAtEpochMs!! / 3_600_000L) % 24 + 8) % 24 // 近似东八区时段
                when {
                    hour in 5..10 -> DaySlot.MORNING
                    hour in 11..16 -> DaySlot.AFTERNOON
                    else -> DaySlot.EVENING
                }
            }.toSortedMap(compareBy { slots.indexOf(it) }).entries.mapIndexed { i, (slot, members) ->
                RecapChapter(
                    chapterId = "fixture-chapter-$i",
                    localDay = null,
                    daySlot = slot,
                    heading = when (slot) {
                        DaySlot.MORNING -> "清晨的第一缕光"
                        DaySlot.AFTERNOON -> "午后的漫步时光"
                        DaySlot.EVENING -> "夜色渐浓时"
                        else -> "未定时光"
                    },
                    photoIds = members.map { it.photoId },
                    prose = "在${cityLabel}的${if (slot == DaySlot.MORNING) "清晨" else if (slot == DaySlot.AFTERNOON) "午后" else "夜晚"}，镜头记下了这段不疾不徐的时光。",
                    poeticQuote = "山一程，水一程，身向榆关那畔行。",
                    tags = members.flatMap { it.annotation?.landmarks ?: emptyList() }.distinct()
                )
            }

            EventRecapDraft(
                title = "${cityLabel}之行",
                summary = "共 ${inputs.size} 个瞬间，${landmarks.size} 处地标，${foods.size} 味美食。",
                chapters = chapters,
                highlights = buildMap {
                    if (landmarks.isNotEmpty()) put("名胜地点", landmarks)
                    if (foods.isNotEmpty()) put("美食清单", foods)
                    if (people.isNotEmpty()) put("同行瞬间", people)
                }
            )
        }
    }
}

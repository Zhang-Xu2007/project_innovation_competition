package com.swc.memoryanchor.core

import com.swc.memoryanchor.contract.PhotoAnnotation
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

enum class ThemeKind { ON_THIS_DAY, LAST_MONTH_HERE, TRAVEL_TIME, FOOD_TIME, RECENT_HIGHLIGHTS }

data class ThemeCandidatePhoto(
    val photoId: String,
    val takenAtEpochMs: Long?,
    val city: String?,
    val isAwayFromHome: Boolean,
    val annotation: PhotoAnnotation?
)

data class ThemeCardRecommendation(
    val kind: ThemeKind,
    val title: String,
    val photoIds: List<String>,
    val actualTimeSpanLabel: String,
    val generationReason: String,
    val isColdStartFallback: Boolean
)

/**
 * 主题推荐卡冷启动自适应（纯函数，§3.3④）：
 * 优先级 ON_THIS_DAY → LAST_MONTH_HERE → TRAVEL_TIME → FOOD_TIME → RECENT_HIGHLIGHTS；
 * 每主题命中不足 2 张即跳过；全部落空时冷启动降级为「最近出行/近期美食/本周精选/首批高光」，
 * 每张卡强制输出真实跨度 actualTimeSpanLabel 与 generationReason，绝不伪造历史标签。
 * 2 月 29 日闰年安全：以闰年（2000）为参照计算年中日序，±3 天环面窗口匹配。
 */
object ThemeCardRecommender {

    const val ON_THIS_DAY_WINDOW_DAYS = 3L
    const val MIN_PHOTOS_PER_CARD = 2
    private const val LAST_MONTH_MIN_DAYS = 25L
    private const val LAST_MONTH_MAX_DAYS = 35L
    private const val RECENT_HIGHLIGHT_WINDOW_DAYS = 7L

    fun recommend(
        photos: List<ThemeCandidatePhoto>,
        nowEpochMs: Long,
        homeCityName: String?,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<ThemeCardRecommendation> {
        val now = Instant.ofEpochMilli(nowEpochMs).atZone(zoneId).toLocalDate()
        fun localDate(photo: ThemeCandidatePhoto): LocalDate? =
            photo.takenAtEpochMs?.let { Instant.ofEpochMilli(it).atZone(zoneId).toLocalDate() }

        fun spanLabel(dates: List<LocalDate>): String {
            if (dates.isEmpty()) return "未定日期"
            val min = dates.min()
            val max = dates.max()
            return if (min == max) "$min" else "$min 至 $max"
        }

        fun buildCard(
            kind: ThemeKind,
            title: String,
            hits: List<ThemeCandidatePhoto>,
            coldStart: Boolean,
            reason: String
        ): ThemeCardRecommendation {
            val dates = hits.mapNotNull { localDate(it) }
            return ThemeCardRecommendation(
                kind = kind,
                title = title,
                photoIds = hits.map { it.photoId },
                actualTimeSpanLabel = spanLabel(dates),
                generationReason = reason,
                isColdStartFallback = coldStart
            )
        }

        val dated = photos.filter { it.takenAtEpochMs != null }

        // ── ON_THIS_DAY：跨年 ≥1 年、±3 天闰年安全窗口 ──
        val onThisDayHits = dated.filter { photo ->
            val d = localDate(photo) ?: return@filter false
            val yearsAgo = ChronoUnit.YEARS.between(normalizeFeb29(d), normalizeFeb29(now))
            if (yearsAgo < 1) return@filter false
            circularDayDistance(dayOfLeapYear(d), dayOfLeapYear(now)) <= ON_THIS_DAY_WINDOW_DAYS
        }

        // ── LAST_MONTH_HERE：25–35 天前且具备地点参照（无参照整体跳过该主题）──
        val lastMonthHits: List<ThemeCandidatePhoto> = if (homeCityName == null) {
            emptyList()
        } else {
            dated.filter { photo ->
                val d = localDate(photo) ?: return@filter false
                val daysAgo = ChronoUnit.DAYS.between(d, now)
                daysAgo in LAST_MONTH_MIN_DAYS..LAST_MONTH_MAX_DAYS && photo.city == homeCityName
            }
        }

        val travelHits = photos.filter { it.isAwayFromHome }
        val foodHits = photos.filter { it.annotation?.foods?.isNotEmpty() == true }

        val recentHits = dated.filter { photo ->
            val d = localDate(photo) ?: return@filter false
            ChronoUnit.DAYS.between(d, now) in 0..RECENT_HIGHLIGHT_WINDOW_DAYS
        }.sortedByDescending { it.annotation?.representativeScore ?: 0.0 }

        // 按优先级挑选命中数达标的主题
        val priorityThemes = listOf(
            Triple(ThemeKind.ON_THIS_DAY, "往年今日", onThisDayHits),
            Triple(ThemeKind.LAST_MONTH_HERE, "上月此处", lastMonthHits),
            Triple(ThemeKind.TRAVEL_TIME, "旅游时光", travelHits),
            Triple(ThemeKind.FOOD_TIME, "美食时光", foodHits),
            Triple(ThemeKind.RECENT_HIGHLIGHTS, "近期高光", recentHits)
        )

        val cards = mutableListOf<ThemeCardRecommendation>()
        for ((kind, title, hits) in priorityThemes) {
            if (hits.size >= MIN_PHOTOS_PER_CARD) {
                cards.add(
                    buildCard(kind, title, hits, coldStart = false, reason = "命中「$title」真实日期/主题匹配")
                )
            }
        }
        if (cards.isNotEmpty()) return cards

        // ── 冷启动降级：诚实标注真实跨度，绝不伪造 ──
        val firstHighlights = photos.sortedByDescending { it.annotation?.representativeScore ?: 0.0 }
        val coldStartPool = listOf(
            Triple(ThemeKind.TRAVEL_TIME, "最近一次出行", travelHits),
            Triple(ThemeKind.FOOD_TIME, "近期美食", foodHits),
            Triple(ThemeKind.RECENT_HIGHLIGHTS, "本周精选", recentHits),
            Triple(ThemeKind.RECENT_HIGHLIGHTS, "首批高光", firstHighlights)
        )
        val fallback = mutableListOf<ThemeCardRecommendation>()
        val usedKinds = mutableSetOf<String>()
        for ((kind, title, hits) in coldStartPool) {
            if (hits.size >= MIN_PHOTOS_PER_CARD && usedKinds.add(title)) {
                fallback.add(
                    buildCard(kind, title, hits, coldStart = true, reason = "冷启动降级：相册尚无足够历史照片命中往年/上月主题")
                )
            }
        }
        return fallback
    }

    /** 闰年安全的年中日序：以闰年 2000 为参照，2/29 自有槽位，其余日期永不串位。 */
    internal fun dayOfLeapYear(date: LocalDate): Int =
        LocalDate.of(2000, date.monthValue, date.dayOfMonth).dayOfYear

    /** 366 天环面上的最短距离。 */
    internal fun circularDayDistance(a: Int, b: Int): Long {
        val diff = kotlin.math.abs(a - b).toLong()
        return minOf(diff, 366L - diff)
    }

    /** 2/29 归一化：非闰年视为 2/28 计算周年，避免 between 抛异常或错位。 */
    internal fun normalizeFeb29(date: LocalDate): LocalDate =
        if (date.monthValue == 2 && date.dayOfMonth == 29) LocalDate.of(date.year, 2, 28) else date
}

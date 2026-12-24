package com.swc.memoryanchor.core

import com.swc.memoryanchor.contract.PhotoAnnotation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ThemeCardRecommenderTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    private fun epochMs(date: LocalDate): Long =
        date.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

    private fun annotation(
        foods: List<String> = emptyList(),
        representativeScore: Double = 0.5
    ) = PhotoAnnotation(
        moodTone = "平静", aestheticScore = 0.5, representativeScore = representativeScore,
        caption = "画面", foods = foods
    )

    private fun photo(
        id: String, date: LocalDate?, city: String? = null,
        away: Boolean = false, ann: PhotoAnnotation? = null
    ) = ThemeCandidatePhoto(id, date?.let { epochMs(it) }, city, away, ann)

    // ── §6.5-7：2/29 闰日推荐 ──

    @Test
    fun `leap day feb 29 photos match on this day in leap year`() {
        // 2020-02-29 拍摄两张 → 2024-02-29（均为闰年）应命中往年今日
        val photos = listOf(
            photo("l1", LocalDate.of(2020, 2, 29)),
            photo("l2", LocalDate.of(2020, 2, 29))
        )
        val cards = ThemeCardRecommender.recommend(photos, epochMs(LocalDate.of(2024, 2, 29)), null, zone)
        val card = cards.firstOrNull { it.kind == ThemeKind.ON_THIS_DAY }
        assertTrue(card != null)
        assertFalse(card!!.isColdStartFallback)
        assertTrue(card.actualTimeSpanLabel.contains("2020"))
    }

    @Test
    fun `feb 29 photo matches in non leap year within window without crashing`() {
        // 2020-02-29 照片在 2023-02-28/03-01 被查看 —— 环面窗口 ±3 天内命中，且不抛日期异常
        val photos = listOf(
            photo("l1", LocalDate.of(2020, 2, 29)),
            photo("l2", LocalDate.of(2020, 2, 29))
        )
        val cards = ThemeCardRecommender.recommend(photos, epochMs(LocalDate.of(2023, 2, 28)), null, zone)
        assertTrue(cards.any { it.kind == ThemeKind.ON_THIS_DAY })
    }

    @Test
    fun `same day same year does not match on this day`() {
        // 跨年必须 ≥1 年：今年拍的照片不算往年今日
        val photos = listOf(
            photo("t1", LocalDate.of(2026, 6, 10)),
            photo("t2", LocalDate.of(2026, 6, 10))
        )
        val cards = ThemeCardRecommender.recommend(photos, epochMs(LocalDate.of(2026, 6, 10)), null, zone)
        assertTrue(cards.none { it.kind == ThemeKind.ON_THIS_DAY })
    }

    // ── 优先级与冷启动 ──

    @Test
    fun `on this day takes priority over travel theme`() {
        val past = LocalDate.of(2020, 5, 1)
        val photos = listOf(
            photo("p1", past, away = true),
            photo("p2", past, away = true)
        )
        val cards = ThemeCardRecommender.recommend(photos, epochMs(LocalDate.of(2024, 5, 1)), null, zone)
        assertEquals(ThemeKind.ON_THIS_DAY, cards.first().kind)
    }

    @Test
    fun `fewer than two hits skips theme and falls back to cold start`() {
        // 只有 1 张往年今日照片 —— 不足 2 张跳过；其余主题也不足 → 冷启动首批高光
        val photos = listOf(
            photo("solo", LocalDate.of(2020, 5, 1), ann = annotation(representativeScore = 0.9)),
            photo("other", LocalDate.of(2024, 5, 1), ann = annotation(representativeScore = 0.8))
        )
        val cards = ThemeCardRecommender.recommend(photos, epochMs(LocalDate.of(2024, 5, 1)), null, zone)
        assertTrue(cards.none { it.kind == ThemeKind.ON_THIS_DAY && !it.isColdStartFallback })
        assertTrue(cards.all { it.isColdStartFallback })
    }

    @Test
    fun `cold start fallback honestly labels real span and reason`() {
        // 两张既非异地、也无美食、不在近 7 天/往年窗口内的旧照片 —— 优先级主题全部落空
        val photos = listOf(
            photo("f1", LocalDate.of(2025, 3, 5), ann = annotation(representativeScore = 0.9)),
            photo("f2", LocalDate.of(2025, 4, 6), ann = annotation(representativeScore = 0.8))
        )
        val cards = ThemeCardRecommender.recommend(photos, epochMs(LocalDate.of(2026, 12, 12)), null, zone)
        assertTrue(cards.isNotEmpty())
        for (card in cards) {
            assertTrue(card.isColdStartFallback)
            assertTrue(card.generationReason.contains("冷启动"))
            assertFalse(card.actualTimeSpanLabel.contains("去年") || card.actualTimeSpanLabel.contains("上月"))
        }
    }

    @Test
    fun `empty library produces no cards`() {
        val cards = ThemeCardRecommender.recommend(emptyList(), epochMs(LocalDate.of(2026, 12, 12)), null, zone)
        assertTrue(cards.isEmpty())
    }

    @Test
    fun `last month here requires home city reference`() {
        val taken = LocalDate.of(2026, 11, 10)
        val photos = listOf(
            photo("m1", taken, city = "北京市"),
            photo("m2", taken, city = "北京市")
        )
        // 无常驻城市参照 → 该主题整体跳过（可能降级冷启动，但绝不伪造“上月此处”）
        val noRef = ThemeCardRecommender.recommend(photos, epochMs(LocalDate.of(2026, 12, 5)), null, zone)
        assertTrue(noRef.none { it.kind == ThemeKind.LAST_MONTH_HERE && !it.isColdStartFallback })
        // 有参照且 25–35 天窗口 → 命中
        val withRef = ThemeCardRecommender.recommend(photos, epochMs(LocalDate.of(2026, 12, 5)), "北京市", zone)
        assertTrue(withRef.any { it.kind == ThemeKind.LAST_MONTH_HERE })
    }

    @Test
    fun `undated photo groups get honest undated span label`() {
        val photos = listOf(
            photo("u1", null, ann = annotation(foods = listOf("麻花"))),
            photo("u2", null, ann = annotation(foods = listOf("麻花")))
        )
        val cards = ThemeCardRecommender.recommend(photos, epochMs(LocalDate.of(2026, 12, 12)), null, zone)
        assertTrue(cards.isNotEmpty())
        assertEquals("未定日期", cards.first().actualTimeSpanLabel)
    }
}

package com.swc.memoryanchor.contract

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PackageCodecTest {

    private fun samplePackage(): MemoryAnchorPackage = MemoryAnchorPackage(
        anchorId = "anchor-1",
        revision = 7L,
        type = AnchorPackageType.EVENT_RECAP,
        dataOrigin = DataOriginTag.REAL_ALBUM,
        title = "天津之行",
        summary = "三天两夜",
        coverPhotoId = "p1",
        startEpochMs = 1734000000000L,
        endEpochMs = 1734200000000L,
        trail = listOf(
            TrailStop(
                stopId = "s1", sequenceNumber = 1, label = "天津之眼",
                pointWgs84 = GeoPoint(39.1556, 117.1799), photoIds = listOf("p1"),
                firstVisitedEpochMs = 1734000000000L
            )
        ),
        photos = listOf(
            AnchorPhoto(
                photoId = "p1", uri = "file:///p1.jpg",
                takenAtEpochMs = 1734000000000L, zoneId = "Asia/Shanghai",
                timeSource = TimeSource.EXIF_ORIGINAL,
                pointWgs84 = GeoPoint(39.1556, 117.1799),
                location = ResolvedLocation(city = "天津市", poiName = "天津之眼", source = LocationSource.EXIF_GPS),
                peopleNotes = listOf("家人"),
                annotation = PhotoAnnotation(
                    landmarks = listOf("天津之眼"), foods = listOf("煎饼果子"),
                    peopleClues = listOf("合影"), activities = listOf("游船"),
                    moodTone = "温暖", aestheticScore = 0.82, representativeScore = 0.9,
                    caption = "夜幕下的摩天轮"
                ),
                selectedReason = "高代表性"
            )
        ),
        chapters = listOf(
            RecapChapter(
                chapterId = "c1", localDay = "2024-12-12", daySlot = DaySlot.EVENING,
                heading = "夜幕摩天轮", photoIds = listOf("p1"), prose = "海河之上，灯火渐明。",
                poeticQuote = "人间烟火气",
                insights = listOf(
                    PlaceInsight(
                        insightId = "i1", entityName = "天津之眼",
                        entityType = KnowledgeEntityType.LANDMARK, briefText = "建在桥上的摩天轮。",
                        poeticLine = "轮转光影",
                        sources = listOf(Evidence("https://example.com", "百科", 1734000000000L)),
                        verificationLevel = KnowledgeVerificationLevel.VERIFIED_REFERENCE
                    )
                )
            )
        ),
        userEdits = listOf(UserRevision("section:2024-12-12:EVENING", "heading", "我的夜晚"))
    )

    @Test
    fun `JSON round trip preserves all fields`() {
        val pkg = samplePackage()
        val decoded = PackageCodec.decodePackage(PackageCodec.encodePackage(pkg))
        assertEquals(pkg, decoded)
    }

    @Test
    fun `unknown fields in JSON are ignored for backward compatibility`() {
        val original = Json.parseToJsonElement(PackageCodec.encodePackage(samplePackage())).jsonObject
        val mutated = kotlinx.serialization.json.buildJsonObject {
            original.forEach { (k, v) -> put(k, v) }
            put("brandNewFutureField", kotlinx.serialization.json.JsonPrimitive("future-value"))
        }
        val decoded = PackageCodec.decodePackage(mutated.toString())
        assertEquals(samplePackage().title, decoded.title)
        assertEquals(samplePackage().chapters.size, decoded.chapters.size)
    }

    @Test
    fun `incompatible schema major version is rejected`() {
        val original = Json.parseToJsonElement(PackageCodec.encodePackage(samplePackage())).jsonObject
        val mutated = kotlinx.serialization.json.buildJsonObject {
            original.forEach { (k, v) ->
                if (k == "schemaVersion") put(k, kotlinx.serialization.json.JsonPrimitive(99)) else put(k, v)
            }
        }
        var thrown: IncompatibleSchemaVersionException? = null
        try {
            PackageCodec.decodePackage(mutated.toString())
        } catch (e: IncompatibleSchemaVersionException) {
            thrown = e
        }
        assertEquals(99, thrown?.encountered)
    }

    @Test
    fun `missing optional fields decode with defaults`() {
        // 最小 JSON：仅必填字段，可选字段缺席 —— 向后兼容方向
        val minimal = """
        {
          "anchorId": "a", "revision": 1, "type": "THEME_CARD",
          "dataOrigin": "REAL_ALBUM", "title": "t"
        }
        """.trimIndent()
        val decoded = PackageCodec.decodePackage(minimal)
        assertEquals(1, decoded.schemaVersion)
        assertEquals(RecapPerspective.COMPREHENSIVE, decoded.perspective)
        assertNull(decoded.summary)
    }

    @Test
    fun `encoded json contains schemaVersion`() {
        val root = Json.parseToJsonElement(PackageCodec.encodePackage(samplePackage())).jsonObject
        assertEquals(1, root.getValue("schemaVersion").jsonPrimitive.content.toInt())
    }
}

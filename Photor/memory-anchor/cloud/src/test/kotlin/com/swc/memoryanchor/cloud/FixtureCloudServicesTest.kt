package com.swc.memoryanchor.cloud

import com.swc.memoryanchor.contract.GeoPoint
import com.swc.memoryanchor.contract.KnowledgeEntityType
import com.swc.memoryanchor.contract.KnowledgeVerificationLevel
import com.swc.memoryanchor.contract.RecapPerspective
import com.swc.memoryanchor.contract.RecapStyle
import com.swc.memoryanchor.core.UserProfileSnapshot
import com.swc.memoryanchor.core.VisionInput
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FixtureCloudServicesTest {

    @Test
    fun `fixture annotation is deterministic for same input`() = runBlocking {
        val input = VisionInput("key-1", byteArrayOf(1, 2, 3), 1734000000000L, "天津市")
        val first = FixtureCloudServices.FixturePhotoUnderstanding.annotateBatch(listOf(input)).getOrThrow()
        val second = FixtureCloudServices.FixturePhotoUnderstanding.annotateBatch(listOf(input)).getOrThrow()
        assertEquals(first, second)
    }

    @Test
    fun `fixture annotation covers landmark food people activity mood fields`() = runBlocking {
        val input = VisionInput("key-2", byteArrayOf(9), null, null)
        val annotation = FixtureCloudServices.FixturePhotoUnderstanding
            .annotateBatch(listOf(input)).getOrThrow().getValue("key-2")
        assertTrue(annotation.landmarks.isNotEmpty())
        assertTrue(annotation.foods.isNotEmpty())
        assertTrue(annotation.peopleClues.isNotEmpty())
        assertTrue(annotation.activities.isNotEmpty())
        assertTrue(annotation.moodTone.isNotEmpty())
        assertTrue(annotation.caption.isNotEmpty())
    }

    @Test
    fun `fixture enrich returns verified insight with chinese flavor`() = runBlocking {
        val insights = FixtureCloudServices.FixturePlaceKnowledge
            .enrich("k1", "天津之眼", KnowledgeEntityType.LANDMARK, "天津市", RecapStyle.POETIC).getOrThrow()
        assertEquals(1, insights.size)
        assertEquals(KnowledgeVerificationLevel.VERIFIED_REFERENCE, insights[0].verificationLevel)
        assertTrue(insights[0].briefText.contains("天津之眼"))
        assertTrue(insights[0].sources.isNotEmpty())
        // 同 key 确定性
        val again = FixtureCloudServices.FixturePlaceKnowledge
            .enrich("k1", "天津之眼", KnowledgeEntityType.LANDMARK, "天津市", RecapStyle.POETIC).getOrThrow()
        assertEquals(insights, again)
    }

    @Test
    fun `fixture reverse geocoding is deterministic and rejects invalid points`() = runBlocking {
        val svc = FixtureCloudServices.FixtureReverseGeocoding
        val tianjin = svc.resolve(GeoPoint(39.1556, 117.1799)).getOrThrow()
        assertNotNull(tianjin)
        assertEquals(tianjin, svc.resolve(GeoPoint(39.1556, 117.1799)).getOrThrow())
        // (0,0) 非法坐标不入业务
        assertNull(svc.resolve(GeoPoint(0.0, 0.0)).getOrThrow())
    }

    @Test
    fun `fixture composer builds chapters with chinese prose`() = runBlocking {
        val inputs = listOf(
            com.swc.memoryanchor.core.RecapComposeInput(
                photoId = "p1", takenAtEpochMs = 1733990000000L,
                place = com.swc.memoryanchor.contract.ResolvedLocation(city = "天津市"),
                annotation = null
            ),
            com.swc.memoryanchor.core.RecapComposeInput(
                photoId = "p2", takenAtEpochMs = 1734000000000L,
                place = com.swc.memoryanchor.contract.ResolvedLocation(city = "天津市"),
                annotation = null
            )
        )
        val draft = FixtureCloudServices.FixtureRecapComposer
            .compose("k", inputs, UserProfileSnapshot(), RecapPerspective.COMPREHENSIVE).getOrThrow()
        assertTrue(draft.title.contains("天津"))
        assertTrue(draft.chapters.isNotEmpty())
    }

    @Test
    fun `factory fixture mode returns fixture implementations`() {
        val services = CloudServiceFactory.create(CloudAiConfig("http://localhost:1"), demoFixtureMode = true)
        assertTrue(services.photoUnderstanding === FixtureCloudServices.FixturePhotoUnderstanding)
    }
}

package photography.advisor.internal

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import photography.advisor.model.SceneType

class AssetConsistencyTest {

    @Test
    fun `rubric covers all six scenes and constraints within compact length`() = runTest {
        val bundle = ClasspathSkillAssetLoader().load()
        val rubric = bundle.rubricMarkdown

        assertTrue("Rubric too short (${rubric.length})", rubric.length in 1800..2800)
        for (scene in SceneType.entries) {
            assertTrue("Rubric missing scene ${scene.name}", rubric.contains(scene.name))
        }
        assertTrue(rubric.contains("严禁对人物外貌"))
        assertTrue(rubric.contains("不得机械判定为“欠曝”"))
        assertTrue(rubric.contains("空数组"))
        assertTrue(rubric.contains("RESHOOT"))
        assertTrue(rubric.contains("POST_EDIT"))
        assertTrue(rubric.contains("BOTH"))
        assertTrue(rubric.contains("suggestedValue"))
        assertTrue(rubric.contains("filter_catalog"))
    }

    @Test
    fun `filter catalog contains 8 unique mutually exclusive filters matching contract`() = runTest {
        val bundle = ClasspathSkillAssetLoader().load()
        val catalog = bundle.filterCatalog

        assertEquals(8, catalog.size)
        val expectedIds = setOf(
            "NATURAL_CLEAN",
            "SOFT_PORTRAIT",
            "WARM_FILM",
            "COOL_CINEMA",
            "LANDSCAPE_VIVID",
            "FOOD_WARM_FRESH",
            "NIGHT_NEON_BALANCE",
            "MINIMAL_BW"
        )
        assertEquals(expectedIds, catalog.map { it.filterId }.toSet())
        assertTrue(catalog.all {
            it.displayName.isNotBlank() &&
                it.suitableScenes.isNotEmpty() &&
                it.styleSummary.isNotBlank() &&
                it.bestFor.isNotBlank() &&
                it.avoidWhen.isNotBlank()
        })
    }

    @Test
    fun `offline demo presets cover all 6 scenes with whitelisted filters and null suggestedValue`() = runTest {
        val bundle = ClasspathSkillAssetLoader().load()
        val allowedIds = bundle.filterCatalog.map { it.filterId }.toSet()

        assertEquals(SceneType.entries.toSet(), bundle.offlineDemoPresets.keys)
        for ((scene, preset) in bundle.offlineDemoPresets) {
            assertEquals(scene, preset.sceneType)
            assertTrue(preset.summary.isNotBlank())
            assertTrue(preset.recommendedFilters.isNotEmpty())
            assertTrue(preset.recommendedFilters.all { it.filterId in allowedIds })
            preset.editingAdjustments.forEach { adj ->
                assertNull(adj.suggestedValue)
            }
        }
    }
}

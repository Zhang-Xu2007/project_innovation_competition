package photography.advisor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import photography.advisor.api.AdvisorHostBridge
import photography.advisor.api.PhotographyAdvisorFactory
import photography.advisor.image.AndroidImagePreprocessor
import photography.advisor.internal.AndroidSkillAssetLoader
import photography.advisor.llm.VisionLlmConfig
import photography.advisor.model.AnalysisRequest
import photography.advisor.model.AnalysisSource
import photography.advisor.model.PhotoAnalysisOutcome
import photography.advisor.model.SceneType

@RunWith(AndroidJUnit4::class)
class AndroidRuntimeSmokeTest {

    @Test
    fun assetLoaderPreprocessorAndOfflineDemoWorkOnAndroidContext() = runTest {
        val context = InstrumentationRegistry.getInstrumentation().targetContext

        val skills = AndroidSkillAssetLoader(context).load()
        assertTrue(skills.rubricMarkdown.isNotBlank())
        assertEquals(8, skills.filterCatalog.size)
        assertEquals(SceneType.entries.size, skills.offlineDemoPresets.size)

        val tempFile = File.createTempFile("advisor_smoke_", ".jpg", context.cacheDir)
        try {
            val bmp = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888)
            try {
                Canvas(bmp).drawColor(Color.rgb(220, 150, 90))
                tempFile.outputStream().use { out ->
                    assertTrue(bmp.compress(Bitmap.CompressFormat.JPEG, 90, out))
                }
            } finally {
                bmp.recycle()
            }

            val preprocessed = AndroidImagePreprocessor(context)
                .preprocess(Uri.fromFile(tempFile).toString())
            assertEquals(1024, preprocessed.uploadPayload.width)
            assertEquals(768, preprocessed.uploadPayload.height)
            assertEquals(320, preprocessed.metricsBuffer.width)
            assertEquals(240, preprocessed.metricsBuffer.height)

            val advisor = PhotographyAdvisorFactory.create(
                context = context,
                hostBridge = AdvisorHostBridge.offlineDemo(),
                llmConfig = VisionLlmConfig(
                    baseUrl = "https://offline.invalid/v1",
                    apiKey = "unused-offline",
                    model = "unused-offline"
                )
            )
            val outcome = advisor.analyze(
                AnalysisRequest(imageUri = Uri.fromFile(tempFile).toString())
            )
            assertTrue(outcome is PhotoAnalysisOutcome.Success)
            val result = (outcome as PhotoAnalysisOutcome.Success).result
            assertEquals(AnalysisSource.OFFLINE_DEMO, result.source)
            assertTrue(result.objectiveMetrics.redBlueRatio > 1.4f)
            assertTrue(result.recommendedFilters.all { rec ->
                skills.filterCatalog.any { it.filterId == rec.filterId }
            })
        } finally {
            tempFile.delete()
        }
    }
}

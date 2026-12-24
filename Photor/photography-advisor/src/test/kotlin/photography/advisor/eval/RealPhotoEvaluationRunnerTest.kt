package photography.advisor.eval

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import photography.advisor.api.EncodedImagePayload
import photography.advisor.image.PixelBuffer
import photography.advisor.image.PreprocessConfig
import photography.advisor.image.PreprocessedImage
import photography.advisor.internal.ClasspathSkillAssetLoader
import photography.advisor.internal.PromptAssemblyMode
import photography.advisor.internal.PromptBuilder
import photography.advisor.llm.AnalysisJsonCodec
import photography.advisor.llm.OpenAiCompatibleClient
import photography.advisor.llm.VisionLlmConfig
import photography.advisor.llm.VisionLlmRequest
import photography.advisor.metrics.ImageMetricsCalculator
import photography.advisor.model.AnalysisRequest
import photography.advisor.model.AnalysisSource
import photography.advisor.model.ObjectiveMetrics
import photography.advisor.model.PhotoAnalysisResult
import photography.advisor.model.SceneType

/**
 * Pure-JVM real-photo evaluation and ablation runner.
 *
 * `runRealPhotoEvaluation` is automatically skipped during normal unit test runs via JUnit
 * `Assume.assumeTrue(...)` unless `ADVISOR_API_BASE_URL`, `ADVISOR_API_KEY`, `ADVISOR_MODEL_ID`,
 * and `ADVISOR_TEST_IMAGE_DIR` environment variables are provided.
 */
class RealPhotoEvaluationRunnerTest {

    @Test
    fun `jvm preprocessor and markdown report formatter sanitize secrets`() = runTest {
        val tempImg = File.createTempFile("advisor_eval_sample_", ".jpg")
        try {
            val warmRgb = (0xFF shl 24) or (210 shl 16) or (140 shl 8) or 80
            JvmImagePreprocessor.writeSolidRgbJpeg(tempImg, width = 1600, height = 1200, argb = warmRgb)

            val preprocessed = JvmImagePreprocessor.preprocessFile(tempImg)
            assertEquals(1024, preprocessed.uploadPayload.width)
            assertEquals(768, preprocessed.uploadPayload.height)
            assertEquals(320, preprocessed.metricsBuffer.width)
            assertEquals(240, preprocessed.metricsBuffer.height)

            val metrics = ImageMetricsCalculator().calculate(preprocessed.metricsBuffer)
            assertTrue(metrics.redBlueRatio > 1.5f)

            val fakeApiKey = "sk-secret-eval-key-999999"
            val entry = EvaluationEntry(
                fileName = tempImg.name,
                mode = PromptAssemblyMode.FULL,
                metrics = metrics,
                latencyMs = 420L,
                success = true,
                result = PhotoAnalysisResult(
                    sceneType = SceneType.FOOD,
                    summary = "Warm tone sample with token $fakeApiKey and data:image/jpeg;base64,AAAA",
                    strengths = listOf("Good warmth"),
                    issues = emptyList(),
                    shootingSuggestions = listOf("Try 45 degree angle"),
                    editingAdjustments = emptyList(),
                    recommendedFilters = emptyList(),
                    objectiveMetrics = metrics,
                    source = AnalysisSource.CLOUD_LLM
                )
            )
            val markdown = EvaluationReportFormatter.formatMarkdown(
                modelId = "demo-model",
                evalMode = "FULL",
                entries = listOf(entry),
                secretsToRedact = listOf(fakeApiKey)
            )
            assertFalse(markdown.contains(fakeApiKey))
            assertFalse(markdown.contains("data:image/jpeg;base64,AAAA"))
            assertTrue(markdown.contains("[REDACTED]"))
            assertTrue(markdown.contains("FOOD"))
        } finally {
            tempImg.delete()
        }
    }

    @Test
    fun `runRealPhotoEvaluation`() = runTest {
        val baseUrl = System.getenv("ADVISOR_API_BASE_URL")?.trim().orEmpty()
        val apiKey = System.getenv("ADVISOR_API_KEY")?.trim().orEmpty()
        val modelId = System.getenv("ADVISOR_MODEL_ID")?.trim().orEmpty()
        val imageDirPath = System.getenv("ADVISOR_TEST_IMAGE_DIR")?.trim().orEmpty()

        assumeTrue(
            "Skipping real-photo evaluation: set ADVISOR_API_BASE_URL, ADVISOR_API_KEY, ADVISOR_MODEL_ID, and ADVISOR_TEST_IMAGE_DIR.",
            baseUrl.isNotEmpty() && apiKey.isNotEmpty() && modelId.isNotEmpty() && imageDirPath.isNotEmpty()
        )

        val imageDir = File(imageDirPath)
        require(imageDir.isDirectory) { "ADVISOR_TEST_IMAGE_DIR is not a directory: $imageDirPath" }

        val imageFiles = imageDir.listFiles { file ->
            file.isFile && file.extension.lowercase(Locale.ROOT) in setOf("jpg", "jpeg", "png")
        }?.sortedBy { it.name }.orEmpty()
        require(imageFiles.isNotEmpty()) { "No .jpg/.jpeg/.png files found in $imageDirPath" }

        val evalModeRaw = System.getenv("ADVISOR_EVAL_MODE")?.trim()?.uppercase(Locale.ROOT).orEmpty()
        val modes = if (evalModeRaw == "ABLATION") {
            listOf(PromptAssemblyMode.BASELINE, PromptAssemblyMode.SKILL_ONLY, PromptAssemblyMode.FULL)
        } else {
            listOf(PromptAssemblyMode.FULL)
        }
        val stylePreference = System.getenv("ADVISOR_STYLE_PREFERENCE")?.trim()?.takeIf { it.isNotEmpty() }

        val skills = ClasspathSkillAssetLoader().load()
        val metricsCalculator = ImageMetricsCalculator()
        val promptBuilder = PromptBuilder()
        val client = OpenAiCompatibleClient(
            VisionLlmConfig(
                baseUrl = baseUrl,
                apiKey = apiKey,
                model = modelId
            )
        )

        val entries = mutableListOf<EvaluationEntry>()
        for (file in imageFiles) {
            val preprocessed = JvmImagePreprocessor.preprocessFile(file)
            val metrics = metricsCalculator.calculate(preprocessed.metricsBuffer)

            for (mode in modes) {
                val request = AnalysisRequest(
                    imageUri = file.toURI().toString(),
                    stylePreference = stylePreference,
                    localeTag = "zh-CN"
                )
                val builtPrompt = promptBuilder.build(request, metrics, skills, mode = mode)
                val startNs = System.nanoTime()
                var parsedResult: PhotoAnalysisResult? = null
                var errorMessage: String? = null
                try {
                    val llmResponse = client.analyzeImage(
                        VisionLlmRequest(
                            systemPrompt = builtPrompt.systemPrompt,
                            userPrompt = builtPrompt.userPrompt,
                            imagePayload = preprocessed.uploadPayload
                        )
                    )
                    parsedResult = AnalysisJsonCodec.parseAndValidateAnalysisResult(
                        rawModelContent = llmResponse.rawContent,
                        objectiveMetrics = metrics,
                        allowedFilters = skills.filterCatalog,
                        source = AnalysisSource.CLOUD_LLM
                    )
                } catch (e: Exception) {
                    errorMessage = e.message ?: e::class.java.simpleName
                }
                val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
                entries.add(
                    EvaluationEntry(
                        fileName = file.name,
                        mode = mode,
                        metrics = metrics,
                        latencyMs = latencyMs,
                        success = parsedResult != null,
                        result = parsedResult,
                        errorMessage = errorMessage
                    )
                )
            }
        }

        val reportPath = System.getenv("ADVISOR_EVAL_REPORT_PATH")?.trim()?.takeIf { it.isNotEmpty() }
            ?: "build/reports/advisor-eval/evaluation-report.md"
        val reportFile = File(reportPath)
        reportFile.parentFile?.mkdirs()
        val markdown = EvaluationReportFormatter.formatMarkdown(
            modelId = modelId,
            evalMode = if (evalModeRaw == "ABLATION") "ABLATION" else "FULL",
            entries = entries,
            secretsToRedact = listOf(apiKey)
        )
        reportFile.writeText(markdown, Charsets.UTF_8)
        val successCount = entries.count { it.success }
        println("Evaluation summary: $successCount / ${entries.size} succeeded")
        println("Saved sanitized evaluation report to: ${reportFile.absolutePath}")
        assertTrue(
            "Expected at least 1 successful evaluation run, got 0 / ${entries.size}",
            successCount > 0
        )
    }

    data class EvaluationEntry(
        val fileName: String,
        val mode: PromptAssemblyMode,
        val metrics: ObjectiveMetrics,
        val latencyMs: Long,
        val success: Boolean,
        val result: PhotoAnalysisResult? = null,
        val errorMessage: String? = null
    )

    /**
     * Pure-JVM image decoder/scaler backed by standard JDK `javax.imageio` & `java.awt.image`
     * via reflection so unit tests compile cleanly against `android.jar` without extra dependencies.
     */
    object JvmImagePreprocessor {
        private const val TYPE_INT_RGB = 1

        private val imageIoClass by lazy { Class.forName("javax.imageio.ImageIO") }
        private val bufferedImageClass by lazy { Class.forName("java.awt.image.BufferedImage") }
        private val renderedImageClass by lazy { Class.forName("java.awt.image.RenderedImage") }
        private val imageClass by lazy { Class.forName("java.awt.Image") }
        private val graphicsClass by lazy { Class.forName("java.awt.Graphics") }
        private val graphics2dClass by lazy { Class.forName("java.awt.Graphics2D") }
        private val observerClass by lazy { Class.forName("java.awt.image.ImageObserver") }
        private val renderingHintsClass by lazy { Class.forName("java.awt.RenderingHints") }
        private val renderingHintKeyClass by lazy { Class.forName("java.awt.RenderingHints\$Key") }

        fun writeSolidRgbJpeg(file: File, width: Int, height: Int, argb: Int) {
            val img = newBufferedImage(width, height)
            val pixels = IntArray(width * height) { argb }
            bufferedImageClass.getMethod(
                "setRGB",
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                IntArray::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType
            ).invoke(img, 0, 0, width, height, pixels, 0, width)
            file.outputStream().use { out ->
                val writeMethod = imageIoClass.getMethod(
                    "write",
                    renderedImageClass,
                    String::class.java,
                    OutputStream::class.java
                )
                val ok = writeMethod.invoke(null, img, "jpg", out) as Boolean
                check(ok) { "ImageIO failed writing JPEG to ${file.name}" }
            }
        }

        fun preprocessFile(
            file: File,
            config: PreprocessConfig = PreprocessConfig()
        ): PreprocessedImage {
            val readMethod = imageIoClass.getMethod("read", File::class.java)
            val source = readMethod.invoke(null, file)
                ?: throw IllegalArgumentException("Unable to decode image file: ${file.name}")

            val srcW = getWidth(source)
            val srcH = getHeight(source)
            val uploadScaled = scaleToMaxLongEdge(source, srcW, srcH, config.uploadMaxLongEdge)
            val uploadW = getWidth(uploadScaled)
            val uploadH = getHeight(uploadScaled)

            val jpegBytes = ByteArrayOutputStream().use { out ->
                val rgbUpload = toRgbBufferedImage(uploadScaled, uploadW, uploadH)
                val writeMethod = imageIoClass.getMethod(
                    "write",
                    renderedImageClass,
                    String::class.java,
                    OutputStream::class.java
                )
                val written = writeMethod.invoke(null, rgbUpload, "jpg", out) as Boolean
                check(written) { "ImageIO failed to encode JPEG for ${file.name}" }
                out.toByteArray()
            }

            val metricsScaled = scaleToMaxLongEdge(uploadScaled, uploadW, uploadH, config.metricsMaxLongEdge)
            val mW = getWidth(metricsScaled)
            val mH = getHeight(metricsScaled)
            val pixels = bufferedImageClass.getMethod(
                "getRGB",
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                IntArray::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType
            ).invoke(metricsScaled, 0, 0, mW, mH, null, 0, mW) as IntArray

            return PreprocessedImage(
                originalWidth = srcW,
                originalHeight = srcH,
                metricsBuffer = PixelBuffer(mW, mH, pixels),
                uploadPayload = EncodedImagePayload(
                    jpegBytes = jpegBytes,
                    width = uploadW,
                    height = uploadH,
                    mimeType = "image/jpeg"
                )
            )
        }

        private fun newBufferedImage(w: Int, h: Int): Any =
            bufferedImageClass.getConstructor(
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType
            ).newInstance(w, h, TYPE_INT_RGB)

        private fun getWidth(img: Any): Int =
            bufferedImageClass.getMethod("getWidth").invoke(img) as Int

        private fun getHeight(img: Any): Int =
            bufferedImageClass.getMethod("getHeight").invoke(img) as Int

        private fun scaleToMaxLongEdge(src: Any, width: Int, height: Int, maxLongEdge: Int): Any {
            val longEdge = max(width, height)
            if (longEdge <= maxLongEdge) return src
            val scale = maxLongEdge.toFloat() / longEdge.toFloat()
            val targetW = (width * scale).roundToInt().coerceAtLeast(1)
            val targetH = (height * scale).roundToInt().coerceAtLeast(1)
            val dest = newBufferedImage(targetW, targetH)
            val g = bufferedImageClass.getMethod("createGraphics").invoke(dest)
            try {
                val key = renderingHintsClass.getField("KEY_INTERPOLATION").get(null)
                val value = renderingHintsClass.getField("VALUE_INTERPOLATION_BILINEAR").get(null)
                graphics2dClass.getMethod("setRenderingHint", renderingHintKeyClass, Any::class.java)
                    .invoke(g, key, value)
                graphicsClass.getMethod(
                    "drawImage",
                    imageClass,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    observerClass
                ).invoke(g, src, 0, 0, targetW, targetH, null)
            } finally {
                graphicsClass.getMethod("dispose").invoke(g)
            }
            return dest
        }

        private fun toRgbBufferedImage(src: Any, width: Int, height: Int): Any {
            val currentType = bufferedImageClass.getMethod("getType").invoke(src) as Int
            if (currentType == TYPE_INT_RGB) return src
            val rgb = newBufferedImage(width, height)
            val g = bufferedImageClass.getMethod("createGraphics").invoke(rgb)
            try {
                graphicsClass.getMethod(
                    "drawImage",
                    imageClass,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType,
                    observerClass
                ).invoke(g, src, 0, 0, null)
            } finally {
                graphicsClass.getMethod("dispose").invoke(g)
            }
            return rgb
        }
    }

    object EvaluationReportFormatter {
        private val BASE64_DATA_URL_REGEX = Regex("data:image/[^;\\s]+;base64,[A-Za-z0-9+/=]+")

        fun formatMarkdown(
            modelId: String,
            evalMode: String,
            entries: List<EvaluationEntry>,
            secretsToRedact: List<String> = emptyList()
        ): String {
            val sb = StringBuilder()
            sb.appendLine("# AI Photography Advisor 实拍评测报告")
            sb.appendLine()
            sb.appendLine("- **Model**: `$modelId`")
            sb.appendLine("- **Eval Mode**: `$evalMode`")
            sb.appendLine("- **Total Runs**: ${entries.size} (Success: ${entries.count { it.success }})")
            sb.appendLine()

            for (entry in entries) {
                sb.appendLine("## ${entry.fileName} (`${entry.mode.name}`)")
                sb.appendLine("- **状态**: ${if (entry.success) "成功" else "失败"} | **耗时**: ${entry.latencyMs} ms")
                val m = entry.metrics
                sb.appendLine(
                    String.format(
                        Locale.US,
                        "- **6项客观指标**: meanLuminance=%.3f, brightPixelRatio=%.3f, darkPixelRatio=%.3f, luminanceSpread=%.3f, meanSaturation=%.3f, redBlueRatio=%.3f",
                        m.meanLuminance, m.brightPixelRatio, m.darkPixelRatio,
                        m.luminanceSpread, m.meanSaturation, m.redBlueRatio
                    )
                )
                val res = entry.result
                if (res != null) {
                    sb.appendLine("- **识别场景**: `${res.sceneType.name}`")
                    sb.appendLine("- **核心点评**: ${res.summary}")
                    if (res.strengths.isNotEmpty()) {
                        sb.appendLine("- **画面亮点**: ${res.strengths.joinToString("；")}")
                    }
                    if (res.issues.isNotEmpty()) {
                        sb.appendLine("- **诊断问题**:")
                        res.issues.forEach { issue ->
                            sb.appendLine("  - `[${issue.severity}/${issue.actionType}/${issue.category}]` ${issue.title}（依据：${issue.evidence}；建议：${issue.suggestion}）")
                        }
                    } else {
                        sb.appendLine("- **诊断问题**: 无明显技术缺陷")
                    }
                    if (res.editingAdjustments.isNotEmpty()) {
                        sb.appendLine("- **修图建议**:")
                        res.editingAdjustments.forEach { adj ->
                            sb.appendLine("  - `${adj.target}` -> `${adj.direction}`（${adj.reason}）")
                        }
                    }
                    if (res.recommendedFilters.isNotEmpty()) {
                        val filtersText = res.recommendedFilters.joinToString("；") {
                            "`${it.filterId}`(${it.displayName}): ${it.reason}"
                        }
                        sb.appendLine("- **推荐滤镜**: $filtersText")
                    }
                } else {
                    sb.appendLine("- **错误信息**: ${entry.errorMessage ?: "Unknown error"}")
                }
                sb.appendLine()
            }

            var output = BASE64_DATA_URL_REGEX.replace(sb.toString(), "[REDACTED_IMAGE_DATA_URL]")
            for (secret in secretsToRedact) {
                if (secret.isNotBlank()) {
                    output = output.replace(secret, "[REDACTED]")
                }
            }
            return output
        }
    }
}

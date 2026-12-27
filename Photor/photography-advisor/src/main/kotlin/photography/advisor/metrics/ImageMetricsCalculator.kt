package photography.advisor.metrics

import kotlin.math.max
import kotlin.math.min
import photography.advisor.image.PixelBuffer
import photography.advisor.model.ObjectiveMetrics

/**
 * Pure-Kotlin deterministic pixel metrics calculator.
 * Produces 6 neutral descriptive statistics without subjective quality labels.
 */
class ImageMetricsCalculator {

    fun calculate(buffer: PixelBuffer): ObjectiveMetrics {
        val pixels = buffer.argbPixels
        val count = buffer.width * buffer.height

        val histogram = IntArray(256)
        var sumLuminance = 0.0
        var sumSaturation = 0.0
        var sumRed = 0.0
        var sumBlue = 0.0
        var brightPixels = 0
        var darkPixels = 0

        for (i in 0 until count) {
            val argb = pixels[i]
            val r = ((argb ushr 16) and 0xFF) / 255f
            val g = ((argb ushr 8) and 0xFF) / 255f
            val b = (argb and 0xFF) / 255f

            val y = (0.2126f * r + 0.7152f * g + 0.0722f * b).coerceIn(0f, 1f)
            sumLuminance += y
            sumRed += r
            sumBlue += b

            val bin = (y * 255f).toInt().coerceIn(0, 255)
            histogram[bin]++

            if (y >= BRIGHT_PIXEL_THRESHOLD) brightPixels++
            if (y <= DARK_PIXEL_THRESHOLD) darkPixels++

            val cMax = max(r, max(g, b))
            val cMin = min(r, min(g, b))
            val sat = if (cMax > 1e-6f) (cMax - cMin) / cMax else 0f
            sumSaturation += sat
        }

        val meanLuminance = (sumLuminance / count).toFloat().coerceIn(0f, 1f)
        val brightPixelRatio = (brightPixels.toFloat() / count).coerceIn(0f, 1f)
        val darkPixelRatio = (darkPixels.toFloat() / count).coerceIn(0f, 1f)

        val p05 = percentileFromHistogram(histogram, count, 0.05f)
        val p95 = percentileFromHistogram(histogram, count, 0.95f)
        val luminanceSpread = (p95 - p05).coerceIn(0f, 1f)

        val meanSaturation = (sumSaturation / count).toFloat().coerceIn(0f, 1f)
        val meanRed = (sumRed / count).toFloat()
        val meanBlue = (sumBlue / count).toFloat()
        val redBlueRatio = (meanRed + COLOR_RATIO_EPSILON) / (meanBlue + COLOR_RATIO_EPSILON)

        return ObjectiveMetrics(
            meanLuminance = meanLuminance,
            brightPixelRatio = brightPixelRatio,
            darkPixelRatio = darkPixelRatio,
            luminanceSpread = luminanceSpread,
            meanSaturation = meanSaturation,
            redBlueRatio = redBlueRatio
        )
    }

    private fun percentileFromHistogram(histogram: IntArray, total: Int, fraction: Float): Float {
        val target = (total * fraction).toInt().coerceIn(0, total - 1)
        var cumulative = 0
        for (bin in histogram.indices) {
            cumulative += histogram[bin]
            if (cumulative > target) {
                return bin / 255f
            }
        }
        return 1f
    }

    companion object {
        private const val BRIGHT_PIXEL_THRESHOLD = 0.94f
        private const val DARK_PIXEL_THRESHOLD = 0.08f
        private const val COLOR_RATIO_EPSILON = 0.01f
    }
}

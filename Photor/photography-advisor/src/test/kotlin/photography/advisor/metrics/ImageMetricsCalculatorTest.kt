package photography.advisor.metrics

import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import photography.advisor.image.AndroidImagePreprocessor
import photography.advisor.image.ExifTransform
import photography.advisor.image.ImageGeometry
import photography.advisor.image.PixelBuffer
import photography.advisor.image.PreprocessConfig

class ImageMetricsCalculatorTest {

    private val calculator = ImageMetricsCalculator()

    @Test
    fun `dark buffer produces low meanLuminance high darkPixelRatio and neutral redBlueRatio`() {
        val metrics = calculator.calculate(solidBuffer(32, 32, rgb(0, 0, 0)))

        assertEquals(0f, metrics.meanLuminance, 1e-5f)
        assertEquals(0f, metrics.brightPixelRatio, 1e-5f)
        assertEquals(1f, metrics.darkPixelRatio, 1e-5f)
        assertEquals(0f, metrics.luminanceSpread, 1e-5f)
        assertEquals(0f, metrics.meanSaturation, 1e-5f)
        assertEquals(1f, metrics.redBlueRatio, 1e-5f)
    }

    @Test
    fun `bright buffer produces high meanLuminance and high brightPixelRatio`() {
        val metrics = calculator.calculate(solidBuffer(32, 32, rgb(252, 252, 252)))

        assertTrue(metrics.meanLuminance > 0.96f)
        assertEquals(1f, metrics.brightPixelRatio, 1e-5f)
        assertEquals(0f, metrics.darkPixelRatio, 1e-5f)
        assertEquals(0f, metrics.meanSaturation, 1e-5f)
    }

    @Test
    fun `high contrast half black half white yields wide luminanceSpread`() {
        val pixels = IntArray(32 * 32) { idx ->
            if (idx < (32 * 16)) rgb(250, 250, 250) else rgb(10, 10, 10)
        }
        val metrics = calculator.calculate(PixelBuffer(32, 32, pixels))

        assertTrue(metrics.luminanceSpread > 0.85f)
        assertEquals(0.5f, metrics.brightPixelRatio, 0.01f)
        assertEquals(0.5f, metrics.darkPixelRatio, 0.01f)
    }

    @Test
    fun `warm vs cool pixels produce redBlueRatio above and below one`() {
        val warm = calculator.calculate(solidBuffer(16, 16, rgb(230, 140, 60)))
        val cool = calculator.calculate(solidBuffer(16, 16, rgb(60, 140, 230)))

        assertTrue("Expected warm redBlueRatio > 1.5, got ${warm.redBlueRatio}", warm.redBlueRatio > 1.5f)
        assertTrue("Expected cool redBlueRatio < 0.7, got ${cool.redBlueRatio}", cool.redBlueRatio < 0.7f)
        assertTrue(warm.meanSaturation > 0.6f)
        assertTrue(cool.meanSaturation > 0.6f)
    }

    @Test
    fun `tiny 1x1 buffer computes safely without division by zero`() {
        val metrics = calculator.calculate(solidBuffer(1, 1, rgb(120, 140, 160)))
        assertTrue(metrics.meanLuminance in 0f..1f)
        assertEquals(0f, metrics.luminanceSpread, 1e-5f)
        assertTrue(metrics.redBlueRatio in 0.5f..1.0f)
    }

    @Test
    fun `preprocess config defaults and image geometry behave as expected`() {
        val defaultCfg = PreprocessConfig()
        assertEquals(1024, defaultCfg.uploadMaxLongEdge)
        assertEquals(320, defaultCfg.metricsMaxLongEdge)

        assertEquals(1, ImageGeometry.computeInSampleSize(1200, 900, 2048))
        assertEquals(1, ImageGeometry.computeInSampleSize(2048, 1536, 2048))
        assertEquals(2, ImageGeometry.computeInSampleSize(4000, 3000, 2048))
        assertEquals(2, ImageGeometry.computeInSampleSize(4095, 3072, 2048))
        assertEquals(2, ImageGeometry.computeInSampleSize(4096, 3072, 2048))
        assertEquals(4, ImageGeometry.computeInSampleSize(8000, 6000, 2048))
        assertEquals(1024 to 768, ImageGeometry.computeScaledDimensions(4000, 3000, 1024))
        assertEquals(320 to 240, ImageGeometry.computeScaledDimensions(4000, 3000, 320))
    }

    @Test
    fun `all eight exif orientations map to mathematically accurate transforms`() {
        val cases = listOf(
            ExifInterface.ORIENTATION_NORMAL to Triple(false, 0, 2 to 5),
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL to Triple(false, 0, -2 to 5),
            ExifInterface.ORIENTATION_ROTATE_180 to Triple(false, 180, -2 to -5),
            ExifInterface.ORIENTATION_FLIP_VERTICAL to Triple(false, 180, 2 to -5),
            ExifInterface.ORIENTATION_TRANSPOSE to Triple(true, 270, 5 to 2),
            ExifInterface.ORIENTATION_ROTATE_90 to Triple(true, 90, -5 to 2),
            ExifInterface.ORIENTATION_TRANSVERSE to Triple(true, 90, -5 to -2),
            ExifInterface.ORIENTATION_ROTATE_270 to Triple(true, 270, 5 to -2)
        )

        for ((orientation, expected) in cases) {
            val (expectedSwap, expectedDeg, expectedPoint) = expected
            val transform = ExifTransform.fromExifOrientation(orientation)
            assertEquals("swapDimensions for orientation $orientation", expectedSwap, transform.swapDimensions)
            assertEquals("rotationDegrees for orientation $orientation", expectedDeg, transform.rotationDegrees)
            assertEquals(
                "transformPoint for orientation $orientation",
                expectedPoint,
                ImageGeometry.transformPoint(2, 5, transform)
            )
        }
        assertFalse(ExifTransform.fromExifOrientation(ExifInterface.ORIENTATION_FLIP_HORIZONTAL).isIdentity)
    }

    @Test
    fun `readImageBounds succeeds when inJustDecodeBounds returns null and fails on missing stream or invalid bounds`() {
        var streamClosed = false
        val trackedStream = object : ByteArrayInputStream(byteArrayOf(1, 2, 3)) {
            override fun close() {
                streamClosed = true
                super.close()
            }
        }
        // Mimic BitmapFactory.decodeStream(..., inJustDecodeBounds = true) returning null while setting outWidth/outHeight
        val bounds = AndroidImagePreprocessor.readImageBounds(
            openStream = { trackedStream },
            decodeBounds = {
                val decodedBitmap: Any? = null
                assertEquals(null, decodedBitmap)
                4000 to 3000
            }
        )
        assertEquals(4000 to 3000, bounds)
        assertTrue(streamClosed)

        var missingStreamThrew = false
        try {
            AndroidImagePreprocessor.readImageBounds<ByteArrayInputStream>(
                openStream = { null },
                decodeBounds = { 100 to 100 }
            )
        } catch (_: IllegalArgumentException) {
            missingStreamThrew = true
        }
        assertTrue(missingStreamThrew)

        var invalidDimsThrew = false
        try {
            AndroidImagePreprocessor.readImageBounds(
                openStream = { ByteArrayInputStream(byteArrayOf(0)) },
                decodeBounds = { -1 to -1 }
            )
        } catch (_: IllegalArgumentException) {
            invalidDimsThrew = true
        }
        assertTrue(invalidDimsThrew)
    }

    private fun solidBuffer(w: Int, h: Int, color: Int): PixelBuffer =
        PixelBuffer(w, h, IntArray(w * h) { color })

    private fun rgb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
}

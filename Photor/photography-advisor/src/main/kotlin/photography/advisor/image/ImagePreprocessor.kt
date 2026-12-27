package photography.advisor.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import photography.advisor.api.EncodedImagePayload

/**
 * Immutable ARGB_8888 pixel buffer used by pure-Kotlin metric calculation.
 */
data class PixelBuffer(
    val width: Int,
    val height: Int,
    val argbPixels: IntArray
) {
    init {
        require(width > 0 && height > 0) { "PixelBuffer dimensions must be positive: ${width}x$height" }
        require(argbPixels.size == width * height) {
            "Pixel array length ${argbPixels.size} does not match ${width}x$height"
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PixelBuffer) return false
        return width == other.width &&
            height == other.height &&
            argbPixels.contentEquals(other.argbPixels)
    }

    override fun hashCode(): Int {
        var result = width
        result = 31 * result + height
        result = 31 * result + argbPixels.contentHashCode()
        return result
    }
}

data class PreprocessedImage(
    val originalWidth: Int,
    val originalHeight: Int,
    val metricsBuffer: PixelBuffer,
    val uploadPayload: EncodedImagePayload
)

data class PreprocessConfig(
    val metricsMaxLongEdge: Int = 320,
    val uploadMaxLongEdge: Int = 1024,
    val uploadJpegQuality: Int = 82,
    val maxDecodeLongEdge: Int = 2048
) {
    init {
        require(metricsMaxLongEdge > 0) { "metricsMaxLongEdge must be > 0" }
        require(uploadMaxLongEdge >= metricsMaxLongEdge) {
            "uploadMaxLongEdge ($uploadMaxLongEdge) must be >= metricsMaxLongEdge ($metricsMaxLongEdge)"
        }
        require(uploadJpegQuality in 1..100) { "uploadJpegQuality must be in 1..100" }
        require(maxDecodeLongEdge >= uploadMaxLongEdge) {
            "maxDecodeLongEdge ($maxDecodeLongEdge) must be >= uploadMaxLongEdge ($uploadMaxLongEdge)"
        }
    }
}

interface ImagePreprocessor {
    suspend fun preprocess(imageUri: String): PreprocessedImage
}

data class ExifTransform(
    val rotationDegrees: Int,
    val mirrorHorizontal: Boolean,
    val swapDimensions: Boolean
) {
    val isIdentity: Boolean
        get() = rotationDegrees == 0 && !mirrorHorizontal

    companion object {
        fun fromExifOrientation(orientation: Int): ExifTransform = when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL ->
                ExifTransform(rotationDegrees = 0, mirrorHorizontal = true, swapDimensions = false)
            ExifInterface.ORIENTATION_ROTATE_180 ->
                ExifTransform(rotationDegrees = 180, mirrorHorizontal = false, swapDimensions = false)
            ExifInterface.ORIENTATION_FLIP_VERTICAL ->
                ExifTransform(rotationDegrees = 180, mirrorHorizontal = true, swapDimensions = false)
            ExifInterface.ORIENTATION_TRANSPOSE ->
                ExifTransform(rotationDegrees = 270, mirrorHorizontal = true, swapDimensions = true)
            ExifInterface.ORIENTATION_ROTATE_90 ->
                ExifTransform(rotationDegrees = 90, mirrorHorizontal = false, swapDimensions = true)
            ExifInterface.ORIENTATION_TRANSVERSE ->
                ExifTransform(rotationDegrees = 90, mirrorHorizontal = true, swapDimensions = true)
            ExifInterface.ORIENTATION_ROTATE_270 ->
                ExifTransform(rotationDegrees = 270, mirrorHorizontal = false, swapDimensions = true)
            else ->
                ExifTransform(rotationDegrees = 0, mirrorHorizontal = false, swapDimensions = false)
        }
    }
}

/**
 * Pure-Kotlin geometry helpers shared between Android decoding and JVM unit tests.
 */
object ImageGeometry {

    fun computeInSampleSize(rawWidth: Int, rawHeight: Int, maxLongEdge: Int): Int {
        require(rawWidth > 0 && rawHeight > 0) { "Image dimensions must be positive" }
        require(maxLongEdge > 0) { "maxLongEdge must be positive" }
        var inSampleSize = 1
        val longEdge = max(rawWidth, rawHeight)
        while ((longEdge / inSampleSize) > maxLongEdge) {
            inSampleSize *= 2
        }
        return inSampleSize
    }

    /**
     * Pure-Kotlin coordinate projection matching [AndroidImagePreprocessor.applyExifTransform]
     * (horizontal mirror first, then clockwise rotation in screen coordinates).
     */
    fun transformPoint(x: Int, y: Int, transform: ExifTransform): Pair<Int, Int> {
        val mx = if (transform.mirrorHorizontal) -x else x
        val my = y
        return when (transform.rotationDegrees) {
            90 -> -my to mx
            180 -> -mx to -my
            270 -> my to -mx
            else -> mx to my
        }
    }

    fun computeScaledDimensions(width: Int, height: Int, maxLongEdge: Int): Pair<Int, Int> {
        require(width > 0 && height > 0) { "Image dimensions must be positive" }
        require(maxLongEdge > 0) { "maxLongEdge must be positive" }
        val longEdge = max(width, height)
        if (longEdge <= maxLongEdge) {
            return width to height
        }
        val scale = maxLongEdge.toFloat() / longEdge.toFloat()
        val targetW = (width * scale).roundToInt().coerceAtLeast(1)
        val targetH = (height * scale).roundToInt().coerceAtLeast(1)
        return targetW to targetH
    }
}

/**
 * Android Uri decoder that performs EXIF orientation correction, EXIF metadata stripping via JPEG
 * re-encoding, and dual-resolution scaling (1024px upload + 320px pixel metrics).
 * Each stream read (EXIF, bounds, bitmap decode) opens and closes a fresh InputStream.
 */
class AndroidImagePreprocessor(
    context: Context,
    private val config: PreprocessConfig = PreprocessConfig(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : ImagePreprocessor {

    private val appContext = context.applicationContext ?: context

    override suspend fun preprocess(imageUri: String): PreprocessedImage = withContext(ioDispatcher) {
        val trimmedUri = imageUri.trim()
        require(trimmedUri.isNotEmpty()) { "imageUri must not be blank" }
        val uri = Uri.parse(trimmedUri)
        val resolver = appContext.contentResolver

        val orientation = readExifOrientation(resolver, uri)

        val (rawWidth, rawHeight) = readImageBounds(
            openStream = { resolver.openInputStream(uri) },
            decodeBounds = { stream ->
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeStream(stream, null, bounds)
                bounds.outWidth to bounds.outHeight
            }
        )

        val transform = ExifTransform.fromExifOrientation(orientation)
        val orientedOriginalW = if (transform.swapDimensions) rawHeight else rawWidth
        val orientedOriginalH = if (transform.swapDimensions) rawWidth else rawHeight

        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = ImageGeometry.computeInSampleSize(rawWidth, rawHeight, config.maxDecodeLongEdge)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decodeStream = resolver.openInputStream(uri)
            ?: throw IllegalArgumentException("Unable to open image stream for pixel decoding")
        val decodedBitmap = decodeStream.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOptions)
        } ?: throw IllegalStateException("Failed to decode bitmap from image stream")

        var orientedBitmap: Bitmap? = null
        var uploadBitmap: Bitmap? = null
        var metricsBitmap: Bitmap? = null
        try {
            orientedBitmap = applyExifTransform(decodedBitmap, transform)

            val (uploadW, uploadH) = ImageGeometry.computeScaledDimensions(
                orientedBitmap.width,
                orientedBitmap.height,
                config.uploadMaxLongEdge
            )
            uploadBitmap = if (uploadW == orientedBitmap.width && uploadH == orientedBitmap.height) {
                orientedBitmap
            } else {
                Bitmap.createScaledBitmap(orientedBitmap, uploadW, uploadH, true)
            }

            val jpegStream = ByteArrayOutputStream()
            val compressed = uploadBitmap.compress(Bitmap.CompressFormat.JPEG, config.uploadJpegQuality, jpegStream)
            check(compressed) { "Failed to compress upload JPEG" }
            val uploadPayload = EncodedImagePayload(
                jpegBytes = jpegStream.toByteArray(),
                width = uploadBitmap.width,
                height = uploadBitmap.height,
                mimeType = "image/jpeg"
            )

            val (metricsW, metricsH) = ImageGeometry.computeScaledDimensions(
                uploadBitmap.width,
                uploadBitmap.height,
                config.metricsMaxLongEdge
            )
            metricsBitmap = if (metricsW == uploadBitmap.width && metricsH == uploadBitmap.height) {
                uploadBitmap
            } else {
                Bitmap.createScaledBitmap(uploadBitmap, metricsW, metricsH, true)
            }

            val pixels = IntArray(metricsBitmap.width * metricsBitmap.height)
            metricsBitmap.getPixels(
                pixels,
                0,
                metricsBitmap.width,
                0,
                0,
                metricsBitmap.width,
                metricsBitmap.height
            )

            PreprocessedImage(
                originalWidth = orientedOriginalW,
                originalHeight = orientedOriginalH,
                metricsBuffer = PixelBuffer(metricsBitmap.width, metricsBitmap.height, pixels),
                uploadPayload = uploadPayload
            )
        } finally {
            if (metricsBitmap != null && metricsBitmap !== uploadBitmap && metricsBitmap !== orientedBitmap && metricsBitmap !== decodedBitmap) {
                metricsBitmap.recycle()
            }
            if (uploadBitmap != null && uploadBitmap !== orientedBitmap && uploadBitmap !== decodedBitmap) {
                uploadBitmap.recycle()
            }
            if (orientedBitmap != null && orientedBitmap !== decodedBitmap) {
                orientedBitmap.recycle()
            }
            decodedBitmap.recycle()
        }
    }

    private fun readExifOrientation(resolver: android.content.ContentResolver, uri: Uri): Int {
        return try {
            resolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
    }

    private fun applyExifTransform(source: Bitmap, transform: ExifTransform): Bitmap {
        if (transform.isIdentity) {
            return source
        }
        val matrix = Matrix()
        if (transform.mirrorHorizontal) {
            matrix.postScale(-1f, 1f)
        }
        if (transform.rotationDegrees != 0) {
            matrix.postRotate(transform.rotationDegrees.toFloat())
        }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    internal companion object {
        fun <S : java.io.Closeable> readImageBounds(
            openStream: () -> S?,
            decodeBounds: (S) -> Pair<Int, Int>
        ): Pair<Int, Int> {
            val stream = openStream()
                ?: throw IllegalArgumentException("Unable to open image stream for bounds check")
            val (width, height) = stream.use(decodeBounds)
            if (width <= 0 || height <= 0) {
                throw IllegalArgumentException("Unable to decode valid image bounds: ${width}x$height")
            }
            return width to height
        }
    }
}

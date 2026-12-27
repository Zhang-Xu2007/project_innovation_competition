package photography.advisor.api

/**
 * Encoded image payload ready for upload or privacy redaction.
 * Re-encoded from a decoded Bitmap so original file EXIF/GPS metadata is stripped.
 */
data class EncodedImagePayload(
    val jpegBytes: ByteArray,
    val width: Int,
    val height: Int,
    val mimeType: String = "image/jpeg"
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EncodedImagePayload) return false
        return width == other.width &&
            height == other.height &&
            mimeType == other.mimeType &&
            jpegBytes.contentEquals(other.jpegBytes)
    }

    override fun hashCode(): Int {
        var result = jpegBytes.contentHashCode()
        result = 31 * result + width
        result = 31 * result + height
        result = 31 * result + mimeType.hashCode()
        return result
    }
}

data class PrivacyProcessResult(
    val payload: EncodedImagePayload,
    val redacted: Boolean,
    val notes: List<String> = emptyList()
)

/**
 * Abstraction for host-provided privacy redaction (e.g., face/plate/text masking) before cloud upload.
 */
interface PrivacyProcessor {
    suspend fun process(payload: EncodedImagePayload): PrivacyProcessResult
}

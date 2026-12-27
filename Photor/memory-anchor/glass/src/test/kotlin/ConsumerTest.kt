package editor

import kotlinx.serialization.encodeToString
import com.photor.anchor.contract.*
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ConsumerTest {
    @Test fun packageRoundTripsWithoutCore() {
        val value = MemoryAnchorPackage(
            eventId = "event", version = 3, confirmedAtEpochMs = 42,
            provenance = ContentProvenance.MANUAL_CREATED, dataOrigin = DataOriginTag.DEMO_FIXTURE,
            title = "桥", description = "晚风", tags = listOf("夏"), coverPhotoId = "a",
            photos = listOf(ExportedMemoryPhoto("z"), ExportedMemoryPhoto("a", "content://sample/a"))
        )
        val json = Json.encodeToString(value)
        assertTrue(json.contains("\"schemaVersion\":1"))
        val decoded = Json.decodeFromString<MemoryAnchorPackage>(json)
        assertEquals(value, decoded)
        assertNull(decoded.photos.first().uri)
        assertEquals(TimeSource.UNKNOWN, decoded.photos.first().timeSource)
        assertFalse(json.contains("draft", ignoreCase = true))
    }
}

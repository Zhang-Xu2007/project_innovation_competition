package com.photor.anchor.data

import com.photor.anchor.contract.ExportedMemoryPhoto
import com.photor.anchor.contract.TimeSource
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

private val originalFormat = DateTimeFormatter.ofPattern("uuuu:MM:dd HH:mm:ss", Locale.ROOT)
    .withResolverStyle(ResolverStyle.STRICT)

data class OriginalTime(val date: String?, val offset: String?) {
    fun parse(): OffsetDateTime? {
        if (date == null || offset == null || !offset.matches(Regex("[+-]\\d{2}:\\d{2}")) ||
            offset == "-00:00") return null
        return try {
            LocalDateTime.parse(date, originalFormat).atOffset(ZoneOffset.of(offset))
                .takeIf { it.year in 1..9999 }
        } catch (_: DateTimeException) {
            null
        }
    }
}

class PrivatePhotoSource(
    private val store: RoomMemoryStore,
    private val directory: File,
    keys: List<String>,
    private val open: (String) -> InputStream,
    private val contentUri: (File) -> String,
    private val metadata: (File) -> OriginalTime
) : PhotoImportSource {
    private val selection = keys.distinct()

    // Serialize publication and rollback across picker callbacks sharing the same directory.
    private companion object { val lock = Mutex() }

    override suspend fun importPhotoIds(): List<String> = withContext(Dispatchers.IO) {
        if (selection.isEmpty()) return@withContext emptyList()
        lock.withLock {
            check(directory.isDirectory || directory.mkdirs())
            val created = mutableListOf<File>()
            try {
                val photos = selection.map { key ->
                    ensureActive()
                    copyPhoto(key, created)
                }.distinctBy { it.photoId }
                ensureActive()
                withContext(NonCancellable) { store.registerPhotos(photos) }
                photos.map { it.photoId }
            } catch (error: Exception) {
                created.forEach { it.delete() }
                throw error
            }
        }
    }

    private fun copyPhoto(key: String, created: MutableList<File>): ExportedMemoryPhoto {
        val temp = File.createTempFile("import", ".tmp", directory)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            DigestInputStream(open(key), digest).use { input ->
                temp.outputStream().use { output -> require(input.copyTo(output) > 0) }
            }
            val id = digest.digest().joinToString("") { "%02x".format(it) }
            val file = File(directory, id)
            if (!file.exists()) {
                check(temp.renameTo(file))
                created.add(file)
            }
            val uri = contentUri(file)
            require(uri.startsWith("content://"))
            val time = try {
                metadata(file).parse()
            } catch (_: IOException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
            return ExportedMemoryPhoto(
                photoId = id, uri = uri, takenAtEpochMs = time?.toInstant()?.toEpochMilli(),
                zoneId = time?.offset?.id,
                timeSource = if (time == null) TimeSource.UNKNOWN else TimeSource.EXIF_ORIGINAL
            )
        } finally {
            temp.delete()
        }
    }
}

package com.swc.memoryanchor.data.media

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import com.swc.memoryanchor.contract.GeoPoint
import com.swc.memoryanchor.contract.TimeSource
import com.swc.memoryanchor.core.PhotoSource
import com.swc.memoryanchor.core.RawPhotoItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * MediaStore / Photo Picker 双通道 PhotoSource 实现（§3.3①-1）。
 *
 * - 主通道 scanIncremental：按系统支持用 generation 游标增量（无游标时辅以时间重叠窗口）。
 * - 辅通道 readFromUris：Picker 授权 URI 逐条读取；哈希一律走 ExifStrippedHasher
 *   剥离 APP1，跨通道幂等（P1-1）。
 * - 时间语义：EXIF DateTimeOriginal + Offset 优先 → DATE_TAKEN → null（严禁导入时间冒充拍摄时间）。
 * - 坐标原样读出，(0,0)/越界净化交由仓库层 GeoMath.sanitizeWgs84 统一裁决。
 *
 * 验收口径：编译通过；运行行为依赖真机授权，不在本切片验证范围。
 */
class MediaStorePhotoSource(
    context: Context,
    private val clock: () -> Long = System::currentTimeMillis
) : PhotoSource {

    private val resolver: ContentResolver = context.applicationContext.contentResolver

    override fun readFromUris(uris: List<String>): Flow<RawPhotoItem> = flow {
        for (uriString in uris) {
            val item=try { readSingle(Uri.parse(uriString)) }
            catch(e:java.io.IOException){null} catch(e:SecurityException){null}
            item?.let {emit(it)}
        }
    }.flowOn(Dispatchers.IO)

    override fun scanIncremental(
        volume: String,
        afterGeneration: Long?,
        overlapSinceEpochMs: Long?
    ): Flow<RawPhotoItem> = flow {
        val collection = collectionFor(volume)
        val generationColumn = "generation_modified" // MediaStore GENERATION 列（API 30+）；用字面量规避编译期符号可见性
        val projection = mutableListOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.MIME_TYPE
        ).apply {
            if (supportsGeneration()) add(generationColumn)
        }.toTypedArray()

        val selection: String?
        val args: Array<String>?
        if (afterGeneration != null && supportsGeneration()) {
            selection = "$generationColumn > ?"
            args = arrayOf(afterGeneration.toString())
        } else if (overlapSinceEpochMs != null) {
            selection = "${MediaStore.Images.Media.DATE_TAKEN} >= ?"
            args = arrayOf(overlapSinceEpochMs.toString())
        } else {
            selection = null
            args = null
        }

        resolver.query(collection, projection, selection, args, "${MediaStore.Images.Media.DATE_ADDED} ASC")
            ?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val takenCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_TAKEN)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE)
                val genCol = if (supportsGeneration()) {
                    cursor.getColumnIndex(generationColumn)
                } else -1
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val uri = ContentUris.withAppendedId(collection, id)
                    val item = readSingle(
                        uri = uri,
                        knownMediaStoreId = id,
                        knownVolume = volume,
                        knownGeneration = if (genCol >= 0) cursor.getLong(genCol) else null,
                        knownDateTaken = if (cursor.isNull(takenCol)) null else cursor.getLong(takenCol),
                        knownMime = cursor.getString(mimeCol)
                    )
                    if (item != null) emit(item)
                }
            }
    }.flowOn(Dispatchers.IO)

    override suspend fun openThumbnailStream(uri: String): InputStream = withContext(Dispatchers.IO) {
        // MVP 取舍：直接开原始流；端侧 ≤1024px 压缩去 EXIF 的缩略图管线留待 feature 层联调时补。
        resolver.openInputStream(Uri.parse(uri))
            ?: throw IllegalArgumentException("Cannot open stream for $uri")
    }

    private fun readSingle(
        uri: Uri,
        knownMediaStoreId: Long? = null,
        knownVolume: String? = null,
        knownGeneration: Long? = null,
        knownDateTaken: Long? = null,
        knownMime: String? = null
    ): RawPhotoItem? {
        val hash = resolver.openInputStream(uri)?.buffered()?.use { stream ->
            stream.mark(1)
            if(stream.read()<0) return null
            stream.reset()
            ExifStrippedHasher.hashStripped(stream)
        } ?: return null

        // EXIF：时间与时区优先 DateTimeOriginal + OffsetTimeOriginal
        var exifTakenMs: Long? = null
        var zoneId: String? = null
        var point: GeoPoint? = null
        runCatching {
            val exif = resolver.openInputStream(uri)?.use { ExifInterface(it) } ?: return@runCatching
            val dtOriginal = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
            val offset = exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL)
                ?: exif.getAttribute(ExifInterface.TAG_OFFSET_TIME)
            if (dtOriginal != null) {
                exifTakenMs = parseExifDateTime(dtOriginal, offset)?.also {
                    zoneId = parseZoneId(offset)
                }
            }
            exif.latLong?.let { latLon ->
                point = GeoPoint(latLon[0], latLon[1])
            }
        }

        val takenMs: Long?
        val timeSource: TimeSource
        when {
            exifTakenMs != null -> {
                takenMs = exifTakenMs
                timeSource = TimeSource.EXIF_ORIGINAL
            }
            knownDateTaken != null && knownDateTaken > 0 -> {
                takenMs = knownDateTaken
                timeSource = TimeSource.MEDIA_STORE_TAKEN
            }
            else -> {
                takenMs = null
                timeSource = TimeSource.UNKNOWN
            }
        }

        val mediaStoreId = knownMediaStoreId ?: extractMediaStoreId(uri)
        return RawPhotoItem(
            uri = uri.toString(),
            volume = knownVolume ?: extractVolume(uri),
            mediaStoreId = mediaStoreId,
            generation = knownGeneration,
            contentHash = hash,
            takenAtEpochMs = takenMs,
            zoneId = zoneId ?: if (takenMs != null) ZoneId.systemDefault().id else null,
            timeSource = timeSource,
            rawWgs84 = point,
            mimeType = knownMime ?: resolver.getType(uri) ?: "image/jpeg"
        )
    }

    private fun parseExifDateTime(dateTime: String, offset: String?): Long? = runCatching {
        val formatted = dateTime.trim()
        if (offset != null && offset.length >= 6) {
            val odt = OffsetDateTime.parse(
                "$formatted$offset",
                DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ssXXXXX")
            )
            odt.toInstant().toEpochMilli()
        } else {
            java.time.LocalDateTime.parse(
                formatted,
                DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss")
            ).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        }
    }.getOrNull()

    private fun parseZoneId(offset: String?): String? =
        if (offset != null && offset.length >= 6) "UTC$offset" else null

    private fun extractMediaStoreId(uri: Uri): Long? = runCatching {
        if (uri.authority == MediaStore.AUTHORITY) ContentUris.parseId(uri) else null
    }.getOrNull()

    private fun extractVolume(uri: Uri): String? = runCatching {
        if (uri.authority == MediaStore.AUTHORITY) {
            uri.pathSegments.firstOrNull()?.takeIf {
                it == MediaStore.VOLUME_EXTERNAL || it == MediaStore.VOLUME_INTERNAL || it.startsWith("external")
            }
        } else null
    }.getOrNull()

    private fun collectionFor(volume: String): Uri = when (volume) {
        MediaStore.VOLUME_INTERNAL -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_INTERNAL)
        MediaStore.VOLUME_EXTERNAL -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        else -> MediaStore.Images.Media.getContentUri(volume)
    }

    private fun supportsGeneration(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
}

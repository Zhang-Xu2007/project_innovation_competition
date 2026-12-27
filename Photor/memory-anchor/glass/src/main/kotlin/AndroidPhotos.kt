package com.photor.anchor.data

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import java.io.IOException

fun Context.pickedPhotos(store: RoomMemoryStore, uris: List<Uri>) = PrivatePhotoSource(
    store, filesDir.resolve("photos"), uris.map { it.toString() },
    open = { key ->
        val uri = Uri.parse(key)
        require(uri.scheme == "content")
        contentResolver.openInputStream(uri) ?: throw IOException("Photo unavailable")
    },
    contentUri = { file ->
        FileProvider.getUriForFile(this, "$packageName.photos", file).toString()
    },
    metadata = { file ->
        val exif = ExifInterface(file)
        OriginalTime(
            exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL),
            exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL)
        )
    }
)

package com.jodx.videomusic.ui.channel

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.jodx.videomusic.data.DeviceSave
import com.jodx.videomusic.data.SaveCategory
import java.io.File
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Saves the photo at [url]: to the chosen photos folder if there is one, else
 * to Pictures/JODX. Below Android 10 it goes to the app's own pictures folder.
 */
internal suspend fun downloadPhoto(context: Context, url: String): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        val connection = URL(url).openConnection().apply {
            connectTimeout = 15_000
            readTimeout = 30_000
        }
        val bytes = connection.getInputStream().use { it.readBytes() }
        val mime = connection.contentType?.substringBefore(';')?.takeIf { it.startsWith("image/") } ?: "image/jpeg"
        val extension = when (mime) {
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            else -> "jpg"
        }
        val name = "JODX_${System.currentTimeMillis()}.$extension"
        if (DeviceSave.folder(context, SaveCategory.PHOTOS) != null) {
            return@runCatching DeviceSave.saveToFolder(context, SaveCategory.PHOTOS, name, mime, bytes)
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val directory = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: return@runCatching false
            File(directory, name).writeBytes(bytes)
            return@runCatching true
        }
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, mime)
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/JODX")
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@runCatching false
        try {
            resolver.openOutputStream(uri)!!.use { it.write(bytes) }
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        true
    }.getOrDefault(false)
}

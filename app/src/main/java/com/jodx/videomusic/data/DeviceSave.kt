package com.jodx.videomusic.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import com.jodx.videomusic.util.KLog
import java.io.File

/** The kinds of saved file, each with its own folder. */
enum class SaveCategory(val title: String, val defaultPlace: String) {
    VIDEO("Video", "Downloads/JODX/Video"),
    VIDEO_AUDIO("Video audio", "Downloads/JODX/Music"),
    MUSIC("Music", "Downloads/JODX/Music"),
    THUMBNAIL("Thumbnail", "Pictures/JODX/Thumbnails"),
    PHOTOS("Photos", "Pictures/JODX"),
}

/**
 * "Save" copies a finished in-app download out to the phone: into the folder the
 * user picked once under Settings > Storage, or into Downloads/JODX when none
 * is picked. A plain "Download" stays inside the app.
 */
object DeviceSave {
    private const val TAG = "DeviceSave"
    private const val PREFS = "jodx_save_folder"
    private const val KEY_TREE = "tree_uri"

    /** The folder of one kind of file; a folder picked before the kinds existed still counts. */
    fun folder(context: Context, category: SaveCategory): Uri? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val value = prefs.getString("${KEY_TREE}_${category.name}", prefs.getString(KEY_TREE, null))
        return value?.takeIf { it.isNotEmpty() }?.let(Uri::parse)
    }

    /** [tree] null goes back to the default place for [category]. */
    fun setFolder(context: Context, category: SaveCategory, tree: Uri?) {
        if (tree != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    tree,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (e: Exception) {
                KLog.w(TAG, "Could not persist the save folder permission: ${e.message}")
            }
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().apply {
            putString("${KEY_TREE}_${category.name}", tree?.toString().orEmpty())
        }.apply()
    }

    /** A readable name for the chosen folder, or null when none is picked or it is gone. */
    fun folderName(context: Context, category: SaveCategory): String? {
        val tree = folder(context, category) ?: return null
        return try {
            val doc = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            context.contentResolver.query(
                doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null
            )?.use { if (it.moveToFirst()) it.getString(0) else null }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Copies [source] out. Returns where it went (for the message), or null when
     * it could not be saved.
     */
    fun copyOut(
        context: Context,
        source: Uri,
        displayName: String,
        type: DownloadMediaType,
        category: SaveCategory,
    ): String? {
        val resolver = context.contentResolver

        // A video saved to the phone is an MKV; the in-app download stays an MP4.
        // The remux is a container copy. When it cannot be done (a codec the MKV
        // writer does not take) the MP4 is copied as it is.
        var mkv: File? = null
        // Already an MKV (VP9/AV1 downloads are): copied as it is, nothing to remux.
        val sourceIsMkv = type == DownloadMediaType.VIDEO && isMatroska(context, source)
        if (type == DownloadMediaType.VIDEO && !sourceIsMkv) {
            val candidate = File(File(context.cacheDir, "mkv").apply { mkdirs() }, "save_${System.nanoTime()}.mkv")
            if (MkvRemux.remux(context, source, candidate)) mkv = candidate else candidate.delete()
        }
        val isMkvOut = mkv != null || sourceIsMkv
        val outName = if (isMkvOut) displayName.substringBeforeLast('.') + ".mkv" else displayName
        val outMime = if (isMkvOut) "video/x-matroska" else type.mimeType
        fun input(): java.io.InputStream? = mkv?.inputStream() ?: resolver.openInputStream(source)

        val tree = folder(context, category)
        return try {
            if (tree != null) {
                val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
                val target = DocumentsContract.createDocument(resolver, parent, outMime, outName)
                    ?: return null
                input()?.use { input ->
                    resolver.openOutputStream(target)?.use { out -> input.copyTo(out) } ?: return null
                } ?: return null
                folderName(context, category) ?: "your save folder"
            } else {
                val storage = DownloadStorage(context)
                if (!storage.sharedStorageAvailable) return null
                val target = storage.createPending(outName, type, privateStorage = false, mimeType = outMime) ?: return null
                val ok = input()?.use { input ->
                    storage.openOutput(target)?.use { out -> input.copyTo(out); true } ?: false
                } ?: false
                if (!ok || !storage.publish(target)) {
                    storage.delete(target)
                    return null
                }
                "Downloads/JODX/${type.folderName}"
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            KLog.e(TAG, "Save failed for $displayName", e)
            null
        } finally {
            mkv?.delete()
        }
    }

    /** Writes [bytes] into the folder picked for [category]; false when none is picked or it failed. */
    fun saveToFolder(context: Context, category: SaveCategory, name: String, mime: String, bytes: ByteArray): Boolean {
        val tree = folder(context, category) ?: return false
        return try {
            val resolver = context.contentResolver
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            val target = DocumentsContract.createDocument(resolver, parent, mime, name) ?: return false
            resolver.openOutputStream(target)?.use { it.write(bytes); true } ?: false
        } catch (e: Exception) {
            KLog.e(TAG, "Save failed for $name", e)
            false
        }
    }

    /** A picture: into the picked folder, else Pictures/[dir] (app pictures below Android 10). */
    fun saveImage(context: Context, category: SaveCategory, name: String, bytes: ByteArray, dir: String): Boolean {
        if (folder(context, category) != null) return saveToFolder(context, category, name, "image/jpeg", bytes)
        return try {
            if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) {
                val root = context.getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES) ?: return false
                File(root, name).writeBytes(bytes)
                return true
            }
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name)
                put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "${android.os.Environment.DIRECTORY_PICTURES}/$dir")
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
            resolver.openOutputStream(uri)?.use { it.write(bytes); true } ?: false
        } catch (e: Exception) {
            KLog.e(TAG, "Save failed for $name", e)
            false
        }
    }

    /** Matroska files start with the EBML magic 1A 45 DF A3. */
    private fun isMatroska(context: Context, uri: Uri): Boolean = try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val head = ByteArray(4)
            input.read(head) == 4 &&
                head[0] == 0x1A.toByte() && head[1] == 0x45.toByte() &&
                head[2] == 0xDF.toByte() && head[3] == 0xA3.toByte()
        } ?: false
    } catch (_: Exception) {
        false
    }
}

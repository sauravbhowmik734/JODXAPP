package com.jodx.videomusic.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import com.jodx.videomusic.util.KLog
import java.io.File

/**
 * "Save" copies a finished in-app download out to the phone: into the folder the
 * user picked once under Settings > Storage, or into Downloads/JODX when none
 * is picked. A plain "Download" stays inside the app.
 */
object DeviceSave {
    private const val TAG = "DeviceSave"
    private const val PREFS = "jodx_save_folder"
    private const val KEY_TREE = "tree_uri"

    fun folder(context: Context): Uri? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_TREE, null)?.let(Uri::parse)

    fun setFolder(context: Context, tree: Uri?) {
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
            if (tree == null) remove(KEY_TREE) else putString(KEY_TREE, tree.toString())
        }.apply()
    }

    /** A readable name for the chosen folder, or null when none is picked or it is gone. */
    fun folderName(context: Context): String? {
        val tree = folder(context) ?: return null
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

        val tree = folder(context)
        return try {
            if (tree != null) {
                val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
                val target = DocumentsContract.createDocument(resolver, parent, outMime, outName)
                    ?: return null
                input()?.use { input ->
                    resolver.openOutputStream(target)?.use { out -> input.copyTo(out) } ?: return null
                } ?: return null
                folderName(context) ?: "your save folder"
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

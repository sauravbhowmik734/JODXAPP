package com.jodx.videomusic.data

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile

/**
 * Plays a download while it is still arriving. Reads only the local partial
 * file; when playback reaches bytes not downloaded yet it waits for them.
 * It never streams from the network.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class PartialFileDataSource : BaseDataSource(false) {
    private var spec: DataSpec? = null
    private var entry: DownloadCheckpoints.Entry? = null
    private var file: RandomAccessFile? = null
    private var position = 0L
    private var remaining = C.LENGTH_UNSET.toLong()

    override fun open(dataSpec: DataSpec): Long {
        val parts = dataSpec.uri.pathSegments
        val found = DownloadCheckpoints.active?.find(parts[0], parts[1])
            ?: throw IOException("Partial download not found")
        transferInitializing(dataSpec)
        waitFor(found) { found.complete || found.totalBytes > 0 }
        found.held = true
        file = RandomAccessFile(found.file, "r")
        entry = found
        spec = dataSpec
        position = dataSpec.position
        found.playPos = position
        val total = if (found.totalBytes > 0) found.totalBytes else found.file.length()
        remaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length
        else (total - position).coerceAtLeast(0L)
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val current = entry ?: return C.RESULT_END_OF_INPUT
        val raf = file ?: return C.RESULT_END_OF_INPUT
        waitFor(current) { current.complete || current.available(position) > 0 }
        val ready = current.available(position)
        if (ready <= 0L) return C.RESULT_END_OF_INPUT
        val want = minOf(length.toLong(), ready, remaining).toInt()
        raf.seek(position)
        val read = raf.read(buffer, offset, want)
        if (read <= 0) return C.RESULT_END_OF_INPUT
        position += read
        remaining -= read
        current.playPos = position
        bytesTransferred(read)
        return read
    }

    private fun waitFor(target: DownloadCheckpoints.Entry, ready: () -> Boolean) {
        var waited = 0L
        while (!ready()) {
            if (DownloadCheckpoints.active?.isLive(target) != true) throw IOException("Download stopped")
            if (waited >= MAX_WAIT_MS) throw IOException("Download is not moving")
            try {
                Thread.sleep(STEP_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw InterruptedIOException()
            }
            waited += STEP_MS
        }
    }

    override fun getUri(): Uri? = spec?.uri

    override fun close() {
        file?.close()
        file = null
        // Only forget the playhead if a newer open (a seek) has not moved it on.
        entry?.let { if (it.playPos == position) it.playPos = -1L }
        entry = null
        if (spec != null) {
            spec = null
            transferEnded()
        }
    }

    private companion object {
        const val STEP_MS = 20L
        const val MAX_WAIT_MS = 120_000L
    }
}

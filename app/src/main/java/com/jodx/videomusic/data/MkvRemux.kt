package com.jodx.videomusic.data

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.jodx.videomusic.util.KLog
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/**
 * Copies the tracks of a finished MP4 into a Matroska (.mkv) file.
 *
 * Used only for "Save to device": the copy that lands in the gallery is an MKV,
 * while the download kept inside the app stays an MP4 (Android's MediaMuxer
 * cannot write Matroska, so this writes the container itself).
 *
 * Like [DownloadMuxer] this is a container copy, never a transcode. It accepts
 * H.264 video with AAC audio, which is what the app's MP4 downloads carry; for
 * anything else [remux] returns false and the caller keeps the plain MP4 copy.
 *
 * Layout: EBML header, Segment { SeekHead, Info, Tracks, Cluster..., Cues }.
 * The SeekHead points at the Cues at the end, and the Segment size and Duration
 * are patched in once the last sample is written, so players can seek and show
 * a length.
 */
object MkvRemux {

    private const val TAG = "MkvRemux"
    private const val SAMPLE_BUFFER = 8 shl 20

    /** @return true when [output] holds a complete MKV; false leaves [output] to be discarded. */
    fun remux(context: Context, source: Uri, output: File, shouldContinue: () -> Boolean = { true }): Boolean {
        val extractor = MediaExtractor()
        var audioExtractor: MediaExtractor? = null
        var writer: MatroskaWriter? = null
        return try {
            extractor.setDataSource(context, source, null)

            var videoIndex = -1
            var audioIndex = -1
            var videoFormat: MediaFormat? = null
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                when {
                    mime.startsWith("video/") && videoIndex < 0 -> {
                        if (mime != MediaFormat.MIMETYPE_VIDEO_AVC) {
                            KLog.w(TAG, "Video codec $mime is not written to MKV; keeping the MP4")
                            return false
                        }
                        videoIndex = i; videoFormat = format
                    }
                    mime.startsWith("audio/") && audioIndex < 0 -> {
                        if (mime != MediaFormat.MIMETYPE_AUDIO_AAC) {
                            KLog.w(TAG, "Audio codec $mime is not written to MKV; keeping the MP4")
                            return false
                        }
                        audioIndex = i; audioFormat = format
                    }
                }
            }
            if (videoFormat == null) return false

            val w = MatroskaWriter(output)
            writer = w
            val videoTrack = w.addVideo(videoFormat) ?: return false
            val audioTrack = if (audioFormat != null) (w.addAudio(audioFormat) ?: return false) else -1
            w.start()

            // The in-app MP4 stores all video and then all audio, so reading it in
            // file order would write an MKV with every video cluster first and the
            // audio dumped at the end - players then stall and stutter. Read the two
            // tracks separately and merge them by time so audio and video alternate.
            extractor.selectTrack(videoIndex)
            if (audioIndex >= 0) {
                audioExtractor = MediaExtractor().also {
                    it.setDataSource(context, source, null)
                    it.selectTrack(audioIndex)
                }
            }

            val buffer = ByteBuffer.allocate(SAMPLE_BUFFER)
            while (true) {
                if (!shouldContinue()) return false
                val videoTime = extractor.sampleTime
                val audioTime = audioExtractor?.sampleTime ?: -1L
                if (videoTime < 0 && audioTime < 0) break
                val useVideo = videoTime >= 0 && (audioTime < 0 || videoTime <= audioTime)
                val source2 = if (useVideo) extractor else audioExtractor!!
                buffer.clear()
                val size = source2.readSampleData(buffer, 0)
                if (size < 0) {
                    // A track that ends early must not spin the loop.
                    if (useVideo) { if (audioTime < 0) break } else { if (videoTime < 0) break }
                    source2.advance()
                    continue
                }
                val timeUs = source2.sampleTime
                val key = (source2.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                val data = ByteArray(size)
                buffer.position(0)
                buffer.get(data, 0, size)
                if (useVideo) {
                    w.writeSample(videoTrack, annexBToLengthPrefixed(data), timeUs, key, isVideo = true)
                } else {
                    w.writeSample(audioTrack, data, timeUs, true, isVideo = false)
                }
                source2.advance()
            }
            w.finish()
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            KLog.e(TAG, "MKV remux failed: ${e.message}", e)
            false
        } finally {
            runCatching { writer?.close() }
            runCatching { extractor.release() }
            runCatching { audioExtractor?.release() }
        }
    }

    /**
     * Joins a separate video file and audio file (the two halves YouTube serves)
     * into one MKV, whatever codecs they carry: H.264/VP9/AV1 video with AAC or
     * Opus audio. A container copy - samples are written untouched, so the
     * resolution, frame rate and colour are exactly what was downloaded.
     */
    fun muxFiles(
        videoFile: File,
        audioFile: File?,
        output: File,
        onProgress: (Long) -> Unit = {},
        shouldContinue: () -> Boolean = { true }
    ): Boolean {
        var progressDone = 0L
        var progressReported = 0L
        val videoEx = MediaExtractor()
        var audioEx: MediaExtractor? = null
        var writer: MatroskaWriter? = null
        return try {
            videoEx.setDataSource(videoFile.absolutePath)
            val vIndex = (0 until videoEx.trackCount).firstOrNull {
                videoEx.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/")
            } ?: return false
            val vFormat = videoEx.getTrackFormat(vIndex)
            var aFormat: MediaFormat? = null
            var aIndex = -1
            if (audioFile != null && audioFile.length() > 0) {
                audioEx = MediaExtractor().also { it.setDataSource(audioFile.absolutePath) }
                aIndex = (0 until audioEx.trackCount).firstOrNull {
                    audioEx.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")
                } ?: return false
                aFormat = audioEx.getTrackFormat(aIndex)
            }
            val w = MatroskaWriter(output)
            writer = w
            val vTrack = w.addVideo(vFormat) ?: return false
            val aTrack = if (aFormat != null) (w.addAudio(aFormat) ?: return false) else -1
            w.start()
            videoEx.selectTrack(vIndex)
            audioEx?.selectTrack(aIndex)
            val isAvc = vFormat.getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_VIDEO_AVC

            val buffer = ByteBuffer.allocate(SAMPLE_BUFFER)
            while (true) {
                if (!shouldContinue()) return false
                val vt = videoEx.sampleTime
                val at = audioEx?.sampleTime ?: -1L
                if (vt < 0 && at < 0) break
                val useVideo = vt >= 0 && (at < 0 || vt <= at)
                val ex = if (useVideo) videoEx else audioEx!!
                buffer.clear()
                val size = ex.readSampleData(buffer, 0)
                if (size < 0) { ex.advance(); continue }
                val timeUs = ex.sampleTime
                val key = (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                val data = ByteArray(size)
                buffer.position(0)
                buffer.get(data, 0, size)
                if (useVideo) {
                    w.writeSample(vTrack, if (isAvc) annexBToLengthPrefixed(data) else data, timeUs, key, isVideo = true)
                } else {
                    w.writeSample(aTrack, data, timeUs, true, isVideo = false)
                }
                ex.advance()
                progressDone += size
                if (progressDone - progressReported >= 262_144L) { progressReported = progressDone; onProgress(progressDone) }
            }
            onProgress(progressDone)
            w.finish()
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            KLog.e(TAG, "MKV mux failed: ${e.message}", e)
            false
        } finally {
            runCatching { writer?.close() }
            runCatching { videoEx.release() }
            runCatching { audioEx?.release() }
        }
    }

    // --- H.264 helpers ---

    /** NAL units of an Annex-B buffer (start codes removed). */
    private fun splitAnnexB(data: ByteArray): List<ByteArray> {
        val starts = ArrayList<Pair<Int, Int>>() // (start code offset, payload offset)
        var i = 0
        while (i + 2 < data.size) {
            if (data[i] == 0.toByte() && data[i + 1] == 0.toByte()) {
                if (data[i + 2] == 1.toByte()) { starts.add(i to i + 3); i += 3; continue }
                if (i + 3 < data.size && data[i + 2] == 0.toByte() && data[i + 3] == 1.toByte()) {
                    starts.add(i to i + 4); i += 4; continue
                }
            }
            i++
        }
        val nals = ArrayList<ByteArray>()
        for (k in starts.indices) {
            val from = starts[k].second
            val to = if (k + 1 < starts.size) starts[k + 1].first else data.size
            if (to > from) nals.add(data.copyOfRange(from, to))
        }
        return nals
    }

    private fun looksAnnexB(data: ByteArray): Boolean =
        data.size >= 4 && data[0] == 0.toByte() && data[1] == 0.toByte() &&
            (data[2] == 1.toByte() || (data[2] == 0.toByte() && data[3] == 1.toByte()))

    /**
     * Matroska stores H.264 with 4-byte length prefixes. MediaExtractor hands
     * back Annex-B start codes; a sample that already carries lengths is left alone.
     */
    private fun annexBToLengthPrefixed(data: ByteArray): ByteArray {
        if (!looksAnnexB(data)) return data
        val out = ByteArrayOutputStream(data.size)
        for (nal in splitAnnexB(data)) {
            out.write(nal.size ushr 24); out.write(nal.size ushr 16); out.write(nal.size ushr 8); out.write(nal.size)
            out.write(nal)
        }
        return out.toByteArray()
    }

    private fun bytesOf(format: MediaFormat, key: String): ByteArray? {
        val b = format.getByteBuffer(key) ?: return null
        val copy = ByteArray(b.remaining())
        b.duplicate().get(copy)
        return copy
    }

    /** The avcC record for CodecPrivate, built from the format's SPS and PPS. */
    private fun avcConfig(format: MediaFormat): ByteArray? {
        val nals = ArrayList<ByteArray>()
        for (key in arrayOf("csd-0", "csd-1")) {
            val raw = bytesOf(format, key) ?: continue
            if (looksAnnexB(raw)) nals.addAll(splitAnnexB(raw)) else nals.add(raw)
        }
        val sps = nals.filter { it.isNotEmpty() && (it[0].toInt() and 0x1F) == 7 }
        val pps = nals.filter { it.isNotEmpty() && (it[0].toInt() and 0x1F) == 8 }
        if (sps.isEmpty() || pps.isEmpty() || sps[0].size < 4) return null
        val out = ByteArrayOutputStream()
        out.write(1)
        out.write(sps[0][1].toInt()); out.write(sps[0][2].toInt()); out.write(sps[0][3].toInt())
        out.write(0xFF) // 4-byte NAL lengths
        out.write(0xE0 or sps.size)
        for (s in sps) { out.write(s.size ushr 8); out.write(s.size); out.write(s) }
        out.write(pps.size)
        for (p in pps) { out.write(p.size ushr 8); out.write(p.size); out.write(p) }
        return out.toByteArray()
    }

    // --- Matroska writer ---

    private class Cue(val timeMs: Long, val track: Int, val clusterPos: Long)

    private class MatroskaWriter(file: File) {
        private val raf = RandomAccessFile(file, "rw").also { it.setLength(0) }

        private class TrackInfo(val number: Int, val payload: ByteArray)

        private val tracks = ArrayList<TrackInfo>()
        private val cues = ArrayList<Cue>()
        private var segmentSizePos = 0L
        private var segmentDataStart = 0L
        private var seekPosPos = 0L
        private var durationPos = 0L
        private var maxTimeMs = 0L

        private var cluster: ByteArrayOutputStream? = null
        private var clusterStartMs = 0L
        private var clusterPos = 0L
        private var videoTrackNumber = -1

        fun addVideo(format: MediaFormat): Int? {
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            val codecId: String
            val codecPrivate: ByteArray?
            when (mime) {
                MediaFormat.MIMETYPE_VIDEO_AVC -> { codecId = "V_MPEG4/ISO/AVC"; codecPrivate = avcConfig(format) ?: return null }
                MediaFormat.MIMETYPE_VIDEO_VP9 -> { codecId = "V_VP9"; codecPrivate = null }
                MediaFormat.MIMETYPE_VIDEO_AV1 -> { codecId = "V_AV1"; codecPrivate = bytesOf(format, "csd-0") }
                else -> return null
            }
            val number = tracks.size + 1
            videoTrackNumber = number
            val width = format.getInteger(MediaFormat.KEY_WIDTH)
            val height = format.getInteger(MediaFormat.KEY_HEIGHT)

            // Colour, written explicitly. Without it many players guess BT.601 for
            // the picture and the saved copy looks washed out next to the in-app one.
            fun intOf(key: String): Int? =
                if (format.containsKey(key)) runCatching { format.getInteger(key) }.getOrNull() else null
            val standard = when (intOf(MediaFormat.KEY_COLOR_STANDARD)) {
                MediaFormat.COLOR_STANDARD_BT709 -> 1
                MediaFormat.COLOR_STANDARD_BT601_PAL, MediaFormat.COLOR_STANDARD_BT601_NTSC -> 6
                MediaFormat.COLOR_STANDARD_BT2020 -> 9
                else -> if (height >= 720 || width >= 1280) 1 else 6
            }
            val transfer = when (intOf(MediaFormat.KEY_COLOR_TRANSFER)) {
                MediaFormat.COLOR_TRANSFER_ST2084 -> 16
                MediaFormat.COLOR_TRANSFER_HLG -> 18
                else -> 1
            }
            val range = if (intOf(MediaFormat.KEY_COLOR_RANGE) == MediaFormat.COLOR_RANGE_FULL) 2 else 1
            val colour = el(0x55B1, uint(standard.toLong())) + el(0x55B9, uint(range.toLong())) +
                el(0x55BA, uint(transfer.toLong())) + el(0x55BB, uint(standard.toLong()))

            // Exact frame time. Timestamps are whole milliseconds, so 30/60 fps
            // frames land unevenly; this tells the player the true spacing and
            // it paces frames evenly instead of judder.
            val fps = if (format.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                runCatching { format.getInteger(MediaFormat.KEY_FRAME_RATE).toDouble() }
                    .recoverCatching { format.getFloat(MediaFormat.KEY_FRAME_RATE).toDouble() }
                    .getOrNull()
            } else null
            val defaultDuration = fps?.takeIf { it in 1.0..240.0 }
                ?.let { el(0x23E383, uint((1_000_000_000.0 / it).toLong())) } ?: ByteArray(0)

            val video = el(0xB0, uint(width.toLong())) + el(0xBA, uint(height.toLong())) +
                el(0x55B0, colour)
            val entry = el(0xD7, uint(number.toLong())) + el(0x73C5, uint(number.toLong())) +
                el(0x83, uint(1)) + el(0x9C, uint(0)) + defaultDuration +
                el(0x86, codecId.toByteArray()) + (codecPrivate?.let { el(0x63A2, it) } ?: ByteArray(0)) + el(0xE0, video)
            tracks.add(TrackInfo(number, el(0xAE, entry)))
            return number
        }

        fun addAudio(format: MediaFormat): Int? {
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            val config = bytesOf(format, "csd-0") ?: return null
            val number = tracks.size + 1
            val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE).toFloat()
            val audio = el(0xB5, java.nio.ByteBuffer.allocate(4).putFloat(rate).array()) +
                el(0x9F, uint(format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).toLong()))
            val codecId: String
            var extra = ByteArray(0)
            when (mime) {
                MediaFormat.MIMETYPE_AUDIO_AAC -> codecId = "A_AAC"
                MediaFormat.MIMETYPE_AUDIO_OPUS -> {
                    codecId = "A_OPUS"
                    // csd-1 / csd-2 are codec delay and seek pre-roll in ns.
                    fun nanos(key: String): Long? = bytesOf(format, key)?.takeIf { it.size >= 8 }?.let {
                        java.nio.ByteBuffer.wrap(it).order(java.nio.ByteOrder.nativeOrder()).long
                    }
                    nanos("csd-1")?.let { extra += el(0x56AA, uint(it)) }
                    nanos("csd-2")?.let { extra += el(0x56BB, uint(it)) }
                }
                else -> return null
            }
            val entry = el(0xD7, uint(number.toLong())) + el(0x73C5, uint(number.toLong())) +
                el(0x83, uint(2)) + el(0x9C, uint(0)) +
                el(0x86, codecId.toByteArray()) + el(0x63A2, config) + extra + el(0xE1, audio)
            tracks.add(TrackInfo(number, el(0xAE, entry)))
            return number
        }

        fun start() {
            // EBML header
            val header = el(0x4286, uint(1)) + el(0x42F7, uint(1)) + el(0x42F2, uint(4)) +
                el(0x42F3, uint(8)) + el(0x4282, "matroska".toByteArray()) +
                el(0x4287, uint(4)) + el(0x4285, uint(2))
            raf.write(el(0x1A45DFA3, header))

            // Segment with an 8-byte size patched at the end.
            raf.write(idBytes(0x18538067))
            segmentSizePos = raf.filePointer
            raf.write(ByteArray(8))
            segmentDataStart = raf.filePointer

            // SeekHead -> Cues, with a fixed-width position patched at the end.
            val seekPayload = ByteArrayOutputStream()
            seekPayload.write(el(0x53AB, idBytes(0x1C53BB6B)))
            seekPayload.write(idBytes(0x53AC)); seekPayload.write(0x88)
            val seekHeadStart = raf.filePointer
            val seekBytes = ByteArrayOutputStream()
            val seekEntry = seekPayload.toByteArray()
            seekBytes.write(idBytes(0x4DBB)); seekBytes.write(sizeVint(seekEntry.size.toLong() + 8)); seekBytes.write(seekEntry)
            val seekBody = seekBytes.toByteArray()
            val head = ByteArrayOutputStream()
            head.write(idBytes(0x114D9B74)); head.write(sizeVint(seekBody.size.toLong() + 8)); head.write(seekBody)
            raf.write(head.toByteArray())
            seekPosPos = raf.filePointer
            raf.write(ByteArray(8))
            check(raf.filePointer > seekHeadStart)

            // Info: 1 ms timecodes, Duration patched at the end.
            val infoPrefix = el(0x2AD7B1, uint(1_000_000)) + el(0x4D80, "JODX".toByteArray()) +
                el(0x5741, "JODX".toByteArray())
            val durationHeader = idBytes(0x4489) + byteArrayOf(0x88.toByte())
            val infoSize = infoPrefix.size + durationHeader.size + 8
            raf.write(idBytes(0x1549A966)); raf.write(sizeVint(infoSize.toLong()))
            raf.write(infoPrefix); raf.write(durationHeader)
            durationPos = raf.filePointer
            raf.write(ByteArray(8))

            // Tracks
            val trackBytes = ByteArrayOutputStream()
            tracks.forEach { trackBytes.write(it.payload) }
            raf.write(el(0x1654AE6B, trackBytes.toByteArray()))
        }

        fun writeSample(track: Int, data: ByteArray, timeUs: Long, key: Boolean, isVideo: Boolean) {
            val timeMs = ((timeUs + 500L) / 1000L).coerceAtLeast(0L)
            if (timeMs > maxTimeMs) maxTimeMs = timeMs
            val open = cluster
            val needNew = open == null ||
                (isVideo && key && timeMs - clusterStartMs >= 2_000L) ||
                (timeMs - clusterStartMs) > 30_000L || (timeMs - clusterStartMs) < -30_000L
            if (needNew) {
                closeCluster()
                cluster = ByteArrayOutputStream()
                clusterStartMs = timeMs
                clusterPos = raf.filePointer - segmentDataStart
                cluster!!.write(el(0xE7, uint(timeMs)))
            }
            if (isVideo && key) cues.add(Cue(timeMs, track, clusterPos))

            val rel = (timeMs - clusterStartMs).toInt()
            val block = ByteArrayOutputStream(data.size + 8)
            block.write(0x80 or track)
            block.write(rel shr 8); block.write(rel)
            block.write(if (key) 0x80 else 0x00)
            block.write(data)
            val blockBytes = block.toByteArray()
            cluster!!.write(idBytes(0xA3)); cluster!!.write(sizeVint(blockBytes.size.toLong())); cluster!!.write(blockBytes)
        }

        private fun closeCluster() {
            val c = cluster ?: return
            val body = c.toByteArray()
            raf.write(idBytes(0x1F43B675)); raf.write(sizeVint(body.size.toLong())); raf.write(body)
            cluster = null
        }

        fun finish() {
            closeCluster()
            val cuesPos = raf.filePointer - segmentDataStart
            val points = ByteArrayOutputStream()
            for (cue in cues) {
                val positions = el(0xF7, uint(cue.track.toLong())) + el(0xF1, uint(cue.clusterPos))
                points.write(el(0xBB, el(0xB3, uint(cue.timeMs)) + el(0xB7, positions)))
            }
            if (cues.isNotEmpty()) raf.write(el(0x1C53BB6B, points.toByteArray()))
            val end = raf.filePointer

            raf.seek(segmentSizePos); raf.write(fixed8(end - segmentDataStart))
            raf.seek(seekPosPos); raf.write(fixedUint8(if (cues.isNotEmpty()) cuesPos else 0L))
            raf.seek(durationPos)
            raf.write(java.nio.ByteBuffer.allocate(8).putDouble(maxTimeMs.toDouble()).array())
        }

        fun close() = raf.close()

        // --- EBML encoding ---

        private fun idBytes(id: Long): ByteArray {
            var n = 1
            while (n < 4 && (id shr (8 * n)) != 0L) n++
            return ByteArray(n) { ((id shr (8 * (n - 1 - it))) and 0xFF).toByte() }
        }

        private fun idBytes(id: Int): ByteArray = idBytes(id.toLong() and 0xFFFFFFFFL)

        private fun sizeVint(size: Long): ByteArray {
            var n = 1
            while (n < 8 && size >= (1L shl (7 * n)) - 1) n++
            val value = size or (1L shl (7 * n))
            return ByteArray(n) { ((value shr (8 * (n - 1 - it))) and 0xFF).toByte() }
        }

        /** An 8-byte size field, so it can be patched in place. */
        private fun fixed8(size: Long): ByteArray {
            val value = size or (1L shl 56)
            return ByteArray(8) { ((value shr (8 * (7 - it))) and 0xFF).toByte() }
        }

        private fun fixedUint8(value: Long): ByteArray = ByteArray(8) { ((value shr (8 * (7 - it))) and 0xFF).toByte() }

        private fun uint(value: Long): ByteArray {
            var n = 1
            while (n < 8 && (value ushr (8 * n)) != 0L) n++
            return ByteArray(n) { ((value ushr (8 * (n - 1 - it))) and 0xFF).toByte() }
        }

        private fun el(id: Int, payload: ByteArray): ByteArray {
            val idB = idBytes(id)
            val sizeB = sizeVint(payload.size.toLong())
            return idB + sizeB + payload
        }
    }
}

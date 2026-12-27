package com.jodx.videomusic.data

import com.jodx.videomusic.util.KLog

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.FileDescriptor
import java.nio.ByteBuffer

/**
 * Joins a separate video track and audio track into one MP4.
 *
 * YouTube only serves a single ready-made file at 360p; every higher quality
 * arrives as video-only plus a separate audio stream (see
 * `parseDirectVideoQualities`). Downloading anything
 * watchable therefore means remuxing.
 *
 * This is a **container copy, not a transcode** - samples are read from each
 * input and written straight into the output, so it costs IO and almost no CPU,
 * and quality is untouched.
 *
 * The MP4 muxer is picky about codecs: H.264/H.265 video with AAC audio is
 * reliable, VP9/Opus in MP4 is not. Rather than guess, [mux] reports failure
 * when the muxer rejects a track so the caller can fall back to the progressive
 * stream.
 */
object DownloadMuxer {

    private const val TAG = "DownloadMuxer"

    /** Fallback sample buffer when the format does not declare a max size. */
    private const val DEFAULT_SAMPLE_SIZE = 1 shl 20 // 1 MB

    /**
     * Remux [videoFile] and, when present, [audioFile] into [output].
     *
     * [shouldContinue] is asked before every sample. A long video takes a
     * while to copy and nothing here suspends, so this is the only way a
     * cancelled download stops before the whole file has been written.
     *
     * @return true when the output holds the requested video and audio tracks;
     * false when the muxer refused them or the copy was stopped.
     */
    fun mux(
        videoFile: File,
        audioFile: File?,
        output: FileDescriptor,
        onProgress: (Long) -> Unit = {},
        shouldContinue: () -> Boolean = { true }
    ): Boolean = muxWith(
        { MediaMuxer(output, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4) },
        videoFile, audioFile, onProgress, shouldContinue
    )

    /**
     * Same remux into a plain local file. This is the fast path: an MP4 muxer
     * seeks back and forth and writes in small pieces, which is very slow over
     * a MediaStore / SAF descriptor. A local file takes it at disk speed, and
     * the finished file is then copied out in large blocks.
     */
    fun mux(
        videoFile: File,
        audioFile: File?,
        outputPath: String,
        onProgress: (Long) -> Unit = {},
        shouldContinue: () -> Boolean = { true }
    ): Boolean = muxWith(
        { MediaMuxer(outputPath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4) },
        videoFile, audioFile, onProgress, shouldContinue
    )

    private fun muxWith(
        createMuxer: () -> MediaMuxer,
        videoFile: File,
        audioFile: File?,
        onProgress: (Long) -> Unit,
        shouldContinue: () -> Boolean
    ): Boolean {
        var muxer: MediaMuxer? = null
        var videoExtractor: MediaExtractor? = null
        var audioExtractor: MediaExtractor? = null

        return try {
            muxer = createMuxer()

            videoExtractor = MediaExtractor().apply { setDataSource(videoFile.absolutePath) }
            val videoTrack = selectTrack(videoExtractor, "video/")
                ?: run {
                    KLog.e(TAG, "No video track in ${videoFile.name}")
                    return false
                }
            val videoFormat = videoExtractor.getTrackFormat(videoTrack)
            val outputVideoTrack = muxer.addTrack(videoFormat)

            var outputAudioTrack = -1
            var audioFormat: MediaFormat? = null
            if (audioFile != null && audioFile.length() > 0) {
                audioExtractor = MediaExtractor().apply { setDataSource(audioFile.absolutePath) }
                val audioTrack = selectTrack(audioExtractor, "audio/")
                if (audioTrack != null) {
                    audioFormat = audioExtractor.getTrackFormat(audioTrack)
                    outputAudioTrack = muxer.addTrack(audioFormat)
                } else {
                    // Publishing this as a successful silent download hides a
                    // broken audio response. Let the worker discard the partial
                    // mux and use its progressive fallback instead.
                    KLog.e(TAG, "No audio track in ${audioFile.name}")
                    return false
                }
            }

            muxer.start()

            if (audioExtractor != null && audioFormat != null && outputAudioTrack >= 0) {
                // Alternate video and audio by time. Writing all of one track and
                // then the other leaves a file other players have to seek back
                // and forth through, which is what made saved copies stutter.
                if (!copyInterleaved(
                        videoExtractor, audioExtractor, muxer,
                        outputVideoTrack, outputAudioTrack,
                        videoFormat, audioFormat, onProgress, shouldContinue
                    )
                ) return false
            } else if (!copyTrack(videoExtractor, muxer, outputVideoTrack, videoFormat, onProgress, shouldContinue)) {
                return false
            }

            muxer.stop()
            true
        } catch (e: Exception) {
            // Most often IllegalArgumentException from addTrack for a codec the
            // MP4 muxer will not accept (VP9, Opus, sometimes AV1).
            KLog.e(TAG, "Muxing failed: ${e.message}", e)
            false
        } finally {
            runCatching { muxer?.release() }
            runCatching { videoExtractor?.release() }
            runCatching { audioExtractor?.release() }
        }
    }

    /**
     * Whether the Android MP4 muxer takes these two files: H.264 or HEVC video
     * with AAC audio. Anything else (VP9, AV1, Opus - what 1440p and 4K use)
     * goes to MKV instead of being dropped to a lower quality.
     */
    fun canWriteMp4(videoFile: File, audioFile: File?): Boolean {
        fun firstMime(file: File, prefix: String): String? {
            val ex = MediaExtractor()
            return try {
                ex.setDataSource(file.absolutePath)
                (0 until ex.trackCount).map { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty() }
                    .firstOrNull { it.startsWith(prefix) }
            } catch (_: Exception) {
                null
            } finally {
                runCatching { ex.release() }
            }
        }
        val video = firstMime(videoFile, "video/") ?: return true
        val videoOk = video == MediaFormat.MIMETYPE_VIDEO_AVC || video == MediaFormat.MIMETYPE_VIDEO_HEVC
        val audioOk = audioFile == null || audioFile.length() == 0L ||
            firstMime(audioFile, "audio/") == MediaFormat.MIMETYPE_AUDIO_AAC
        return videoOk && audioOk
    }

    private fun selectTrack(extractor: MediaExtractor, mimePrefix: String): Int? {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith(mimePrefix)) {
                extractor.selectTrack(i)
                return i
            }
        }
        return null
    }

    private fun copyInterleaved(
        videoExtractor: MediaExtractor,
        audioExtractor: MediaExtractor,
        muxer: MediaMuxer,
        videoTrack: Int,
        audioTrack: Int,
        videoFormat: MediaFormat,
        audioFormat: MediaFormat,
        onProgress: (Long) -> Unit,
        shouldContinue: () -> Boolean
    ): Boolean {
        var done = 0L
        var reported = 0L
        fun sizeOf(format: MediaFormat) =
            if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceAtLeast(DEFAULT_SAMPLE_SIZE)
            } else DEFAULT_SAMPLE_SIZE

        val buffer = ByteBuffer.allocate(maxOf(sizeOf(videoFormat), sizeOf(audioFormat)))
        val info = MediaCodec.BufferInfo()
        while (true) {
            if (!shouldContinue()) return false
            val videoTime = videoExtractor.sampleTime
            val audioTime = audioExtractor.sampleTime
            if (videoTime < 0 && audioTime < 0) break
            val useVideo = videoTime >= 0 && (audioTime < 0 || videoTime <= audioTime)
            val extractor = if (useVideo) videoExtractor else audioExtractor
            val track = if (useVideo) videoTrack else audioTrack
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) {
                extractor.advance()
                continue
            }
            info.offset = 0
            info.size = size
            info.presentationTimeUs = extractor.sampleTime
            info.flags = extractor.sampleFlags
            muxer.writeSampleData(track, buffer, info)
            extractor.advance()
            done += size
            if (done - reported >= 262_144L) { reported = done; onProgress(done) }
        }
        onProgress(done)
        return true
    }

    private fun copyTrack(
        extractor: MediaExtractor,
        muxer: MediaMuxer,
        outputTrack: Int,
        format: MediaFormat,
        onProgress: (Long) -> Unit,
        shouldContinue: () -> Boolean
    ): Boolean {
        var done = 0L
        var reported = 0L
        val bufferSize = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
            format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceAtLeast(DEFAULT_SAMPLE_SIZE)
        } else {
            DEFAULT_SAMPLE_SIZE
        }

        val buffer = ByteBuffer.allocate(bufferSize)
        val info = MediaCodec.BufferInfo()

        while (true) {
            if (!shouldContinue()) return false
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) break

            info.offset = 0
            info.size = size
            info.presentationTimeUs = extractor.sampleTime
            // MediaExtractor.SAMPLE_FLAG_SYNC and BUFFER_FLAG_KEY_FRAME share a
            // value, so the extractor's flags carry over directly.
            info.flags = extractor.sampleFlags

            muxer.writeSampleData(outputTrack, buffer, info)
            extractor.advance()
            done += size
            if (done - reported >= 262_144L) { reported = done; onProgress(done) }
        }
        onProgress(done)
        return true
    }
}

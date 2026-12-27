package com.jodx.videomusic.data

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import java.util.concurrent.ConcurrentHashMap

/**
 * What this phone's video decoders can really play, so the quality ladder can
 * pick a codec the device decodes at that size instead of the codec YouTube
 * happens to list first.
 *
 * 2160p is only served as VP9 or AV1. A phone with no VP9 decoder that reaches
 * 3840x2160 (or only a software one) fails with "MediaCodecVideoRenderer error"
 * or stutters, even though the same phone plays 1440p fine and may have an AV1
 * or HEVC hardware decoder that would handle 4K. Scoring each candidate by the
 * decoder behind it fixes that without hard-coding any device.
 *
 * Fails open: if the probe throws (or runs in a JVM unit test) every codec
 * scores the same and the old ordering applies.
 */
internal object DeviceVideoDecoders {

    /** 2 = hardware decoder handles this size and rate, 1 = software only or unknown, 0 = unsupported. */
    private const val HARDWARE = 2
    private const val UNKNOWN = 1
    private const val UNSUPPORTED = 0

    private val cache = ConcurrentHashMap<String, Int>()

    fun mimeForCodec(codecs: String): String? = when {
        codecs.contains("avc1", true) || codecs.contains("avc3", true) -> "video/avc"
        codecs.contains("vp09", true) || codecs.contains("vp9", true) -> "video/x-vnd.on2.vp9"
        codecs.contains("av01", true) -> "video/av01"
        codecs.contains("hev1", true) || codecs.contains("hvc1", true) -> "video/hevc"
        else -> null
    }

    /** Pulls `codecs="..."` out of a stream mimeType like `video/webm; codecs="vp9"`. */
    fun codecsOf(mimeType: String): String =
        mimeType.substringAfter("codecs=\"", "").substringBefore('"')

    fun score(mimeType: String, width: Int, height: Int, fps: Int): Int {
        val mime = mimeForCodec(codecsOf(mimeType).ifEmpty { mimeType }) ?: return UNKNOWN
        if (width <= 0 || height <= 0) return UNKNOWN
        val rate = if (fps > 0) fps else 30
        return cache.getOrPut("$mime|$width|$height|$rate") {
            runCatching { probe(mime, width, height, rate) }.getOrDefault(UNKNOWN)
        }
    }

    private fun probe(mime: String, width: Int, height: Int, fps: Int): Int {
        var best = UNSUPPORTED
        for (info in MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos) {
            if (info.isEncoder || info.supportedTypes.none { it.equals(mime, true) }) continue
            val caps = info.getCapabilitiesForType(mime).videoCapabilities ?: continue
            if (!caps.isSizeSupported(width, height) && !caps.isSizeSupported(height, width)) continue
            val rateOk = caps.areSizeAndRateSupported(width, height, fps.toDouble()) ||
                caps.areSizeAndRateSupported(height, width, fps.toDouble())
            val score = when {
                !rateOk -> UNKNOWN
                isHardware(info) -> HARDWARE
                else -> UNKNOWN
            }
            if (score > best) best = score
            if (best == HARDWARE) break
        }
        return best
    }

    private fun isHardware(info: MediaCodecInfo): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            info.isHardwareAccelerated
        } else {
            val name = info.name.lowercase()
            !name.startsWith("omx.google.") && !name.startsWith("c2.android.") &&
                !name.contains("sw")
        }
}

package com.jodx.videomusic.data

import kotlin.math.abs
import kotlin.math.roundToLong

/** One short stretch of a song's video, in milliseconds from the start of the video. */
data class CanvasClip(val startMs: Long, val endMs: Long) {
    val lengthMs: Long get() = endMs - startMs
}

/**
 * Which moments of a song's video the Video Canvas plays, and how they join.
 *
 * Deterministic for a given seed. The caller mixes a per-app-launch value into the seed, so a song
 * gets a different cut (a different number of clips, 3 to 10, each clip a random 4 to 6 seconds long)
 * each time the app is opened,
 * yet reopening the player inside one app session does not reshuffle it. The cut is a handful of
 * short clips in playing order, never the whole video.
 *
 * With a measured waveform the clips sit on the loudest stretches (the chorus and the drops,
 * which is where a music video is busiest); without one they are spread evenly through the
 * body of the video. Either way the first and last stretches are left out, because intros and
 * outros are title cards, logos and black.
 */
object VideoCanvasPlan {
    /** Every clip (scene) lasts a random time between these two, so no two scenes run alike. */
    const val MIN_CLIP_MS = 4_000L
    const val MAX_CLIP_MS = 6_000L

    /** Average clip length, used only to size the loudness window. */
    private const val AVG_CLIP_MS = (MIN_CLIP_MS + MAX_CLIP_MS) / 2
    const val BLEND_MS = 800L
    const val MIN_CLIPS = 3
    const val MAX_CLIPS = 10

    /** The most clips on a weak connection, so a slow link has less to fetch. */
    const val SLOW_NETWORK_MAX_CLIPS = 5

    /** Shortest video worth cutting up; below this the clips would overlap or run past the end. */
    const val MIN_VIDEO_MS = 25_000L

    private const val HEAD_FRACTION = 0.10
    private const val TAIL_FRACTION = 0.12
    private const val MAX_HEAD_MS = 25_000L

    /**
     * @param durationMs length of the video; zero or negative when unknown.
     * @param seed any stable per-song value, used only to nudge the even spread.
     * @param maxClips upper bound on the number of clips (lower on a weak connection).
     * @param energy optional 0..1 loudness bars spanning the whole song, evenly spaced.
     * @return clips in playing order; empty when the video is too short to cut.
     */
    fun clips(
        durationMs: Long,
        seed: Int,
        energy: FloatArray? = null,
        maxClips: Int = MAX_CLIPS,
    ): List<CanvasClip> {
        if (durationMs < MIN_VIDEO_MS) return emptyList()
        val head = minOf((durationMs * HEAD_FRACTION).roundToLong(), MAX_HEAD_MS)
        val tail = (durationMs * TAIL_FRACTION).roundToLong()
        val from = head
        val to = durationMs - tail
        if (to - from < MAX_CLIP_MS * MIN_CLIPS) {
            // A short video: one clip per fifth, whatever fits.
            return evenly(durationMs, from.coerceAtMost(durationMs - MAX_CLIP_MS), durationMs, kotlin.random.Random(seed), count = 2)
        }
        // A random number of clips from 3 up to the cap (10, or less on a weak connection or a
        // short video: each clip needs up to its 6 s plus a little room, so the cap follows the length).
        val rnd = kotlin.random.Random(seed)
        val fits = ((to - from) / (MAX_CLIP_MS + 2_000L)).toInt()
        val top = fits.coerceIn(MIN_CLIPS, maxClips.coerceAtLeast(MIN_CLIPS))
        val count = rnd.nextInt(MIN_CLIPS, top + 1)
        val loud = energy?.takeIf { it.size >= 10 }?.let { loudest(it, durationMs, from, to, count, rnd) }
        return loud ?: evenly(durationMs, from, to, rnd, count)
    }

    private fun randomLength(rnd: kotlin.random.Random): Long = rnd.nextLong(MIN_CLIP_MS, MAX_CLIP_MS + 1)

    private fun evenly(durationMs: Long, from: Long, to: Long, rnd: kotlin.random.Random, count: Int): List<CanvasClip> {
        val span = (to - from).coerceAtLeast(MIN_CLIP_MS)
        val slot = span / count
        return (0 until count).map { i ->
            // Each scene gets its own random 4 to 6 s, never longer than its slot.
            val length = minOf(randomLength(rnd), slot)
            // Up to half the free room of a slot either way, so every cut looks different.
            val jitterRange = (slot - length).coerceAtLeast(0L) / 2
            val jitter = if (jitterRange == 0L) 0L else rnd.nextLong(-jitterRange, jitterRange + 1)
            val centre = from + slot * i + slot / 2 + jitter
            place(centre, length, durationMs)
        }
    }

    private fun loudest(bars: FloatArray, durationMs: Long, from: Long, to: Long, count: Int, rnd: kotlin.random.Random): List<CanvasClip>? {
        val barMs = durationMs.toDouble() / bars.size
        val window = (AVG_CLIP_MS / barMs).toInt().coerceAtLeast(1)
        // A clip is centred on its loud window and may be up to 6 s long, so keep the centre at
        // least 3 s inside the playable body: the longest clip then still ends inside it.
        val pad = MAX_CLIP_MS / 2
        val first = ((from + pad - AVG_CLIP_MS / 2) / barMs).toInt().coerceIn(0, bars.size - 1)
        val last = ((to - pad - AVG_CLIP_MS / 2) / barMs).toInt().coerceAtMost(bars.size - window)
        if (last <= first) return null
        // Mean energy of every window position, then take the best that do not crowd each other.
        val scores = FloatArray(last - first + 1) { k ->
            var sum = 0f
            for (j in 0 until window) sum += bars[first + k + j]
            sum / window
        }
        // Neighbouring centres stay 8 s apart, so even two 6 s clips never touch.
        val minGap = ((MAX_CLIP_MS + 2_000L) / barMs).toInt().coerceAtLeast(window)
        // A flat envelope has no best moment; the even spread is the honest answer there.
        if ((scores.maxOrNull() ?: 0f) - (scores.minOrNull() ?: 0f) < 0.05f) return null
        // The best moments that do not crowd each other: twice as many as needed, so a random
        // pick among them still lands on loud stretches but differs from one app launch to the next.
        val pool = ArrayList<Int>()
        for (k in scores.indices.sortedByDescending { scores[it] }) {
            if (pool.size == count * 2) break
            if (pool.none { abs(it - k) < minGap }) pool += k
        }
        if (pool.size < MIN_CLIPS) return null
        val chosen = pool.shuffled(rnd).take(count)
        return chosen.sorted().map { k ->
            val start = ((first + k) * barMs).roundToLong()
            place(start + AVG_CLIP_MS / 2, randomLength(rnd), durationMs)
        }
    }

    private fun place(centreMs: Long, lengthMs: Long, durationMs: Long): CanvasClip {
        val start = (centreMs - lengthMs / 2).coerceIn(0L, (durationMs - lengthMs).coerceAtLeast(0L))
        return CanvasClip(start, start + lengthMs)
    }
}

/**
 * Finding the picture for a song, and the cheapest stream of it worth decoding behind a cover.
 *
 * Most streamed songs are an audio-only upload whose "video" is the album art, so the Video
 * Canvas searches for the song's real music video first and only falls back to the song's own
 * video when that finds nothing trustworthy.
 */
object VideoCanvasSource {
    private val noise = Regex("[\\[(][^\\])]*[\\])]")
    private val punctuation = Regex("[^\\p{L}\\p{N}]+")

    /** Versions of a song that are not its music video; a hit on one is worse than no hit. */
    private val wrongVersion = listOf(
        "lyric", "audio", "cover", "live", "reaction", "karaoke", "slowed", "reverb", "sped up",
        "nightcore", "8d", "instrumental", "tutorial", "remix", "mashup", "shorts", "teaser", "trailer",
    )

    /** Words that mark a song as someone's version of another song rather than the release itself. */
    private val variantMarkers = listOf(
        "remix", "mashup", "cover", "slowed", "reverb", "sped up", "speed up", "nightcore", "8d",
        "lofi", "lo-fi", "lo fi", "bass boosted", "instrumental", "karaoke", "acoustic", "unplugged",
        "live", "reprise", "flip", "rework", "bootleg", "mix", "remake", "recreated", "tribute", "dj ",
    )

    private fun hasVariantMarker(text: String): Boolean {
        val t = " ${text.lowercase().replace(Regex("[^\\p{L}\\p{N}\\- ]+"), " ")} "
        return variantMarkers.any { marker ->
            if (marker.contains(' ') || marker.endsWith("-")) t.contains(marker)
            else t.contains(" $marker ") || t.contains(" ${marker}s ")
        }
    }

    /**
     * True when [song] is the original release, whose official music video may be borrowed for
     * the Video Canvas. A remix, slowed/reverb/lofi, lyric, cover, live or similar version, or a
     * song uploaded by an ordinary channel under such a name, is not: it plays its own video, so
     * it is never dressed in a picture that belongs to a different recording.
     */
    fun isOfficialRelease(song: Song): Boolean =
        !hasVariantMarker(song.title) && !hasVariantMarker(song.album) && !hasVariantMarker(song.artist)

    private fun norm(value: String): String =
        value.lowercase().replace(noise, " ").replace(punctuation, " ").trim()

    /** A second, looser search for songs whose first search found no trustworthy video. */
    fun fallbackQuery(song: Song): String =
        "${norm(song.title)} ${norm(song.artist.substringBefore(",").substringBefore("&"))} full video song"

    /** Whole-word match, so "live" does not hit "alive" and "cover" does not hit "discover". */
    private fun hasWord(text: String, word: String): Boolean {
        val t = " ${text.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ")} "
        return t.contains(" ${word.trim()} ")
    }

    /** The search text: title without its bracketed tags, then the artist. */
    fun query(song: Song): String =
        "${norm(song.title)} ${norm(song.artist.substringBefore(",").substringBefore("&"))} official video"

    /**
     * The best candidate for [song], or null when none is convincingly the same song's video.
     * A candidate has to carry the song's title, must not be a lyric/live/remix upload unless the
     * song itself is one, and has to run about as long as the song.
     */
    fun pick(song: Song, candidates: List<VideoItem>): VideoItem? {
        val title = norm(song.title)
        val artist = norm(song.artist.substringBefore(",").substringBefore("&"))
        if (title.isBlank()) return null
        val songLength = song.duration / 1000
        val songTitleRaw = song.title.lowercase()
        var best: VideoItem? = null
        var bestScore = Int.MIN_VALUE
        candidates.forEachIndexed { rank, video ->
            if (video.isLive || video.videoId.isBlank() || video.duration <= 0) return@forEachIndexed
            val videoTitleRaw = video.title.lowercase()
            val videoTitle = norm(video.title)
            if (!videoTitle.contains(title)) return@forEachIndexed
            if (wrongVersion.any { hasWord(videoTitleRaw, it) && !hasWord(songTitleRaw, it) }) return@forEachIndexed
            if (songLength > 0 && video.duration !in (songLength - 20)..(songLength + 150)) return@forEachIndexed
            val channelNorm = norm(video.channelName)
            val artists = song.artist.split(",", "&", " x ", " feat", " ft")
                .map { norm(it) }.filter { it.length >= 3 }
            val artistHit = artists.any { videoTitle.contains(it) || channelNorm.contains(it) }
            val officialMark = videoTitleRaw.contains("official") || videoTitleRaw.contains("music video") ||
                videoTitleRaw.contains("video song") || videoTitleRaw.contains("full video") ||
                channelNorm.endsWith("vevo")
            // A short, common title ("Love Me", "Dil") matches a dozen unrelated videos. Without the
            // artist, or an "official video" label on a title of at least two words, it is a guess
            // and a wrong guess shows another song's picture: skip it and play the song's own.
            if (!artistHit && !(officialMark && title.trim().contains(' '))) return@forEachIndexed
            var score = 10 - rank
            if (videoTitleRaw.contains("official video") || videoTitleRaw.contains("official music video") ||
                videoTitleRaw.contains("music video") || videoTitleRaw.contains("video song") ||
                videoTitleRaw.contains("full video")) score += 4
            val channel = norm(video.channelName)
            if (artist.isNotBlank() && (channel.contains(artist) || videoTitle.contains(artist))) score += 3
            if (channel.endsWith("vevo")) score += 2
            if (score > bestScore) { best = video; bestScore = score }
        }
        // Film songs are uploaded by the label ("Eros Now Music", "T-Series") with the film's
        // name in the title, so the artist is a bonus, not a requirement. Title and length have
        // already agreed; what is rejected here is only a video that is not a video at all.
        return best
    }

    /**
     * The rung to play behind the cover, chosen to cost the least data at about [targetHeight] (360p by default): no HDR, no
     * live, no manifest; closest to 360p; then no more than 30 fps; then a video-only rung (the
     * canvas is muted, so a muxed one only adds audio bytes); then the codec every phone decodes
     * (AVC); then the lowest estimated bitrate; then MP4.
     */
    fun cheapest(
        qualities: List<VideoQuality>,
        targetHeight: Int = TARGET_HEIGHT,
        /** Streams dearer than this (bits per second) are skipped when anything cheaper exists. */
        maxBitsPerSecond: Double = Double.MAX_VALUE,
    ): VideoQuality? {
        val usable = qualities.filter { !it.isLive && !it.isHdr && !it.isDASH && it.url.isNotBlank() }
        // A stream the connection cannot carry would stall behind the cover for nothing: prefer
        // the ones that fit, and only when none does take the best of what there is.
        val fitting = usable.filter { estimatedBytesPerSecond(it) * 8 <= maxBitsPerSecond }
        return (fitting.ifEmpty { usable })
            .minWithOrNull(
                compareBy<VideoQuality> { abs(heightOf(it) - targetHeight) }
                    .thenBy { if (it.frameRate > 30) 1 else 0 }
                    .thenBy { if (it.audioUrl != null) 0 else 1 }
                    .thenBy { if (it.codec?.startsWith("avc", ignoreCase = true) == true) 0 else 1 }
                    .thenBy { estimatedBytesPerSecond(it) }
                    .thenBy { if (it.isMp4Container) 0 else 1 }
            )
    }

    /**
     * The height "Automatic" asks for, from the system's downstream estimate in kbit/s (0 when it
     * does not know). Never above 480p: the picture is behind a cover and a song is long.
     */
    fun autoHeight(downstreamKbps: Int): Int = when {
        downstreamKbps <= 0 -> TARGET_HEIGHT
        downstreamKbps < 2_000 -> 144
        downstreamKbps < 5_000 -> 240
        downstreamKbps < 25_000 -> TARGET_HEIGHT
        else -> 480
    }

    private val contentLength = Regex("[?&]clen=(\\d+)")
    private val durationSeconds = Regex("[?&]dur=([0-9.]+)")

    /**
     * Bytes per second of video, from the `clen` and `dur` parameters googlevideo puts in the
     * stream URL. Streams that do not carry them sort last, since their cost is unknown.
     */
    fun estimatedBytesPerSecond(quality: VideoQuality): Double {
        val bytes = contentLength.find(quality.url)?.groupValues?.get(1)?.toDoubleOrNull()
        val seconds = durationSeconds.find(quality.url)?.groupValues?.get(1)?.toDoubleOrNull()
        return if (bytes != null && seconds != null && seconds > 0.0) bytes / seconds else Double.MAX_VALUE
    }

    fun heightOf(quality: VideoQuality): Int =
        quality.height.takeIf { it > 0 }
            ?: Regex("(\\d{3,4})p").find(quality.resolution)?.groupValues?.get(1)?.toIntOrNull()
            ?: TARGET_HEIGHT

    /** Width over height of [quality]; 16:9 when the stream did not say. */
    fun aspectOf(quality: VideoQuality): Float =
        quality.sourceAspectRatio?.takeIf { it > 0.2f && it < 5f }
            ?: if (quality.width > 0 && quality.height > 0) quality.width.toFloat() / quality.height else 16f / 9f

    private const val TARGET_HEIGHT = 360
}

/** What the Video Canvas needs to play one song: a stream, its shape and how long the video runs. */
data class VideoCanvasMedia(val url: String, val aspect: Float, val videoDurationMs: Long, val height: Int = 360)

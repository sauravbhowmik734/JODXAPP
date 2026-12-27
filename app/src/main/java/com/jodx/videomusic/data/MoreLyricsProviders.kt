package com.jodx.videomusic.data

import android.net.Uri
import org.json.JSONObject
import kotlin.math.abs

/** LiMusic and lrc.red, ported from Meld (Metrolist project, GPL-3.0). */
internal class LimusicLyricsProvider(
    private val http: LyricsHttpClient,
    override val priority: Int
) : RemoteLyricsProvider {
    override val name = "LiMusic"

    override suspend fun fetch(request: LyricsRequest): ParsedLyrics? {
        if (!request.songId.matches(Regex("[A-Za-z0-9_-]{11}"))) return null
        val response = http.get("https://lyrics.limusic.app/v1/lyrics/${request.songId}")
        if (!response.isSuccessful) return null
        val root = runCatching { JSONObject(response.body) }.getOrNull() ?: return null
        if (root.optString("video_id") != request.songId || root.optBoolean("instrumental")) return null
        val array = root.optJSONArray("lines") ?: return null
        var wordTimed = false
        val lines = (0 until array.length()).mapNotNull { index ->
            val line = array.optJSONObject(index) ?: return@mapNotNull null
            if (!line.has("time_ms") || line.isNull("time_ms")) return@mapNotNull null
            val text = line.optString("text")
            val words = line.optJSONArray("words")
            val spans = if (words == null) emptyList() else (0 until words.length()).mapNotNull { i ->
                val word = words.optJSONObject(i)?.takeIf { !it.optBoolean("bg") } ?: return@mapNotNull null
                LrcContentSpan(word.optLong("start_ms"), word.optString("text"),
                    (word.optLong("end_ms") - word.optLong("start_ms")).coerceAtLeast(0))
            }
            // Only trust word timing when the words really spell the line.
            val exact = spans.joinToString("") { it.text }.trim() == text.trim()
            if (exact && spans.isNotEmpty()) wordTimed = true
            LrcLine(line.optLong("time_ms"), text, if (exact) spans else emptyList())
        }
        if (lines.isEmpty()) return null
        return ParsedLyrics(lines, if (wordTimed) LyricsSyncType.WORD else LyricsSyncType.LINE)
    }
}

internal class LrcRedLyricsProvider(
    private val http: LyricsHttpClient,
    override val priority: Int
) : RemoteLyricsProvider {
    override val name = "LrcRed"

    override suspend fun fetch(request: LyricsRequest): ParsedLyrics? {
        if (request.artist.isBlank()) return null
        val response = http.get("https://lrc.red/api/v1", mapOf("q" to "${request.title} ${request.artist}"))
        if (!response.isSuccessful) return null
        val results = runCatching { JSONObject(response.body).getJSONArray("results") }.getOrNull() ?: return null
        fun clean(s: String) = s.lowercase().replace(Regex("""[(\[].*?[)\]]|[^\p{L}\p{M}\p{N}]"""), "")
        val title = clean(request.title)
        val artists = request.artist.split(",", "&").map(::clean).filter { it.isNotEmpty() }
        // Strict on title, artist and length: wrong lyrics are worse than none.
        val best = (0 until results.length()).mapNotNull { results.optJSONObject(it) }.filter { item ->
            clean(item.optString("track_name")) == title &&
                artists.any { clean(item.optString("artist_name")).contains(it) } &&
                (request.durationSeconds == 0 || abs(item.optDouble("duration", 0.0) - request.durationSeconds) <= 2.0)
        }.maxByOrNull { if (it.optString("timing_type").equals("word", true)) 1 else 0 } ?: return null
        val path = best.optString("lyricsUrl")
        val url = if (path.startsWith("/")) "https://lrc.red$path" else path
        if (Uri.parse(url).let { it.scheme != "https" || it.host != "lrc.red" }) return null
        val lyrics = http.get(url)
        return if (lyrics.isSuccessful) LyricsParser.parse(lyrics.body) else null
    }
}

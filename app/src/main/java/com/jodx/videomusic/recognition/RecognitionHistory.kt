package com.jodx.videomusic.recognition

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class RecognitionEntry(val time: Long, val song: RecognizedSong)

/** Recognised songs, newest first, kept on this device only. */
object RecognitionHistory {
    private fun prefs(c: Context) = c.getSharedPreferences("recognition_history", Context.MODE_PRIVATE)

    fun load(c: Context): List<RecognitionEntry> = runCatching {
        val a = JSONArray(prefs(c).getString("items", "[]"))
        List(a.length()) { i ->
            val o = a.getJSONObject(i)
            RecognitionEntry(
                o.getLong("time"),
                RecognizedSong(
                    title = o.getString("title"),
                    artist = o.optString("artist"),
                    coverUrl = o.optString("cover").ifBlank { null },
                    album = o.optString("album"),
                ),
            )
        }
    }.getOrDefault(emptyList())

    fun save(c: Context, items: List<RecognitionEntry>) {
        val a = JSONArray()
        items.take(200).forEach {
            a.put(
                JSONObject()
                    .put("time", it.time)
                    .put("title", it.song.title)
                    .put("artist", it.song.artist)
                    .put("cover", it.song.coverUrl.orEmpty())
                    .put("album", it.song.album)
            )
        }
        prefs(c).edit().putString("items", a.toString()).apply()
    }

    fun add(c: Context, song: RecognizedSong) =
        save(c, listOf(RecognitionEntry(System.currentTimeMillis(), song)) + load(c))
}

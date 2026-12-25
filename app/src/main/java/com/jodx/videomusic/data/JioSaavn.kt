package com.jodx.videomusic.data

import android.content.Context
import android.net.Uri
import android.util.Base64
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/** Optional 320 kbps audio from JioSaavn (unofficial API). Used only when YouTube fails. */
object JioSaavn {
    fun prefs(context: Context) = context.applicationContext.getSharedPreferences("jiosaavn", Context.MODE_PRIVATE)

    fun isStream(uri: String) = Uri.parse(uri).host?.endsWith("saavncdn.com") == true

    private val client = OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build()

    private fun clean(s: String) = s.replace("&amp;", "&").replace("&quot;", "\"").lowercase()
        .replace(Regex("\\(.*?\\)|\\[.*?]"), "").replace(Regex("[^\\p{L}\\p{M}\\p{N}]"), "")

    /** A stream only when title, artist and length agree, so a wrong song is never played. */
    fun find(title: String, artist: String, durationMs: Long): String? = runCatching {
        val first = artist.split(",", "&").first().removeSuffix(" - Topic").trim()
        if (clean(title).isEmpty() || clean(first).isEmpty()) return null
        val url = "https://www.jiosaavn.com/api.php".let { Uri.parse(it) }.buildUpon()
            .appendQueryParameter("__call", "search.getResults").appendQueryParameter("_format", "json")
            .appendQueryParameter("_marker", "0").appendQueryParameter("api_version", "4")
            .appendQueryParameter("ctx", "web6dot0").appendQueryParameter("n", "10")
            .appendQueryParameter("q", "$title $first").build().toString()
        val body = client.newCall(Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").build())
            .execute().use { it.body?.string() } ?: return null
        val results = JSONObject(body).getJSONArray("results")
        for (i in 0 until results.length()) {
            val song = results.getJSONObject(i)
            val info = song.optJSONObject("more_info") ?: continue
            if (clean(song.optString("title")) != clean(title)) continue
            if (!clean(song.optString("subtitle") + info.optString("artistMap")).contains(clean(first))) continue
            val seconds = info.optString("duration").toLongOrNull() ?: 0
            if (durationMs > 0 && abs(seconds * 1000 - durationMs) > 4000) continue
            val link = decrypt(info.optString("encrypted_media_url")) ?: continue
            return if (info.optString("320kbps") == "true") link.replace("_96.mp4", "_320.mp4") else link
        }
        null
    }.getOrNull()

    private fun decrypt(value: String): String? = runCatching {
        val cipher = Cipher.getInstance("DES/ECB/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec("38346591".toByteArray(), "DES"))
        String(cipher.doFinal(Base64.decode(value, Base64.DEFAULT))).replace("http://", "https://")
    }.getOrNull()
}

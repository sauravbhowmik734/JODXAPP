package com.jodx.videomusic.data

import android.content.Context
import com.jodx.videomusic.util.KLog
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** Optional lyrics translation through OpenRouter, with the person's own API key. */
object AiLyricsTranslator {
    fun prefs(context: Context) = context.applicationContext.getSharedPreferences("ai_lyrics", Context.MODE_PRIVATE)

    /** Offered in settings, so nobody has to type a language name. */
    val LANGUAGES = listOf(
        "English", "Hindi", "Bengali", "Urdu", "Punjabi", "Marathi", "Gujarati", "Tamil", "Telugu",
        "Kannada", "Malayalam", "Odia", "Assamese", "Nepali", "Hinglish (Hindi in English letters)",
        "Arabic", "Persian", "Turkish", "Spanish", "French", "German", "Italian", "Portuguese",
        "Russian", "Indonesian", "Thai", "Vietnamese", "Japanese", "Korean", "Chinese (Simplified)"
    )

    // A small quick model; lyrics need speed more than depth.
    private const val FAST_MODEL = "google/gemini-3.1-flash-lite"

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .build()

    /**
     * The lines with [LrcLine.translation] filled in, or null when off or failed.
     * [onPartial] receives the lines each time another one has arrived.
     */
    suspend fun translate(
        context: Context,
        songId: String,
        lines: List<LrcLine>,
        onPartial: (List<LrcLine>) -> Unit,
    ): List<LrcLine>? {
        val prefs = prefs(context)
        val key = prefs.getString("key", "").orEmpty().trim()
        if (!prefs.getBoolean("enabled", false) || key.isEmpty() || lines.isEmpty()) return null
        val language = prefs.getString("language", "").orEmpty().ifBlank { "English" }
        val chosen = prefs.getString("model", "").orEmpty().trim()
        return withContext(Dispatchers.IO) {
            val folder = File(context.applicationContext.cacheDir, "lyric_translations").apply { mkdirs() }
            val saved = File(folder, "$songId|$language|$chosen|${lines.map { it.text }.hashCode()}".hashCode().toString())
            // A song heard before is translated at once, without asking again.
            runCatching {
                if (saved.exists()) {
                    val a = JSONArray(saved.readText())
                    if (a.length() == lines.size) {
                        return@withContext lines.mapIndexed { i, line -> line.withTranslation(a.getString(i)) }
                    }
                }
            }
            // Each different line is sent once, so a repeated chorus costs no extra time.
            val unique = lines.map { it.text.replace('\n', ' ').trim() }.filter { it.isNotEmpty() }.distinct()
            val found = java.util.concurrent.ConcurrentHashMap<String, String>()
            fun current() = lines.map { it.withTranslation(found[it.text.replace('\n', ' ').trim()]) }
            val models = listOf(chosen.ifEmpty { FAST_MODEL }, FAST_MODEL, "openrouter/auto").distinct()
            var error: String? = null
            for (model in models) {
                val missing = unique.filter { !found.containsKey(it) }
                if (missing.isEmpty()) break
                // Parts run side by side, so long songs finish sooner.
                coroutineScope {
                    missing.chunked(maxOf(12, (missing.size + 2) / 3)).forEach { part ->
                        launch {
                            try {
                                stream(key, model, language, part) { i, t ->
                                    found[part[i]] = t
                                    onPartial(current())
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                error = e.message
                                KLog.w("AiLyrics", "Translation failed with $model", e)
                            }
                        }
                    }
                }
            }
            if (unique.all { found.containsKey(it) }) {
                runCatching { saved.writeText(JSONArray(lines.map { found[it.text.replace('\n', ' ').trim()].orEmpty() }).toString()) }
            }
            if (found.isEmpty()) {
                val why = when {
                    error?.contains("401") == true -> "API key is wrong"
                    error?.contains("402") == true -> "No credits on OpenRouter"
                    error?.contains("429") == true -> "Too many requests, try again shortly"
                    else -> error ?: "No answer from the model"
                }
                withContext(Dispatchers.Main) {
                    android.widget.Toast.makeText(context.applicationContext, "Translation failed: $why", android.widget.Toast.LENGTH_LONG).show()
                }
                null
            } else current()
        }
    }

    private fun LrcLine.withTranslation(value: String?): LrcLine {
        val t = value?.trim().orEmpty()
        return if (t.isEmpty() || t.equals(text.trim(), ignoreCase = true)) this else copy(translation = t)
    }

    private val ROW = Regex("^\\D{0,3}?(\\d+)\\s*[|｜.):]\\**\\s*(.+)$")

    /** One "number|translation" per line, read as the model writes it. */
    private suspend fun stream(
        key: String,
        model: String,
        language: String,
        lines: List<String>,
        onLine: (Int, String) -> Unit,
    ) {
        val numbered = lines.mapIndexed { i, l -> "${i + 1}|$l" }.joinToString("\n")
        val prompt = "Translate these song lyric lines to $language. Answer with one line per input line, " +
            "as number|translation, same numbers, same order, nothing else.\n$numbered"
        val body = JSONObject()
            .put("model", model)
            .put("stream", true)
            .put("provider", JSONObject().put("sort", "latency"))
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
        val request = Request.Builder().url("https://openrouter.ai/api/v1/chat/completions")
            .header("Authorization", "Bearer $key")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        val call = client.newCall(request)
        try {
            call.execute().use { response ->
                check(response.isSuccessful) { "HTTP ${response.code}" }
                val source = response.body!!.source()
                val text = StringBuilder()

                fun take(row: String) {
                    val match = ROW.find(row.trim()) ?: return
                    val index = (match.groupValues[1].toIntOrNull() ?: return) - 1
                    if (index in lines.indices) onLine(index, match.groupValues[2].trim())
                }

                while (true) {
                    coroutineContext.ensureActive()
                    val event = source.readUtf8Line() ?: break
                    if (!event.startsWith("data:")) continue
                    val data = event.removePrefix("data:").trim()
                    if (data == "[DONE]") break
                    val delta = runCatching {
                        JSONObject(data).getJSONArray("choices").getJSONObject(0)
                            .getJSONObject("delta").optString("content")
                    }.getOrNull().orEmpty()
                    if (delta.isEmpty() || delta == "null") continue
                    text.append(delta)
                    var end = text.indexOf("\n")
                    while (end >= 0) {
                        take(text.substring(0, end))
                        text.delete(0, end + 1)
                        end = text.indexOf("\n")
                    }
                }
                take(text.toString())
            }
        } finally {
            call.cancel()
        }
    }
}

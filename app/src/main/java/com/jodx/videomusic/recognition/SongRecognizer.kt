package com.jodx.videomusic.recognition

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/** A song Shazam identified. Both fields are used to run a normal JODX search. */
data class RecognizedSong(
    val title: String,
    val artist: String,
    val coverUrl: String? = null,
    val youtubeVideoId: String? = null,
    val album: String = "",
) {
    /** Query that finds the song AND its videos in JODX search. */
    val searchQuery: String get() = "$title $artist".trim()
}

class NoMatchException : Exception("No match")

/**
 * Ported from Meld: records ~12 s of microphone audio, builds a Shazam
 * signature and asks Shazam what is playing. Works for songs and for any
 * video playing nearby.
 */
object SongRecognizer {
    private const val SAMPLE_RATE = 16_000
    private const val RECORD_MS = 12_000L

    private val http by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    private val userAgents = listOf(
        "Dalvik/2.1.0 (Linux; U; Android 13; Pixel 7 Build/TQ3A)",
        "Dalvik/2.1.0 (Linux; U; Android 12; SM-G991B Build/SP1A)",
        "Dalvik/2.1.0 (Linux; U; Android 14; Pixel 8 Build/UQ1A)",
    )

    /** Needs RECORD_AUDIO already granted. Cancel the coroutine to stop. */
    @SuppressLint("MissingPermission")
    suspend fun listenAndRecognize(
        onLevel: (Float) -> Unit = {},
        onProcessing: () -> Unit = {},
    ): Result<RecognizedSong> = withContext(Dispatchers.IO) {
        runCatching {
            val pcm = record(onLevel)
            onProcessing()
            val signature = ShazamSignatureGenerator.fromI16(pcm)
            query(signature, RECORD_MS)
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun record(onLevel: (Float) -> Unit): ByteArray {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val total = (SAMPLE_RATE * 2 * RECORD_MS / 1000).toInt()
        val out = ByteArray(total)
        val rec = AudioRecord(
            MediaRecorder.AudioSource.MIC, SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuf, 8192)
        )
        check(rec.state == AudioRecord.STATE_INITIALIZED) { "माइक्रोफ़ोन उपलब्ध नहीं है" }
        try {
            rec.startRecording()
            var read = 0
            while (read < total) {
                val n = rec.read(out, read, minOf(4096, total - read))
                if (n <= 0) break
                var peak = 0
                for (i in read until read + n - 1 step 2) {
                    val v = ((out[i + 1].toInt() shl 8) or (out[i].toInt() and 0xFF)).toShort().toInt()
                    peak = maxOf(peak, kotlin.math.abs(v))
                }
                onLevel((peak / 12000f).coerceIn(0f, 1f))
                read += n
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
            }
            return if (read == total) out else out.copyOf(read - read % 2)
        } finally {
            runCatching { rec.stop() }
            rec.release()
        }
    }

    private fun query(signature: String, sampleMs: Long): RecognizedSong {
        val ts = System.currentTimeMillis() / 1000
        val body = JSONObject().apply {
            put("geolocation", JSONObject().apply {
                put("altitude", Random.nextDouble(100.0, 500.0))
                put("latitude", Random.nextDouble(-90.0, 90.0))
                put("longitude", Random.nextDouble(-180.0, 180.0))
            })
            put("signature", JSONObject().apply {
                put("samplems", sampleMs)
                put("timestamp", ts)
                put("uri", signature)
            })
            put("timestamp", ts)
            put("timezone", TimeZone.getDefault().id.ifBlank { "Asia/Kolkata" })
        }.toString()

        val lang = Locale.getDefault().language.ifBlank { "en" }
        val country = Locale.getDefault().country.ifBlank { "US" }
        val url = "https://amp.shazam.com/discovery/v5/$lang/$country/android/-/tag/" +
            "${UUID.randomUUID().toString().uppercase()}/${UUID.randomUUID()}" +
            "?sync=true&webv3=true&sampling=true&connected=&shazamapiversion=v3&sharehub=true&video=v3"
        val req = Request.Builder().url(url)
            .header("User-Agent", userAgents.random())
            .header("Content-Language", "${lang}_$country")
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()

        http.newCall(req).execute().use { resp ->
            when (resp.code) {
                404 -> throw NoMatchException()
                429 -> error("बहुत ज़्यादा अनुरोध हो गए, थोड़ी देर बाद कोशिश करें")
                in 500..599 -> error("गाना पहचानने की सेवा अभी उपलब्ध नहीं है")
            }
            if (!resp.isSuccessful) error("गाना पहचानने में त्रुटि (${resp.code})")
            val root = JSONObject(resp.body?.string().orEmpty())
            val track = root.optJSONObject("track") ?: throw NoMatchException()
            val title = track.optString("title")
            if (title.isBlank()) throw NoMatchException()
            var album = ""
            val meta = track.optJSONArray("sections")?.optJSONObject(0)?.optJSONArray("metadata")
            for (i in 0 until (meta?.length() ?: 0)) {
                val m = meta?.optJSONObject(i) ?: continue
                if (m.optString("title") == "Album") album = m.optString("text")
            }
            return RecognizedSong(
                album = album,
                title = title,
                artist = track.optString("subtitle"),
                coverUrl = track.optJSONObject("images")?.optString("coverarthq")?.takeIf { it.isNotBlank() },
                youtubeVideoId = null,
            )
        }
    }
}

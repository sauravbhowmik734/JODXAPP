package com.jodx.videomusic.instagram

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import com.jodx.videomusic.BuildConfig
import com.jodx.videomusic.data.VideoQuality
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.FormBody
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit

/** Instagram Graph API: finish the Facebook login, find the Instagram account, publish a Reel. */
object InstagramApi {
    const val APP_ID = "2091944808132215"
    const val CONFIG_ID = "1695350058662835"
    const val REDIRECT_URI = "https://claude.ai/artifact/3NDbTHU2KVq8bkZucYXQjt"
    private const val GRAPH = "https://graph.facebook.com/v21.0"
    private const val RUPLOAD = "https://rupload.facebook.com/ig-api-upload/v21.0"

    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(300, TimeUnit.SECONDS)
        .build()

    fun loginUrl(state: String): String =
        "https://www.facebook.com/dialog/oauth?client_id=$APP_ID&config_id=$CONFIG_ID&display=popup" +
            "&override_default_response_type=true&redirect_uri=" + java.net.URLEncoder.encode(REDIRECT_URI, "UTF-8") +
            "&response_type=code&state=$state&prompt=login"

    private fun getJson(url: String): JSONObject {
        http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            val body = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw IllegalStateException(errorOf(body, r.code))
            return JSONObject(body)
        }
    }

    private fun errorOf(body: String, code: Int): String =
        runCatching { JSONObject(body).getJSONObject("error").getString("message") }.getOrNull() ?: "HTTP $code"

    /** Redirect code -> long-lived token -> Instagram account. Returns (username). Needs INSTAGRAM_APP_SECRET. */
    suspend fun completeLogin(code: String): String = withContext(Dispatchers.IO) {
        val secret = BuildConfig.INSTAGRAM_APP_SECRET
        check(secret.isNotBlank()) { "INSTAGRAM_APP_SECRET is missing in local.properties" }
        val enc = { s: String -> java.net.URLEncoder.encode(s, "UTF-8") }
        val short = getJson(
            "$GRAPH/oauth/access_token?client_id=$APP_ID&redirect_uri=${enc(REDIRECT_URI)}&client_secret=${enc(secret)}&code=${enc(code)}"
        ).getString("access_token")
        val long = runCatching {
            getJson("$GRAPH/oauth/access_token?grant_type=fb_exchange_token&client_id=$APP_ID&client_secret=${enc(secret)}&fb_exchange_token=${enc(short)}")
                .getString("access_token")
        }.getOrDefault(short)
        val pages = getJson("$GRAPH/me/accounts?fields=instagram_business_account%7Bid,username%7D&access_token=${enc(long)}")
            .getJSONArray("data")
        for (i in 0 until pages.length()) {
            val ig = pages.getJSONObject(i).optJSONObject("instagram_business_account") ?: continue
            val name = ig.optString("username", "instagram")
            InstagramSession.save(long, ig.getString("id"), name)
            return@withContext name
        }
        error("No Instagram professional account is linked to this Facebook login")
    }

    /**
     * Downloads the Short, publishes it as a Reel. [shareToFeed] true = it also shows on the profile feed
     * (the "post" choice); false = Reels tab only.
     */
    suspend fun uploadShort(
        context: Context,
        qualities: List<VideoQuality>,
        caption: String,
        shareToFeed: Boolean,
        onStatus: (String) -> Unit
    ) = withContext(Dispatchers.IO) {
        val token = InstagramSession.token ?: error("Instagram is not connected")
        val igId = InstagramSession.igUserId ?: error("Instagram is not connected")
        val dir = File(context.cacheDir, "instagram").apply { mkdirs() }
        val out = File(dir, "upload_${System.currentTimeMillis()}.mp4")
        try {
            onStatus("Downloading video")
            fetchVideo(qualities, dir, out)
            onStatus("Uploading to Instagram")
            val create = http.newCall(
                Request.Builder().url("$GRAPH/$igId/media").post(
                    FormBody.Builder()
                        .add("media_type", "REELS")
                        .add("upload_type", "resumable")
                        .add("caption", caption)
                        .add("share_to_feed", shareToFeed.toString())
                        .add("access_token", token).build()
                ).build()
            ).execute().use { r ->
                val body = r.body?.string().orEmpty()
                if (!r.isSuccessful) error(errorOf(body, r.code))
                JSONObject(body).getString("id")
            }
            http.newCall(
                Request.Builder().url("$RUPLOAD/$create")
                    .header("Authorization", "OAuth $token")
                    .header("offset", "0")
                    .header("file_size", out.length().toString())
                    .post(out.asRequestBody("application/octet-stream".toMediaType())).build()
            ).execute().use { r ->
                val body = r.body?.string().orEmpty()
                if (!r.isSuccessful) error(errorOf(body, r.code))
            }
            onStatus("Instagram is processing")
            var finished = false
            repeat(60) {
                if (finished) return@repeat
                val st = getJson("$GRAPH/$create?fields=status_code&access_token=$token").optString("status_code")
                when (st) {
                    "FINISHED" -> finished = true
                    "ERROR", "EXPIRED" -> error("Instagram rejected the video ($st)")
                    else -> delay(3000)
                }
            }
            check(finished) { "Instagram took too long to process the video" }
            http.newCall(
                Request.Builder().url("$GRAPH/$igId/media_publish").post(
                    FormBody.Builder().add("creation_id", create).add("access_token", token).build()
                ).build()
            ).execute().use { r ->
                val body = r.body?.string().orEmpty()
                if (!r.isSuccessful) error(errorOf(body, r.code))
            }
        } finally {
            dir.listFiles()?.forEach { it.delete() }
        }
    }

    private fun download(url: String, to: File) {
        http.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) error("Download failed (HTTP ${r.code})")
            r.body!!.byteStream().use { i -> to.outputStream().use { o -> i.copyTo(o) } }
        }
    }

    private fun fetchVideo(qualities: List<VideoQuality>, dir: File, out: File) {
        val usable = qualities.filter { !it.isLive && !it.isHdr && it.isMp4Container && !it.isDASH }
        val tall = { q: VideoQuality -> q.height.takeIf { it > 0 } ?: q.resolution.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val progressive = usable.filter { it.audioUrl == null && tall(it) <= 1080 }.maxByOrNull(tall)
        if (progressive != null) {
            download(progressive.url, out); return
        }
        val split = usable.filter { it.audioUrl != null && it.isMp4DownloadCompatible && tall(it) <= 1080 }.maxByOrNull(tall)
            ?: error("No MP4 stream available for this Short")
        val v = File(dir, "v.mp4"); val a = File(dir, "a.m4a")
        download(split.url, v); download(split.audioUrl!!, a)
        mux(v, a, out)
    }

    private fun mux(video: File, audio: File, out: File) {
        val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val ve = MediaExtractor().apply { setDataSource(video.absolutePath) }
        val ae = MediaExtractor().apply { setDataSource(audio.absolutePath) }
        try {
            fun track(e: MediaExtractor, prefix: String): Int {
                for (i in 0 until e.trackCount) if (e.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith(prefix) == true) return i
                error("Missing $prefix track")
            }
            val vi = track(ve, "video/"); val ai = track(ae, "audio/")
            ve.selectTrack(vi); ae.selectTrack(ai)
            val vt = muxer.addTrack(ve.getTrackFormat(vi)); val at = muxer.addTrack(ae.getTrackFormat(ai))
            muxer.start()
            val buf = ByteBuffer.allocate(2 * 1024 * 1024)
            val info = MediaCodec.BufferInfo()
            for ((ex, t) in listOf(ve to vt, ae to at)) {
                while (true) {
                    buf.clear()
                    val n = ex.readSampleData(buf, 0)
                    if (n < 0) break
                    info.set(0, n, ex.sampleTime, if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                    muxer.writeSampleData(t, buf, info)
                    ex.advance()
                }
            }
            muxer.stop()
        } finally {
            runCatching { muxer.release() }; ve.release(); ae.release()
        }
    }
}

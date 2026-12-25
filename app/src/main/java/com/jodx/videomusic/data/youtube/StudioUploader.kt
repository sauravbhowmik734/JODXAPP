package com.jodx.videomusic.data.youtube

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.jodx.videomusic.data.SessionManager
import com.jodx.videomusic.util.KLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONObject
import java.util.UUID

/** Who may watch the upload. Names match what YouTube Studio's `privacy` field takes. */
enum class UploadVisibility(val wire: String) {
    PUBLIC("PUBLIC"),
    UNLISTED("UNLISTED"),
    PRIVATE("PRIVATE"),
}

/** Everything the Add details page collects. */
data class UploadDraft(
    val uri: Uri,
    val title: String,
    val description: String = "",
    val visibility: UploadVisibility = UploadVisibility.PUBLIC,
    /** "Made for kids" answer. YouTube refuses an upload that leaves it unset. */
    val madeForKids: Boolean = false,
    val isShort: Boolean = false,
    val tags: List<String> = emptyList(),
    val allowComments: Boolean = true,
    val containsAiContent: Boolean = false,
    val paidPromotion: Boolean = false,
    /** A custom thumbnail (a JPEG file or content uri); null keeps YouTube's own pick. */
    val thumbnailUri: Uri? = null,
)

sealed interface UploadResult {
    data class Done(val videoId: String) : UploadResult
    data class Failed(val reason: String) : UploadResult
}

/**
 * Uploads a video the way YouTube Studio's web page does: a resumable upload
 * to upload.youtube.com, then `upload/createvideo` to turn the bytes into a
 * video with its metadata.
 *
 * UNVERIFIED. These endpoints are not a public API and this was written
 * without being able to probe them live (no network in the build session).
 * Per CLAUDE.md: probe on a real account before shipping, and expect field
 * names below to need adjusting. Every failure is reported through
 * [UploadResult.Failed] with the HTTP status, never thrown, so the UI can show
 * a real reason instead of crashing or claiming success.
 */
internal class StudioUploader(
    private val context: Context,
    private val http: YouTubeHttp,
    private val webApi: WebApi,
    private val sessionManager: SessionManager,
) {
    suspend fun upload(
        draft: UploadDraft,
        channelId: String,
        onProgress: (Float) -> Unit,
    ): UploadResult = withContext(Dispatchers.IO) {
        val session = sessionManager.captureSession()
            ?: return@withContext UploadResult.Failed("Sign in to upload")
        try {
            val resolver = context.contentResolver
            val mime = resolver.getType(draft.uri) ?: "video/*"
            val size = resolver.query(draft.uri, arrayOf(OpenableColumns.SIZE), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getLong(0) else -1L } ?: -1L
            if (size <= 0) return@withContext UploadResult.Failed("Could not read the video file")

            val frontendId = "innertube_studio:${UUID.randomUUID()}:0"

            // 1) Start the resumable session.
            val startBody = JSONObject()
                .put("frontendUploadId", frontendId)
                .put("deprecatedProjectId", "youtube_rrs")
                .put("skipTranscode", false)
                .put("protocolVersion", "0.8")
                .put("title", draft.title)
                .toString().toRequestBody("application/json".toMediaType())
            val startReq = Request.Builder()
                .url("https://upload.youtube.com/upload/studio")
                .post(startBody)
                .header("User-Agent", BROWSER_USER_AGENT)
                .header("Origin", "https://studio.youtube.com")
                .header("X-Goog-Upload-Command", "start")
                .header("X-Goog-Upload-Protocol", "resumable")
                .header("X-Goog-Upload-Header-Content-Length", size.toString())
                .header("X-Goog-Upload-Header-Content-Type", mime)
                .authenticate(session, "https://studio.youtube.com")
                .build()
            val uploadUrl = http.okHttpClient.newCall(startReq).execute().use { r ->
                if (!r.isSuccessful) {
                    return@withContext UploadResult.Failed("Upload could not start (HTTP ${r.code})")
                }
                r.header("X-Goog-Upload-URL")
            } ?: return@withContext UploadResult.Failed("Upload could not start (no upload URL)")

            // 2) Send the bytes, reporting progress.
            val fileBody = object : RequestBody() {
                override fun contentType() = mime.toMediaTypeOrNull()
                override fun contentLength() = size
                override fun writeTo(sink: BufferedSink) {
                    resolver.openInputStream(draft.uri)!!.use { input ->
                        val buf = ByteArray(64 * 1024)
                        var sent = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            sink.write(buf, 0, n)
                            sent += n
                            onProgress((sent.toFloat() / size).coerceIn(0f, 1f))
                        }
                    }
                }
            }
            val sendReq = Request.Builder()
                .url(uploadUrl)
                .post(fileBody)
                .header("User-Agent", BROWSER_USER_AGENT)
                .header("X-Goog-Upload-Command", "upload, finalize")
                .header("X-Goog-Upload-Offset", "0")
                .build()
            // A video is large; the shared client's 30s budget is for small JSON.
            val longClient = http.okHttpClient.newBuilder()
                .callTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS)
                .writeTimeout(5, java.util.concurrent.TimeUnit.MINUTES)
                .readTimeout(5, java.util.concurrent.TimeUnit.MINUTES)
                .build()
            val scottyId = longClient.newCall(sendReq).execute().use { r ->
                if (!r.isSuccessful) {
                    return@withContext UploadResult.Failed("Upload failed (HTTP ${r.code})")
                }
                JSONObject(r.body?.string().orEmpty()).optString("scottyResourceId")
                    .takeIf { it.isNotBlank() }
            } ?: return@withContext UploadResult.Failed("Upload finished but YouTube returned no file id")

            // 3) Create the video from the uploaded bytes.
            val metadata = JSONObject()
                .put("title", JSONObject().put("newTitle", draft.title))
                .put("description", JSONObject().put("newDescription", draft.description))
                .put("privacy", JSONObject().put("newPrivacy", draft.visibility.wire))
                .put("draftState", JSONObject().put("isControlledByDraftState", false))
                .put("selfDeclaredMadeForKids", JSONObject().put("newMfk", if (draft.madeForKids) "MFK_MADE_FOR_KIDS" else "MFK_NOT_MADE_FOR_KIDS"))
                .put("commentOptions", JSONObject().put("newAllowComments", draft.allowComments))
            val createBody = JSONObject()
                .put("channelId", channelId)
                .put("resourceId", JSONObject().put("scottyResourceId", JSONObject().put("id", scottyId)))
                .put("frontendUploadId", frontendId)
                .put("initialMetadata", metadata)
                .put("context", webApi.webContext())
                .toString().toRequestBody("application/json".toMediaType())
            val createReq = Request.Builder()
                .url("https://studio.youtube.com/youtubei/v1/upload/createvideo?alt=json&prettyPrint=false")
                .post(createBody)
                .header("User-Agent", BROWSER_USER_AGENT)
                .header("Origin", "https://studio.youtube.com")
                .header("X-Origin", "https://studio.youtube.com")
                .authenticate(session, "https://studio.youtube.com")
                .build()
            http.okHttpClient.newCall(createReq).execute().use { r ->
                val raw = r.body?.string().orEmpty()
                if (!r.isSuccessful) {
                    return@withContext UploadResult.Failed("Could not create the video (HTTP ${r.code})")
                }
                val id = JSONObject(raw).optString("videoId")
                if (id.isBlank()) UploadResult.Failed("YouTube accepted the file but returned no video id")
                else {
                    // The video exists now; a thumbnail that will not apply must not
                    // turn a finished upload into a failure.
                    draft.thumbnailUri?.let { applyThumbnail(session, id, it) }
                    UploadResult.Done(id)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            KLog.e(YOUTUBE_TAG, "Upload failed", e)
            UploadResult.Failed(e.message ?: "Upload failed")
        }
    }

    /**
     * Sets the custom thumbnail the way Studio's video page does: a
     * `video_manager/metadata_update` carrying the image as a data URL.
     *
     * UNVERIFIED, like the rest of this class: written without being able to
     * probe it live. Best effort, failures are logged and swallowed.
     */
    private fun applyThumbnail(session: com.jodx.videomusic.data.YouTubeSession, videoId: String, uri: Uri) {
        try {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return
            if (bytes.isEmpty() || bytes.size > 2 * 1024 * 1024) return
            val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
            val dataUrl = "data:$mime;base64," + android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
            val body = JSONObject()
                .put("encryptedVideoId", videoId)
                .put("videoReadyMetadata", JSONObject().put("customThumbnail", JSONObject().put("imageDataUrl", dataUrl)))
                .put("context", webApi.webContext())
                .toString().toRequestBody("application/json".toMediaType())
            val req = Request.Builder()
                .url("https://studio.youtube.com/youtubei/v1/video_manager/metadata_update?alt=json&prettyPrint=false")
                .post(body)
                .header("User-Agent", BROWSER_USER_AGENT)
                .header("Origin", "https://studio.youtube.com")
                .header("X-Origin", "https://studio.youtube.com")
                .authenticate(session, "https://studio.youtube.com")
                .build()
            http.okHttpClient.newCall(req).execute().use { r ->
                if (!r.isSuccessful) KLog.e(YOUTUBE_TAG, "Thumbnail not applied (HTTP ${r.code})")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            KLog.e(YOUTUBE_TAG, "Thumbnail not applied", e)
        }
    }
}

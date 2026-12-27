package com.jodx.videomusic.data

import com.jodx.videomusic.util.KLog

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.jodx.videomusic.service.DownloadService
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

enum class DownloadStatus {
    NOT_DOWNLOADED,

    /** Accepted and waiting for the worker; downloads run one at a time. */
    QUEUED,
    DOWNLOADING,
    DOWNLOADED,
    FAILED,
    LOCAL_ORIGINAL,
    PAUSED
}

/**
 * One queued or in-flight download, of either media type.
 *
 * Music carries its originating [Song] so completion can reuse it verbatim;
 * video has no equivalent domain object to preserve, so the display fields on
 * the request itself are the whole story.
 *
 * [qualityLabel] is the video quality the user picked in the download sheet
 * (null = the stored default). It lives on the request so retries — which
 * re-resolve stream URLs from scratch — keep honoring the original choice.
 *
 * Serializable because a failed request is written to disk
 * ([FailedDownloadStore]) and retried after a restart. That freezes the field
 * names here and the [DownloadMediaType] constant names.
 */
@kotlinx.serialization.Serializable
data class DownloadRequest(
    val id: String,
    val title: String,
    val subtitle: String,
    val type: DownloadMediaType,
    val thumbnailUrl: String? = null,
    val durationMs: Long = 0,
    val song: Song? = null,
    val qualityLabel: String? = null,
    /** The HDR rendition of [qualityLabel] was picked in the download sheet. */
    val hdr: Boolean = false,
    /**
     * The caption tracks picked in the download sheet, as
     * [DownloadedCaptionStore.keyOf] keys. Null where nobody was asked (a
     * playlist, a download started without the sheet) and the likely ones are
     * kept; empty means the user chose none.
     */
    val captionKeys: Set<String>? = null,
    /**
     * The music quality picked in the download sheet, one of
     * `ThemePreferences.DOWNLOAD_MUSIC_QUALITY_*`. Null defers to the stored
     * default when the transfer starts.
     */
    val audioQuality: String? = null,
    /** Whether to fetch and keep lyrics. Null defers to the stored default. */
    val saveLyrics: Boolean? = null,
    /** Also copy the finished file out to the phone (the Save button), not just keep it in the app. */
    val saveToDevice: Boolean = false,
    /** The audio of a video, which has its own save folder. */
    val fromVideo: Boolean = false,
    /**
     * The soundtrack picked in the video download sheet, as a
     * [YouTubeAudioTrack.id] ("de.3"). Null keeps the original, which is what
     * every download did before a video could carry dubs. On a video request
     * it replaces the audio half of the pair before the remux; on a music
     * request (a video saved as audio only) it is the file that is saved. Kept
     * as the id rather than a URL because every attempt re-resolves, and
     * googlevideo URLs expire.
     */
    val audioTrackId: String? = null,
    /**
     * Keep the finished download inside the app. False only together with
     * [saveToDevice]: the file is copied to the phone once everything has
     * finished and the app copy is then removed.
     */
    val keepInApp: Boolean = true
) {
    val isVideo: Boolean get() = type == DownloadMediaType.VIDEO
}

/** What the music download sheet settled on for one song or one playlist. */
data class MusicDownloadOptions(
    val quality: String,
    val saveLyrics: Boolean
)

/** One quality a song can be downloaded at. [contentLength] is the audio alone. */
data class DownloadAudioFormat(
    val quality: String,
    val bitrate: Int,
    val contentLength: Long?
)

data class DownloadProgress(
    val songId: String,
    val request: DownloadRequest,
    val progress: Float, // 0.0 to 1.0
    val status: DownloadStatus,
    val bytesDownloaded: Long = 0,
    val totalBytes: Long = 0,
    /**
     * The bytes have arrived and the file is being put together: the remux for
     * a video, tags and companions for a song. It carries no byte counts, which
     * is exactly how the stream-resolution leg looks, so without this the tail
     * of every download read "Preparing" at ninety percent.
     */
    val finishing: Boolean = false,
    /** Smoothed transfer speed in bytes per second; 0 when unknown. */
    val speedBytesPerSec: Long = 0L,
    /**
     * While a video finishes, its downloaded video and audio files are complete
     * and can already be played together; these are their paths.
     */
    val previewVideoPath: String? = null,
    val previewAudioPath: String? = null
)

/** v1.57: live state of one download thread (connection), for the long-press popup. */
data class DownloadThreadStat(
    /** "video" / "audio" / "music": which stream this thread belongs to. */
    val role: String,
    /** 1-based thread number. */
    val number: Int,
    /** Bytes of the piece it is fetching right now. */
    val pieceGot: Long,
    val pieceSize: Long,
    /** All bytes this thread has fetched for this stream. */
    val doneBytes: Long,
    /** Pieces this thread has finished. */
    val piecesDone: Int,
    val finished: Boolean,
    /** v1.58: this thread's own speed, bytes per second. */
    val speedBps: Long = 0L
)

/** v1.58: everything the connections popup draws for one stream. */
data class DownloadRangeStat(
    /** Byte the connection is writing now (offset in the file). */
    val pos: Long,
    /** Bytes still missing in this connection's range. */
    val left: Long,
    val speedBps: Long,
    /** A connection is on it right now. */
    val active: Boolean
)

data class DownloadStreamView(
    val role: String,
    /** v1.59: ranges still downloading, sorted by file position; finished ones drop out. */
    val ranges: List<DownloadRangeStat>,
    /** Small grid boxes over the whole file: 0..1 filled. */
    val cells: List<Float>,
    /** Which grid boxes a thread is fetching right now. */
    val activeCells: List<Boolean>,
    val limit: Int,
    val totalBytes: Long
)

/** A completed video download. */
data class DownloadedVideo(
    val id: String,
    val title: String,
    val channelName: String,
    val uri: Uri,
    val thumbnailUrl: String? = null,
    val durationMs: Long = 0,
    val quality: String? = null
)

/**
 * Owns download state for the whole process.
 *
 * This is a singleton on purpose. Every consumer used to construct its own
 * instance, and since all download state lives in per-instance StateFlows, the
 * instances never agreed: starting a download from the home screen updated the
 * home ViewModel's copy while the Downloads screen watched the player
 * ViewModel's, so the transfer was invisible there and the finished song only
 * turned up after an app restart. One instance means one set of flows and one
 * source of truth.
 *
 * The constructor is private so that failure mode cannot be reintroduced by
 * calling `DownloadRepository(context)` again.
 */
class DownloadRepository private constructor(private val context: Context) {
    companion object {
        private const val TAG = "DownloadRepository"

        /**
         * Attempts per download. Each one re-resolves the stream URL, which is
         * what actually rescues an expired googlevideo link.
         */
        private const val MAX_ATTEMPTS = 6
        private const val RETRY_BACKOFF_MS = 2_000L
        private const val BUFFER_SIZE = 8192
        private const val DOWNLOAD_ARTWORK_SIZE_PX = 1024
        private const val DOWNLOAD_ARTWORK_JPEG_QUALITY = 92

        // Ranged-request chunk size. Bounded ranges are served at full CDN
        // speed where an open-ended request is paced to the media bitrate.
        private const val DOWNLOAD_CHUNK_BYTES = 10L * 1024 * 1024

        /** Below this a file is fetched over one connection; splitting it would only add round trips. */
        private const val MIN_SEGMENTED_BYTES = 1L * 1024 * 1024

        /** How long a download sheet waits to learn a file's size before offering the download without it. */
        private const val SIZE_PROBE_TIMEOUT_MS = 8_000L

        /** How long a finished download stays visible in the progress list. */
        private const val COMPLETION_LINGER_MS = 1_500L

        @Volatile
        private var INSTANCE: DownloadRepository? = null

        /**
         * The process-wide instance. Always built against the application
         * context so holding it from a Service or ViewModel cannot leak an
         * Activity.
         */
        fun getInstance(context: Context): DownloadRepository =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: DownloadRepository(context.applicationContext).also {
                    INSTANCE = it
                    it.resumePendingDownloads()
                }
            }
    }

    private val client = OkHttpClient.Builder()
        .addInterceptor { chain ->
            if (ThemePreferences.isLocalOnly(context)) {
                throw java.io.IOException("Local only mode is on: network disabled")
            }
            chain.proceed(chain.request())
        }
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private val youtubeRepository = YouTubeRepository(context)
    private val lyricsRepository = LyricsRepository(context)
    private val notificationHelper = DownloadNotificationHelper(context)
    private val storage = DownloadStorage(context)

    val playlistStore = DownloadedPlaylistStore(context)

    suspend fun rememberDownloadedPlaylist(id: String, title: String, artworkUrl: String?, songs: List<Song>): Boolean {
        val downloadedIds = downloadedSongs.value.mapTo(hashSetOf()) { it.id }
        // Downloaded files are LOCAL for playback, but are not device originals.
        // Persist their YouTube identity so deleting a file cannot resurrect its URI.
        val snapshot = DownloadedPlaylist(id, title, artworkUrl, songs.map { song ->
            if (song.id in downloadedIds) song.copy(source = SongSource.YOUTUBE, uri = null)
            else song
        })
        return try {
            playlistStore.remember(snapshot)
            true
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Exception) {
            KLog.e(TAG, "Cannot retain downloaded playlist", error)
            false
        }
    }

    /**
     * Forget playlist snapshots with nothing left on the device.
     *
     * Deleting tracks one at a time used to leave the playlist behind as a
     * permanent "0 downloaded" card: the store only ever gained entries, so the
     * shell outlived everything it described and there was no control anywhere
     * that removed it.
     *
     * **A playlist still being fetched is not an orphan**, and that is the
     * whole difficulty: between accepting a playlist download and its first
     * file landing, a snapshot legitimately has nothing to show, and a prune
     * that only counted files would delete the record of the download that was
     * in progress. Anything still in flight or still queued holds its playlist
     * open.
     */
    private fun pruneEmptyDownloadedPlaylists() {
        repositoryScope.launch {
            val downloads = _downloadedSongs.value
            val pending = _downloadingIds.value +
                _downloadQueue.value.mapTo(hashSetOf()) { it.id }
            val orphans = playlistStore.playlists.value
                .filter { it.isOrphaned(downloads, pending) }
                .mapTo(hashSetOf()) { it.id }
            if (orphans.isEmpty()) return@launch
            try {
                playlistStore.forget(orphans)
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                KLog.e(TAG, "Cannot forget empty downloaded playlists", error)
            }
        }
    }

    private val downloadsFile = File(context.filesDir, "downloaded_songs_metadata.json")
    private val videosFile = File(context.filesDir, "downloaded_videos_metadata.json")

    /**
     * Scope for work that outlives a single call, currently only the one-time
     * storage migration. Repository instances are never explicitly disposed, so
     * this deliberately has no cancellation hook.
     */
    private val repositoryScope =
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

    private val _downloadedSongs = MutableStateFlow<List<Song>>(emptyList())
    val downloadedSongs: StateFlow<List<Song>> = _downloadedSongs.asStateFlow()

    private val _downloadingIds = MutableStateFlow<Set<String>>(emptySet())
    val downloadingIds: StateFlow<Set<String>> = _downloadingIds.asStateFlow()

    // Real-time progress tracking for each active download
    private val _downloadProgress = MutableStateFlow<Map<String, DownloadProgress>>(emptyMap())
    val downloadProgress: StateFlow<Map<String, DownloadProgress>> = _downloadProgress.asStateFlow()

    // v1.57: per download id -> per role -> thread list.
    private val _threadStats = MutableStateFlow<Map<String, Map<String, DownloadStreamView>>>(emptyMap())
    val threadStats: StateFlow<Map<String, Map<String, DownloadStreamView>>> = _threadStats.asStateFlow()

    private fun publishThreads(id: String, role: String, list: DownloadStreamView) {
        _threadStats.update { all ->
            val forId = (all[id] ?: emptyMap()).toMutableMap()
            forId[role] = list
            all + (id to forId)
        }
    }

    private val captionStore = DownloadedCaptionStore(context)

    private val _downloadedVideos = MutableStateFlow<List<DownloadedVideo>>(emptyList())
    val downloadedVideos: StateFlow<List<DownloadedVideo>> = _downloadedVideos.asStateFlow()

    // Requests accepted but not yet started. Downloads run serially, so this is
    // the real backlog rather than a snapshot of a batch.
    private val _downloadQueue = MutableStateFlow<List<DownloadRequest>>(emptyList())
    val downloadQueue: StateFlow<List<DownloadRequest>> = _downloadQueue.asStateFlow()

    /** Guards queue mutations so enqueue and drain agree. */
    private val queueMutex = kotlinx.coroutines.sync.Mutex()

    private val workerLock = Any()

    @Volatile
    private var workerRunning = false

    /** Every transfer running right now, by download id; cancelled per download. */
    private val activeJobs = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Job>()

    /** Per download, per stream role: [bytes so far, total bytes]. A video's two streams run together and add up. */
    private val streamStats =
        java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.ConcurrentHashMap<String, LongArray>>()

    private fun setStreamStat(id: String, role: String, got: Long, total: Long) {
        streamStats.computeIfAbsent(id) { java.util.concurrent.ConcurrentHashMap() }[role] = longArrayOf(got, total)
    }

    /** Report one stream's progress as part of the whole download (all its streams together). */
    private fun reportStream(request: DownloadRequest, role: String, got: Long, total: Long, from: Float, to: Float) {
        setStreamStat(request.id, role, got, total)
        var done = 0L
        var all = 0L
        streamStats[request.id]?.values?.forEach { done += it[0]; all += it[1] }
        val fraction = if (all > 0) from + (done.toFloat() / all) * (to - from) else from + (to - from) / 2f
        updateProgress(request, fraction, DownloadStatus.DOWNLOADING, done, all)
    }

    private class SpeedState(var bytes: Long, var atMs: Long, var ema: Double, var emitMs: Long)
    private val speedStates = java.util.concurrent.ConcurrentHashMap<String, SpeedState>()
    private val previewFiles = java.util.concurrent.ConcurrentHashMap<String, Pair<String, String?>>()

    private val segmentDispatcher = java.util.concurrent.Executors.newCachedThreadPool { r ->
        Thread(r, "jodx-dl-seg").apply { isDaemon = true }
    }.asCoroutineDispatcher()

    /** One HTTP/1.1 connection per parallel request, so N workers really are N sockets. */
    private val segmentClient: OkHttpClient by lazy {
        client.newBuilder()
            .protocols(listOf(okhttp3.Protocol.HTTP_1_1))
            .connectionPool(okhttp3.ConnectionPool(48, 2, TimeUnit.MINUTES))
            // v1.61 (Vega): a connection silent for 20 s is dropped and retried.
            .readTimeout(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    // Track active download calls for cancellation. Concurrent because
    // downloads run on Dispatchers.IO while cancellation arrives from the main
    // thread; a plain LinkedHashMap here was a data race.
    private val activeDownloadCalls =
        java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.CopyOnWriteArraySet<okhttp3.Call>>()

    private fun registerCall(id: String, call: okhttp3.Call) {
        activeDownloadCalls.computeIfAbsent(id) { java.util.concurrent.CopyOnWriteArraySet() }.add(call)
    }

    private fun unregisterCall(id: String, call: okhttp3.Call) {
        activeDownloadCalls[id]?.remove(call)
    }

    private fun cancelCalls(id: String) {
        activeDownloadCalls[id]?.forEach { it.cancel() }
    }
    private val pausedRequests = java.util.concurrent.ConcurrentHashMap<String, DownloadRequest>()
    // v1.78: partial files live in filesDir, not cacheDir. The system and the
    // "clear cache" button are free to wipe cacheDir, which threw away every
    // half-finished download the moment the app was swiped from recents.
    private val checkpoints = DownloadCheckpoints(
        File(context.filesDir, "download_checkpoints").also { target ->
            val old = File(context.cacheDir, "download_checkpoints")
            if (old.exists() && !target.exists()) runCatching { old.renameTo(target) }
        }
    )
    private val failedStore = FailedDownloadStore(context)

    /** Queued and running downloads, kept so they carry on after the process dies. */
    private val pendingStore = FailedDownloadStore(context, "pending_downloads.json")

    /** Downloads the user paused on purpose; they come back paused, not running. */
    private val pausedStore = FailedDownloadStore(context, "paused_downloads.json")

    /** True while [resumePendingDownloads] is still putting the saved queue back. */
    val restoringDownloads = java.util.concurrent.atomic.AtomicBoolean(false)

    private val scanPrefs = context.getSharedPreferences("ivor_music_theme_prefs", Context.MODE_PRIVATE)

    // Strong reference on purpose: SharedPreferences holds listeners weakly.
    private val scanPrefsListener =
        android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "manual_scan_enabled" || key == null) {
                repositoryScope.launch { recoverOrphanedDownloads() }
            }
        }

    private val recoverMutex = Any()

    init {
        // Turning High Compatibility Scanning on brings JODX's own downloads
        // back straight away, without waiting for the next launch.
        scanPrefs.registerOnSharedPreferenceChangeListener(scanPrefsListener)
    }

    init {
        // v1.78: anything that was started but never published belongs to a
        // download that was cut off. Remove it before the library loads or the
        // scanner runs, so a half-written file is never adopted as a song.
        runCatching { storage.sweepUnpublished() }
        runCatching {
            context.cacheDir.listFiles { f ->
                f.name.startsWith("mkv_") || f.name.startsWith("mp4_") || f.name.startsWith("koda_cover_")
            }?.forEach { it.delete() }
        }
        // Read whatever is on disk right away so consumers that touch
        // downloadedSongs.value immediately (MusicService does) are not racing
        // an empty list, then migrate in the background and reload.
        loadDownloadedSongs()
        loadDownloadedVideos()
        restoreFailedDownloads()
        repositoryScope.launch {
            if (DownloadMigration.migrateIfNeeded(context)) {
                loadDownloadedSongs()
            }
            moveSharedArtworkOutOfGallery()
            // Also on launch, not only on delete. These files are user-visible
            // now, so a playlist can be emptied from the Files app without this
            // process running at all, and installations that predate the prune
            // carry the shells the store used to accumulate. Nothing is in
            // flight this early, so anything empty here is genuinely orphaned.
            //
            // After the migration rather than beside it: a reload can put songs
            // back into the list, and pruning first would forget a playlist for
            // files that were about to reappear under their new paths.
            pruneEmptyDownloadedPlaylists()
            recoverOrphanedDownloads()
        }
    }

    private fun isLiveFileUri(uri: Uri): Boolean =
        uri.scheme == "file" && uri.path?.let { File(it).exists() } == true

    /**
     * High Compatibility Scanning: re-adopt JODX's own files.
     *
     * The downloads index lives in app storage, so clearing data wipes it while
     * the files stay in Download/JODX/{Music,Video}. With High Compatibility
     * Scanning on (and all-files access granted) those two folders - and only
     * those - are read straight from disk, bypassing MediaStore, and any file
     * the index does not know is added back. Other videos or songs on the
     * device are never touched.
     */
    private fun recoverOrphanedDownloads(force: Boolean = false) { synchronized(recoverMutex) {
        try {
            val enabled = scanPrefs.getBoolean("manual_scan_enabled", false)
            if (!enabled && !force) return
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R &&
                !android.os.Environment.isExternalStorageManager()
            ) return

            val root = File(
                android.os.Environment.getExternalStoragePublicDirectory(
                    android.os.Environment.DIRECTORY_DOWNLOADS
                ),
                "JODX"
            )

            // Music
            val musicExt = setOf("m4a", "mp3", "aac", "opus", "ogg", "flac", "wav", "weba")
            val videoExt = setOf("mp4", "mkv", "webm", "mov", "3gp")
            val marker = DownloadStorage.FILE_MARKER.trim()

            // JODX's own folders, plus any file anywhere on the device whose
            // name carries the JODX marker (moved or copied out of Download/JODX).
            val found = mutableListOf<File>()
            File(root, DownloadMediaType.MUSIC.folderName).listFiles()?.let { found += it }
            File(root, DownloadMediaType.VIDEO.folderName).listFiles()?.let { found += it }
            try {
                android.os.Environment.getExternalStorageDirectory()
                    .walkTopDown()
                    .maxDepth(10)
                    .onEnter { dir -> dir.name != "Android" && !dir.name.startsWith(".") }
                    .filter { it.isFile && it.name.contains(marker) }
                    .forEach { found += it }
            } catch (_: Exception) {
            }
            val candidates = found
                .filter { it.isFile && it.length() > 0 }
                .distinctBy { it.absolutePath }
            val musicFiles = candidates.filter { it.extension.lowercase() in musicExt }
            if (musicFiles.isNotEmpty()) {
                val live = storage.listExisting(DownloadMediaType.MUSIC)
                val known = _downloadedSongs.value.mapNotNull { song ->
                    song.uri?.let { live[it] ?: it.lastPathSegment }
                }.toSet()
                val knownPaths = _downloadedSongs.value.mapNotNull { it.uri?.path }.toSet()
                val added = mutableListOf<Song>()
                for (file in musicFiles) {
                    if (file.name in known || file.absolutePath in knownPaths) continue
                    val retriever = android.media.MediaMetadataRetriever()
                    var title: String? = null
                    var artist: String? = null
                    var album: String? = null
                    var duration = 0L
                    try {
                        retriever.setDataSource(file.absolutePath)
                        title = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE)
                        artist = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST)
                        album = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ALBUM)
                        duration = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                            ?.toLongOrNull() ?: 0L
                    } catch (_: Exception) {
                    } finally {
                        try { retriever.release() } catch (_: Exception) {}
                    }
                    // File names are "Title - Artist"; use them when tags are empty.
                    val stem = file.nameWithoutExtension.removeSuffix(DownloadStorage.FILE_MARKER)
                    val split = stem.lastIndexOf(" - ")
                    val nameTitle = if (split > 0) stem.substring(0, split) else stem
                    val nameArtist = if (split > 0) stem.substring(split + 3) else ""
                    added += Song(
                        id = "recovered_" + Integer.toHexString(file.name.hashCode()),
                        title = title?.takeIf { it.isNotBlank() } ?: nameTitle,
                        artist = artist?.takeIf { it.isNotBlank() } ?: nameArtist,
                        album = album.orEmpty(),
                        duration = duration,
                        uri = Uri.fromFile(file),
                        source = SongSource.LOCAL,
                        filePath = file.absolutePath,
                        dateAdded = file.lastModified().takeIf { it > 0 }
                    )
                }
                if (added.isNotEmpty()) {
                    _downloadedSongs.value = _downloadedSongs.value + added
                    saveMetadata()
                }
            }

            // Video
            val videoFiles = candidates.filter { it.extension.lowercase() in videoExt }
            if (videoFiles.isNotEmpty()) {
                val live = storage.listExisting(DownloadMediaType.VIDEO)
                val known = _downloadedVideos.value.map { live[it.uri] ?: it.uri.lastPathSegment }.toSet()
                val knownPaths = _downloadedVideos.value.mapNotNull { it.uri.path }.toSet()
                val added = mutableListOf<DownloadedVideo>()
                for (file in videoFiles) {
                    if (file.name in known || file.absolutePath in knownPaths) continue
                    var duration = 0L
                    var height = 0
                    val retriever = android.media.MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(file.absolutePath)
                        duration = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                            ?.toLongOrNull() ?: 0L
                        height = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                            ?.toIntOrNull() ?: 0
                    } catch (_: Exception) {
                    } finally {
                        try { retriever.release() } catch (_: Exception) {}
                    }
                    val stem = file.nameWithoutExtension.removeSuffix(DownloadStorage.FILE_MARKER)
                    val split = stem.lastIndexOf(" - ")
                    added += DownloadedVideo(
                        id = "recovered_" + Integer.toHexString(file.name.hashCode()),
                        title = if (split > 0) stem.substring(0, split) else stem,
                        channelName = if (split > 0) stem.substring(split + 3) else "",
                        uri = Uri.fromFile(file),
                        thumbnailUrl = null,
                        durationMs = duration,
                        quality = height.takeIf { it > 0 }?.let { "${it}p" }
                    )
                }
                if (added.isNotEmpty()) {
                    _downloadedVideos.value = _downloadedVideos.value + added
                    saveVideoMetadata()
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            KLog.e(TAG, "Recovering downloads failed", e)
        }
    } }

    /**
     * Put the failures from the last run back in the progress list, then keep
     * the file following that list.
     *
     * Written straight into the map rather than through [updateProgress],
     * which would post a "download failed" notification for each one on every
     * launch. Anything that has arrived since - the file was fetched another
     * way - is no longer a failure and is dropped.
     *
     * The file is derived from the progress map rather than written at each
     * place a failure is made or cleared, so a retry, a cancel, a clear and a
     * later success all update it without having to remember to.
     */
    private fun restoreFailedDownloads() {
        val restored = failedStore.read()
            .filter { it.id.isNotBlank() && !isDownloadedOfType(it.id, it.type) }
            .distinctBy { it.id }
        if (restored.isNotEmpty()) {
            _downloadProgress.value = restored.associate { request ->
                request.id to DownloadProgress(request.id, request, 0f, DownloadStatus.FAILED)
            }
        }
        repositoryScope.launch {
            _downloadProgress
                .map { progress ->
                    progress.values
                        .filter { it.status == DownloadStatus.FAILED }
                        .map { it.request }
                }
                .distinctUntilChanged()
                .collect(failedStore::write)
        }
    }


    /**
     * v1.78: downloads survive the app being swiped from recents, the process
     * being killed, or the phone reclaiming memory. Everything queued or running
     * is written to disk as it changes (see below), and the next process puts it
     * back and carries on from the partial files in [checkpoints]. Only the
     * cancel button (or Stop all) removes a download for good.
     *
     * The saved lists are read BEFORE the writer starts, because the writer's
     * first emission is an empty map that would otherwise wipe them.
     */
    private fun resumePendingDownloads() {
        restoringDownloads.set(true)
        val pending = pendingStore.read()
            .filter { it.id.isNotBlank() && !isDownloadedOfType(it.id, it.type) }
            .distinctBy { it.id }
        val paused = pausedStore.read()
            .filter { it.id.isNotBlank() && !isDownloadedOfType(it.id, it.type) }
            .distinctBy { it.id }
        // A finished download whose process died before the cleanup, or a
        // cancelled one, leaves partial files nothing will ever resume.
        runCatching {
            val owned = (pending + paused).map { it.id }.toSet() +
                failedStore.read().map { it.id }.toSet()
            checkpoints.retainOnly(owned)
        }
        repositoryScope.launch {
            try {
                paused.forEach { request ->
                    pausedRequests[request.id] = request
                    updateProgress(request, 0f, DownloadStatus.PAUSED)
                }
                if (pending.isNotEmpty()) {
                    // A request that was failed or paused before the kill is no
                    // longer pending; the failed list already restored it.
                    enqueue(pending.filter { _downloadProgress.value[it.id]?.status != DownloadStatus.FAILED })
                }
            } finally {
                restoringDownloads.set(false)
            }
            _downloadProgress
                .map { progress ->
                    progress.values
                        .filter { it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING }
                        .map { it.request }
                        .sortedBy { it.id }
                }
                .distinctUntilChanged()
                .let { flow ->
                    launch { flow.collect(pendingStore::write) }
                }
            _downloadProgress
                .map { progress ->
                    progress.values
                        .filter { it.status == DownloadStatus.PAUSED }
                        .map { it.request }
                        .sortedBy { it.id }
                }
                .distinctUntilChanged()
                .let { flow ->
                    launch { flow.collect(pausedStore::write) }
                }
        }
    }

    /** True when anything is queued, running or waiting to be restored. */
    fun hasPendingWork(): Boolean =
        restoringDownloads.get() ||
            _downloadQueue.value.isNotEmpty() ||
            activeJobs.isNotEmpty() ||
            _downloadProgress.value.values.any {
                it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING
            }

    /**
     * v1.78: run blocking finishing work (mux, copy out) at background priority.
     * A video being watched while it finishes was fighting this work for the CPU
     * and the disk, which showed up as stutter and buffering.
     */
    private inline fun <T> atBackgroundPriority(block: () -> T): T {
        val tid = android.os.Process.myTid()
        val old = runCatching { android.os.Process.getThreadPriority(tid) }.getOrDefault(0)
        runCatching { android.os.Process.setThreadPriority(tid, android.os.Process.THREAD_PRIORITY_BACKGROUND) }
        try {
            return block()
        } finally {
            runCatching { android.os.Process.setThreadPriority(tid, old) }
        }
    }

    /**
     * Whether this exact media type is already downloaded.
     *
     * Music and video share an id namespace (both are YouTube video ids), so
     * the check has to be per-type: having the audio does not mean the user
     * already has the video. The queue's own id check still prevents the two
     * running at once, so they simply happen in sequence.
     */
    private fun isDownloadedOfType(id: String, type: DownloadMediaType): Boolean =
        when (type) {
            DownloadMediaType.MUSIC -> _downloadedSongs.value.any { it.id == id }
            DownloadMediaType.VIDEO -> _downloadedVideos.value.any { it.id == id }
        }

    /**
     * Hydrate from the metadata sidecar, dropping anything whose file is gone.
     *
     * Two entry shapes are accepted on purpose: `mediaUri` for downloads in
     * shared storage, and the legacy `localPath` for entries that have not been
     * migrated yet. Keeping both readable means the list works before, during
     * and after [DownloadMigration] runs.
     *
     * Existence is reconciled against MediaStore in a single query rather than
     * trusted, because these files are now user-visible and can be deleted from
     * the Files app behind our back.
     */
    private fun loadDownloadedSongs() {
        if (!downloadsFile.exists()) {
            _downloadedSongs.value = emptyList()
            return
        }

        try {
            val jsonArray = JSONArray(downloadsFile.readText())
            val liveUris = storage.listExisting(DownloadMediaType.MUSIC).keys
            val songs = mutableListOf<Song>()
            var prunedAny = false
            var backfilledAny = false
            var companionStateChanged = false
            // Entries written before downloads carried a timestamp get one
            // synthesized from their position: the array is in completion
            // order, so walking backwards from the metadata file's mtime keeps
            // their relative order while placing them all before any new
            // download. saveMetadata() below persists it, so this runs once.
            val backfillAnchor = downloadsFile.lastModified().takeIf { it > 0 }
                ?: System.currentTimeMillis()
            val entryCount = jsonArray.length()

            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.optJSONObject(i) ?: continue

                val mediaUri = obj.optString("mediaUri").takeIf { it.isNotBlank() }
                val legacyPath = obj.optString("localPath").takeIf { it.isNotBlank() }
                val storedArtUri = obj.optString("albumArtUri")
                    .takeIf(String::isNotBlank)
                    ?.let(Uri::parse)
                val storedLyricsUri = obj.optString("lyricsUri")
                    .takeIf(String::isNotBlank)
                    ?.let(Uri::parse)

                val uri: Uri? = when {
                    mediaUri != null -> Uri.parse(mediaUri).takeIf { it in liveUris }
                    legacyPath != null -> File(legacyPath).takeIf { it.exists() }?.let(Uri::fromFile)
                    else -> null
                }

                if (uri == null) {
                    listOfNotNull(storedArtUri, storedLyricsUri)
                        .filter(storage::isMusicCompanion)
                        .forEach(storage::delete)
                    prunedAny = true
                    continue
                }

                val artUrl = obj.optString("albumArtUrl").takeIf {
                    it.isNotBlank() && !obj.isNull("albumArtUrl")
                }?.takeIf { Uri.parse(it).scheme in setOf("http", "https") }
                val localArtUri = storedArtUri?.takeIf { it in liveUris }
                val lyricsUri = storedLyricsUri?.takeIf { it in liveUris }
                if (storedArtUri != null && localArtUri == null) companionStateChanged = true
                if (storedLyricsUri != null && lyricsUri == null) companionStateChanged = true
                val addedAt = obj.optLong("addedAt").takeIf { it > 0 } ?: run {
                    backfilledAny = true
                    backfillAnchor - (entryCount - i) * 1000L
                }
                songs.add(
                    Song(
                        id = obj.optString("id"),
                        title = obj.optString("title"),
                        artist = obj.optString("artist"),
                        album = obj.optString("album", ""),
                        duration = obj.optLong("duration"),
                        uri = uri,
                        albumArtUri = localArtUri ?: artUrl?.let(Uri::parse),
                        // A local companion must win before any network URL or
                        // artwork disappears exactly when the user goes offline.
                        thumbnailUrl = localArtUri?.toString() ?: artUrl,
                        source = SongSource.LOCAL,
                        lyricsUri = lyricsUri,
                        dateAdded = addedAt,
                        albumId = obj.optString("albumId").takeIf { it.isNotBlank() },
                        releaseYear = obj.optInt("releaseYear").takeIf { it in 1900..2099 },
                        releaseType = MusicReleaseType.entries.firstOrNull { it.name == obj.optString("releaseType") }
                    )
                )
            }

            _downloadedSongs.value = songs
            // Persist the pruned list so externally deleted files do not get
            // re-checked on every launch, and so backfilled timestamps stick.
            if (prunedAny || backfilledAny || companionStateChanged) saveMetadata()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            KLog.e(TAG, "Error loading downloads", e)
            _downloadedSongs.value = emptyList()
        }
    }

    /**
     * Older releases published one JPEG beside every M4A. Move those copies
     * off MediaStore on the I/O scope so Gallery loses them without making a
     * large offline library block app startup.
     */
    private fun moveSharedArtworkOutOfGallery() {
        _downloadedSongs.value.forEach { song ->
            val source = song.albumArtUri ?: return@forEach
            val privateArtwork = storage.moveSharedArtworkToPrivate(source, song.id)
                ?: return@forEach

            _downloadedSongs.value = _downloadedSongs.value.map { current ->
                if (current.id == song.id && current.albumArtUri == source) {
                    current.copy(
                        albumArtUri = privateArtwork,
                        thumbnailUrl = privateArtwork.toString()
                    )
                } else {
                    current
                }
            }
            // Persist each successful move. A process kill can at worst leave
            // later covers for the next launch, never a deleted URI in JSON.
            saveMetadata()
        }
    }

    /**
     * v1.78: write to a temp file, flush it to disk, then rename over the real
     * one. A kill in the middle of the old plain writeText left a half-written
     * index, which loaded as "no downloads at all".
     */
    private fun writeAtomically(target: File, text: String) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        java.io.FileOutputStream(tmp).use { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
            out.flush()
            out.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            target.delete()
            if (!tmp.renameTo(target)) throw java.io.IOException("Could not replace ${target.name}")
        }
    }

    private fun saveMetadata() {
        try {
            val jsonArray = JSONArray()
            _downloadedSongs.value.forEach { song ->
                val uri = song.uri ?: return@forEach
                val obj = JSONObject().apply {
                    put("id", song.id)
                    put("title", song.title)
                    put("artist", song.artist)
                    put("album", song.album)
                    song.albumId?.let { put("albumId", it) }
                    song.releaseYear?.let { put("releaseYear", it) }
                    song.releaseType?.let { put("releaseType", it.name) }
                    put("duration", song.duration)
                    // Private downloads are deliberately stored as file:// URIs
                    // under noBackupFilesDir/downloads. The old localPath shape remains
                    // only for pre-MediaStore entries awaiting migration.
                    if (uri.scheme == "file" &&
                        !storage.isPrivateDownload(uri, DownloadMediaType.MUSIC)
                    ) {
                        put("localPath", uri.path)
                    } else {
                        put("mediaUri", uri.toString())
                    }
                    song.thumbnailUrl?.takeIf { url ->
                        Uri.parse(url).scheme in setOf("http", "https")
                    }?.let { put("albumArtUrl", it) }
                    song.albumArtUri?.takeIf(storage::isMusicCompanion)?.let {
                        put("albumArtUri", it.toString())
                    }
                    song.lyricsUri?.let { put("lyricsUri", it.toString()) }
                    song.dateAdded?.let { put("addedAt", it) }
                }
                jsonArray.put(obj)
            }
            writeAtomically(downloadsFile, jsonArray.toString())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            KLog.e(TAG, "Error saving metadata", e)
        }
    }

    /** Load completed video downloads, reconciled against MediaStore. */
    private fun loadDownloadedVideos() {
        if (!videosFile.exists()) {
            _downloadedVideos.value = emptyList()
            return
        }

        try {
            val jsonArray = JSONArray(videosFile.readText())
            val liveUris = storage.listExisting(DownloadMediaType.VIDEO).keys
            val videos = mutableListOf<DownloadedVideo>()
            var prunedAny = false

            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.optJSONObject(i) ?: continue
                val uri = obj.optString("mediaUri").takeIf { it.isNotBlank() }
                    ?.let(Uri::parse)
                    ?.takeIf { it in liveUris || isLiveFileUri(it) }

                if (uri == null) {
                    // The file was removed outside JODX; its captions go with it.
                    obj.optString("id").takeIf { it.isNotBlank() }?.let(captionStore::delete)
                    prunedAny = true
                    continue
                }

                videos.add(
                    DownloadedVideo(
                        id = obj.optString("id"),
                        title = obj.optString("title"),
                        channelName = cleanChannelName(obj.optString("channelName")),
                        uri = uri,
                        thumbnailUrl = obj.optString("thumbnailUrl").takeIf { it.isNotBlank() },
                        durationMs = obj.optLong("durationMs"),
                        quality = obj.optString("quality").takeIf { it.isNotBlank() }
                    )
                )
            }

            _downloadedVideos.value = videos
            if (prunedAny) saveVideoMetadata()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            KLog.e(TAG, "Error loading video downloads", e)
            _downloadedVideos.value = emptyList()
        }
    }

    private fun saveVideoMetadata() {
        try {
            val jsonArray = JSONArray()
            _downloadedVideos.value.forEach { video ->
                jsonArray.put(
                    JSONObject().apply {
                        put("id", video.id)
                        put("title", video.title)
                        put("channelName", video.channelName)
                        put("mediaUri", video.uri.toString())
                        put("thumbnailUrl", video.thumbnailUrl)
                        put("durationMs", video.durationMs)
                        put("quality", video.quality)
                    }
                )
            }
            writeAtomically(videosFile, jsonArray.toString())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            KLog.e(TAG, "Error saving video metadata", e)
        }
    }

    /**
     * Publish progress for one download.
     *
     * The transfer loop calls this on every 8KB buffer, which is hundreds of
     * times a second. Emitting all of them would recompose the Downloads screen
     * just as often for changes too small to see, so an update is dropped
     * unless the whole-percent value or the status actually changed. That takes
     * a download from thousands of emissions to about a hundred, and the
     * terminal states always get through because their status differs.
     */
    private fun updateProgress(
        request: DownloadRequest,
        progress: Float,
        status: DownloadStatus,
        bytesDownloaded: Long = 0,
        totalBytes: Long = 0,
        finishing: Boolean = false
    ) {
        if (pausedRequests.containsKey(request.id) && status == DownloadStatus.DOWNLOADING) return
        var speed = 0L
        var emitDue = false
        val speedKey = if (finishing) request.id + "|finish" else request.id
        if (status == DownloadStatus.DOWNLOADING && bytesDownloaded > 0) {
            val now = android.os.SystemClock.elapsedRealtime()
            val st = speedStates.getOrPut(speedKey) { SpeedState(bytesDownloaded, now, 0.0, 0L) }
            val dt = now - st.atMs
            if (dt >= 300) {
                if (bytesDownloaded >= st.bytes) {
                    val inst = (bytesDownloaded - st.bytes) * 1000.0 / dt
                    st.ema = if (st.ema == 0.0) inst else st.ema * 0.6 + inst * 0.4
                }
                st.bytes = bytesDownloaded
                st.atMs = now
            }
            speed = st.ema.toLong()
            if (now - st.emitMs >= 300) {
                emitDue = true
                st.emitMs = now
            }
        } else if (!(status == DownloadStatus.DOWNLOADING && finishing)) {
            speedStates.remove(speedKey)
            speedStates.remove(request.id + "|finish")
        }
        val previous = _downloadProgress.value[request.id]
        if (previous != null &&
            previous.status == status &&
            previous.finishing == finishing &&
            (previous.progress * 100).toInt() == (progress * 100).toInt() &&
            !emitDue
        ) {
            return
        }

        _downloadProgress.update { snapshot ->
            val current = snapshot.toMutableMap()
        current[request.id] = DownloadProgress(
            request.id, request, progress, status, bytesDownloaded, totalBytes, finishing, speed,
            previewFiles[request.id]?.first, previewFiles[request.id]?.second
        )
            current
        }

        // Terminal states get their own one-shot notification. Progress itself
        // is not posted here: it belongs to DownloadService, which owns the
        // foreground notification and observes these flows.
        when (status) {
            DownloadStatus.DOWNLOADED -> notificationHelper.showDownloadComplete(
                songId = request.id,
                songTitle = request.title,
                artistName = request.subtitle,
                // Already in memory from the progress notification, which spent
                // the whole download displaying it.
                artwork = NotificationArtworkLoader.cached(request.thumbnailUrl)
            )
            DownloadStatus.FAILED -> notificationHelper.showDownloadFailed(
                songId = request.id,
                songTitle = request.title
            )
            else -> { /* No notification for other statuses */ }
        }
    }

    private fun removeProgress(songId: String) {
        _threadStats.update { it - songId }
        _downloadProgress.update { snapshot ->
            val current = snapshot.toMutableMap()
        current.remove(songId)
            current
        }

        // Dismiss notification when progress is removed
        notificationHelper.dismissNotification(songId)
    }

    // --- Queue and worker ---------------------------------------------------

    /**
     * Queue a song. Kept `suspend` so existing call sites are unchanged, but it
     * no longer performs the transfer: it enqueues and returns. Previously the
     * transfer ran in the caller's scope, so a download started from a screen
     * died when that screen's ViewModel was cleared, leaving a half-written
     * file behind.
     */
    suspend fun downloadSong(song: Song, options: MusicDownloadOptions? = null, save: Boolean = false) {
        enqueue(listOf(song.toRequest(options).copy(saveToDevice = save, keepInApp = keepInAppFor(save))))
    }

    /**
     * Queue a whole playlist. Songs already downloaded or already queued are
     * skipped, so re-running this over a partially downloaded playlist only
     * fetches what is missing. Device-local originals are already offline and
     * must never be routed through YouTube stream resolution.
     */
    suspend fun downloadPlaylist(songs: List<Song>, options: MusicDownloadOptions? = null, save: Boolean = false) {
        enqueue(
            songs.asSequence()
                .filter { it.source == SongSource.YOUTUBE }
                .distinctBy { it.id }
                .map { it.toRequest(options).copy(saveToDevice = save, keepInApp = keepInAppFor(save)) }
                .toList()
        )
    }

    /**
     * The qualities [song] can be downloaded at, each with its exact audio
     * size. Empty when the direct resolver did not answer; the sheet then
     * falls back to [estimateSongDownloadBytes] for the chosen quality.
     */
    suspend fun songDownloadFormats(song: Song): List<DownloadAudioFormat> =
        youtubeRepository.getDownloadAudioFormats(song.id)

    /**
     * Queue a video download. [qualityLabel] pins the quality picked in the
     * download sheet; null defers to the stored default at transfer time.
     */
    suspend fun downloadVideo(
        video: VideoItem,
        qualityLabel: String? = null,
        captionKeys: Set<String>? = null,
        audioTrackId: String? = null,
        save: Boolean = false,
        hdr: Boolean = false,
    ) {
        enqueue(
            listOf(
                video.toRequest(qualityLabel)
                    .copy(hdr = hdr, captionKeys = captionKeys, audioTrackId = audioTrackId, saveToDevice = save, keepInApp = keepInAppFor(save))
            )
        )
    }

    /**
     * Queue only the sound of a video, saved the way a song download is so it
     * lands in the music library and plays offline there. [audioTrackId] picks
     * one of the video's soundtracks (a dub, an audio description); null keeps
     * the original and goes through the ordinary music download path.
     */
    suspend fun downloadVideoAudio(video: VideoItem, audioTrackId: String? = null, save: Boolean = false) {
        // A live broadcast has no finished file to save, the same guard
        // downloadVideos applies.
        if (video.isLive) return
        val song = Song.fromYouTube(
            videoId = video.videoId,
            title = video.title,
            artist = video.channelName,
            album = "",
            // VideoItem.duration is seconds; Song.duration is millis.
            duration = video.duration * 1000,
            thumbnailUrl = video.thumbnailUrl
        )
        enqueue(listOf(song.toRequest().copy(fromVideo = true, audioTrackId = audioTrackId, saveToDevice = save, keepInApp = keepInAppFor(save))))
    }

    /** Exact byte length of one media URL, or null when the server did not say. */
    suspend fun estimateMediaBytes(url: String): Long? = remoteMediaSize(url)

    /**
     * Resolve the exact byte length of the audio stream that would be selected
     * for [song]. Artwork, lyrics and metadata are deliberately not guessed;
     * the confirmation UI labels this as an estimate because those small
     * companions are fetched only while the real download runs.
     */
    suspend fun estimateSongDownloadBytes(song: Song, quality: String? = null): Long? {
        val url = youtubeRepository.getDownloadAudioStreamUrl(song.id, quality).getOrNull()
            ?: jioSaavnDownloadUrl(song)
            ?: return null
        return remoteMediaSize(url)
    }

    /**
     * Exact media bytes for a downloadable quality. Adaptive video is the sum
     * of its separate video and audio files; a progressive stream is one file.
     * Returning null when either half is unknown avoids presenting a confident
     * underestimate in the confirmation sheet.
     */
    suspend fun estimateVideoDownloadBytes(quality: VideoQuality): Long? = coroutineScope {
        val urls = listOfNotNull(quality.url, quality.audioUrl).distinct()
        val sizes = urls.map { url -> async { remoteMediaSize(url) } }.map { it.await() }
        sizes.takeIf { values -> values.isNotEmpty() && values.all { it != null } }
            ?.sumOf { it ?: 0L }
            ?.takeIf { it > 0L }
    }

    /**
     * Queue several videos at once with one quality cap for the batch.
     *
     * Live broadcasts only expose an HLS manifest and cannot be remuxed by the
     * offline MP4 path. They are skipped here as a final data-layer guard even
     * though the playlist sheet also explains the skip before confirmation.
     */
    suspend fun downloadVideos(videos: List<VideoItem>, qualityLabel: String? = null, save: Boolean = false) {
        enqueue(
            videos.asSequence()
                .filterNot { it.isLive }
                .distinctBy { it.videoId }
                .map { it.toRequest(qualityLabel).copy(saveToDevice = save, keepInApp = keepInAppFor(save)) }
                .toList()
        )
    }

    /**
     * Resolve and queue a complete video playlist.
     *
     * A local playlist already carries its whole copied list. A YouTube
     * playlist is normally loaded as one page for responsive browsing, so a
     * batch explicitly follows every continuation here. False means neither
     * independent resolver reached the real end; no partial batch is queued.
     */
    suspend fun downloadVideoPlaylist(
        playlistId: String,
        loadedVideos: List<VideoItem>,
        qualityLabel: String? = null,
        save: Boolean = false
    ): Boolean {
        val completeVideos = if (LocalVideoPlaylistsRepository.isLocal(playlistId)) {
            loadedVideos
        } else {
            youtubeRepository.getCompletePlaylistVideos(playlistId) ?: return false
        }
        downloadVideos(completeVideos, qualityLabel, save)
        return true
    }

    /** The app copy is dropped only when the user turned "in app" off and "in file" on. */
    private fun keepInAppFor(save: Boolean): Boolean =
        !save || DownloadSettingsBridge.keepInApp(context)

    private fun Song.toRequest(options: MusicDownloadOptions? = null) = DownloadRequest(
        id = id,
        title = title,
        subtitle = artist,
        type = DownloadMediaType.MUSIC,
        thumbnailUrl = highResThumbnailUrl ?: thumbnailUrl ?: albumArtUri?.toString(),
        durationMs = duration,
        song = this,
        audioQuality = options?.quality,
        saveLyrics = options?.saveLyrics
    )

    private fun VideoItem.toRequest(qualityLabel: String? = null) = DownloadRequest(
        id = videoId,
        title = title,
        subtitle = channelName,
        type = DownloadMediaType.VIDEO,
        thumbnailUrl = thumbnailUrl,
        // VideoItem.duration is seconds; everything downstream works in millis.
        durationMs = duration * 1000,
        qualityLabel = qualityLabel
    )

    private suspend fun enqueue(requests: List<DownloadRequest>) {
        // Save on something already in the app only needs the copy out.
        requests.filter { it.saveToDevice && isDownloadedOfType(it.id, it.type) }
            .forEach { exportToDevice(it) }
        val accepted = queueMutex.withLock {
            val existing = _downloadQueue.value.map { it.id }.toSet()
            val additions = requests.filter { request ->
                request.id.isNotBlank() &&
                    !isDownloadedOfType(request.id, request.type) &&
                    request.id !in existing &&
                    !activeJobs.containsKey(request.id) && !pausedRequests.containsKey(request.id)
            }.distinctBy { it.id }

            if (additions.isNotEmpty()) {
                _downloadQueue.value = _downloadQueue.value + additions
                _downloadingIds.update { it + additions.map { it.id } }
                additions.forEach { request ->
                    // A resumed download keeps the bytes it already has on
                    // disk, so it keeps the bar that reports them. Queueing it
                    // at zero showed "0.0 / 50.0 MB" for a transfer that was
                    // half done and about to carry on from where it stopped.
                    val held = _downloadProgress.value[request.id]
                        ?.takeIf { it.status == DownloadStatus.PAUSED }
                    updateProgress(
                        request,
                        held?.progress ?: 0f,
                        DownloadStatus.QUEUED,
                        held?.bytesDownloaded ?: 0L,
                        held?.totalBytes ?: 0L,
                    )
                }
            }
            additions
        }

        if (accepted.isNotEmpty()) ensureWorker()
    }

    /**
     * Start the drain loop if it is not already running.
     *
     * The re-check in the `finally` closes the race where a request is enqueued
     * just as the loop decides the queue is empty: rather than locking around
     * the whole drain, the loop re-arms itself if anything arrived on the way
     * out.
     */
    private fun ensureWorker() {
        synchronized(workerLock) {
            if (workerRunning) return
            workerRunning = true
        }

        repositoryScope.launch {
            try {
                drainQueue()
            } finally {
                synchronized(workerLock) { workerRunning = false }
                if (_downloadQueue.value.isNotEmpty()) ensureWorker()
            }
        }
    }

    private suspend fun drainQueue() {
        DownloadService.start(context)
        try {
            while (true) {
                var launched = false
                var idle = false
                queueMutex.withLock {
                    val limit = DownloadSettings.maxConcurrent(context)
                    val next = _downloadQueue.value.firstOrNull()
                    if (next != null && activeJobs.size < limit) {
                        _downloadQueue.value = _downloadQueue.value.drop(1)
                        val job = repositoryScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                            try {
                                runTask(next)
                            } finally {
                                // A failed or paused download keeps its partial file, so
                                // Retry / Resume continues from where it stopped.
                                if (pausedRequests.containsKey(next.id) ||
                                    _downloadProgress.value[next.id]?.status == DownloadStatus.FAILED
                                ) {
                                    checkpoints.saveAll(next.id)
                                } else {
                                    checkpoints.remove(next.id)
                                }
                                streamStats.remove(next.id)
                                speedStates.remove(next.id)
                                speedStates.remove(next.id + "|finish")
                                previewFiles.remove(next.id)
                                activeJobs.remove(next.id)
                            }
                        }
                        activeJobs[next.id] = job
                        job.start()
                        launched = true
                    } else if (next == null && activeJobs.isEmpty()) {
                        idle = true
                    }
                }
                if (idle) break
                // Nothing to start right now: wait for a slot or a new request.
                if (!launched) kotlinx.coroutines.delay(150)
            }
        } finally {
            DownloadService.stop(context)
        }
    }

    /**
     * Run one download, retrying transient failures.
     *
     * Each attempt re-resolves the stream URL rather than reusing the previous
     * one. googlevideo URLs expire, so a retry against a stale URL would fail
     * exactly like the attempt before it.
     *
     * Re-resolving is not enough on its own when googlevideo answered 403: the
     * refusal is keyed on the `visitorData` the /player call carried, so every
     * attempt would rebuild an equally dead URL under the same flagged token and
     * the download would fail three times in a row for the whole 6h TTL. The
     * players re-mint on exactly this signal; without the same call here a
     * download is only ever repaired as a side effect of playing something else.
     */
    private suspend fun runTask(request: DownloadRequest) {
        var lastError: Throwable? = null
        var attempt = 0

        while (attempt < MAX_ATTEMPTS) {
            // v1.78: with no internet (after a restart, a tunnel, flight mode)
            // wait for it instead of spending an attempt and ending up failed.
            while (!hasUsableNetwork()) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                kotlinx.coroutines.delay(1_000L)
            }
            attempt++
            streamStats.remove(request.id)
            try {
                val ok = if (request.isVideo) {
                    attemptVideoDownload(request)
                } else {
                    attemptMusicDownload(request)
                }
                if (ok) return
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // Pause and cancel also cancel the HTTP call, and a read blocked
                // on the socket reports that as an IOException rather than a
                // cancellation. Left to fall through, a pause on the last
                // attempt was filed as a failed download.
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                lastError = e
                KLog.w(TAG, "Attempt $attempt/$MAX_ATTEMPTS failed for ${request.title}: ${e.message}")
                if (!hasUsableNetwork()) {
                    // The network dropped; that is not this download's fault.
                    attempt--
                    continue
                }
            }

            if (attempt < MAX_ATTEMPTS) {
                // Every attempt re-resolves from scratch. Under a bot-check
                // verdict that is another refused extraction per attempt, so
                // this item gives up now rather than repeating it.
                if (YouTubeRepository.isBotCheckVerdictActive()) {
                    KLog.w(TAG, "YouTube's bot check refused ${request.title}; not retrying")
                    break
                }
                mediaForbidden(lastError)?.let { refused ->
                    KLog.w(TAG, "googlevideo refused the media; re-minting visitorData before retry")
                    youtubeRepository.refreshVisitorDataAfterPlaybackFailure(refused.url)
                }
                // A soundtrack is read from the video ladder's resolution, so
                // an audio-only dub has to drop that resolution too.
                if (request.isVideo || request.audioTrackId != null) {
                    youtubeRepository.invalidateVideoStreamResult(request.id)
                }
                kotlinx.coroutines.delay(RETRY_BACKOFF_MS * attempt)
            }
        }

        KLog.e(TAG, "Giving up on ${request.title}", lastError)
        // Whatever URLs failed this item are dead. Drop them (and re-mint the
        // token on a refusal) NOW, so the user's Retry starts from fresh links
        // instead of hitting the same expired ones and failing in 2 seconds.
        runCatching {
            if (request.isVideo || request.audioTrackId != null) {
                youtubeRepository.invalidateVideoStreamResult(request.id)
            }
            VideoStreamResolutionCache.clear()
            mediaForbidden(lastError)?.let { youtubeRepository.refreshVisitorDataAfterPlaybackFailure(it.url) }
        }
        updateProgress(request, 0f, DownloadStatus.FAILED)
        _downloadingIds.update { it - request.id }
    }

    /** JioSaavn's copy of [song], if that source is switched on and has it. */
    private suspend fun jioSaavnDownloadUrl(song: Song): String? {
        if (!JioSaavn.prefs(context).getBoolean("enabled", false)) return null
        return withContext(Dispatchers.IO) { JioSaavn.find(song.title, song.artist, song.duration) }
    }

    /**
     * One music download attempt. Returns true on success.
     *
     * Cancellation is cooperative through the coroutine's own job rather than
     * through membership of a state set: the previous design used
     * `_downloadingIds` as both the "is downloading" state and the stop signal,
     * which meant any code touching that set could halt a transfer.
     */
    private suspend fun attemptMusicDownload(request: DownloadRequest): Boolean =
        withContext(Dispatchers.IO) {
            val song = request.song ?: return@withContext false
            val pendingTargets = mutableListOf<Uri>()
            var audioTemp: File? = null
            var taggedAudioTemp: File? = null
            var artworkTemp: File? = null
            val privateStorage = ThemePreferences.usePrivateDownloadStorage(context)
            updateProgress(request, 0.02f, DownloadStatus.DOWNLOADING)

            try {
                val streamUrl = requestedAudioTrack(request)?.url
                    ?: youtubeRepository
                        .getDownloadAudioStreamUrl(request.id, request.audioQuality)
                        .getOrNull()
                    // Last source, as in playback. Its files are AAC in MP4, so
                    // they save and tag as .m4a like YouTube's.
                    ?: jioSaavnDownloadUrl(song)
                    ?: throw java.io.IOException("No stream URL for ${request.id}")
                val keepLyrics = request.saveLyrics
                    ?: ThemePreferences.saveLyricsWithDownloads(context)

                ensureActive()
                updateProgress(request, 0.1f, DownloadStatus.DOWNLOADING)

                coroutineScope {
                    // These are best-effort enrichments and run under the audio
                    // transfer rather than extending every playlist item by up
                    // to two provider timeouts after its bytes have arrived.
                    val lyricsDeferred = async {
                        if (!keepLyrics) return@async null
                        (lyricsRepository.fetchLyrics(song, allowRemote = !ThemePreferences(context).isLocalOnlyModeEnabled()) as? LyricsResult.Success)
                            ?.toDownloadLyrics()
                            ?.takeIf(String::isNotBlank)
                    }
                    val artworkDeferred = async { loadDownloadArtwork(song) }

                    audioTemp = downloadStream(request, streamUrl, "music", 0.1f, 0.82f)

                    ensureActive()
                    updateProgress(request, 0.84f, DownloadStatus.DOWNLOADING, finishing = true)

                    val lyrics = runCatching { lyricsDeferred.await() }
                        .onFailure { KLog.w(TAG, "Lyrics unavailable for ${song.title}", it) }
                        .getOrNull()
                    val artwork = runCatching { artworkDeferred.await() }
                        .onFailure { KLog.w(TAG, "Artwork unavailable for ${song.title}", it) }
                        .getOrNull()
                    artworkTemp = artwork?.let(::writeArtworkTemp)

                    ensureActive()
                    updateProgress(request, 0.88f, DownloadStatus.DOWNLOADING, finishing = true)
                    val metadataCopy = DownloadedAudioMetadata.writeCopy(
                        sourceAudio = audioTemp!!,
                        tempDirectory = context.cacheDir,
                        song = song,
                        artworkFile = artworkTemp,
                        lyrics = lyrics
                    )
                    taggedAudioTemp = metadataCopy.getOrNull()
                    val audioToPublish = metadataCopy.getOrElse { error ->
                        // Portable tags are enrichment, not the song itself.
                        // In particular, jaudiotagger cannot grow the metadata
                        // atom in every YouTube M4A layout. Keep the untouched
                        // download and publish the companion artwork/lyrics
                        // instead of transferring the same audio three times.
                        KLog.w(
                            TAG,
                            "Portable metadata unavailable for ${song.title}; " +
                                "publishing untouched audio",
                            error
                        )
                        audioTemp!!
                    }

                    ensureActive()
                    updateProgress(request, 0.92f, DownloadStatus.DOWNLOADING, finishing = true)

                    val audioName = storage.buildFileName(
                        request.title,
                        request.subtitle,
                        DownloadMediaType.MUSIC
                    )
                    val audioTarget = storage.createPending(
                        audioName,
                        DownloadMediaType.MUSIC,
                        privateStorage
                    )
                        ?: throw java.io.IOException("Could not create audio storage entry")
                    pendingTargets += audioTarget
                    copyToPending(audioToPublish, audioTarget)

                    val artworkTarget = artworkTemp?.let { cover ->
                        storage.createPrivateMusicArtwork(request.id)?.also { target ->
                            pendingTargets += target
                            copyToPending(cover, target)
                        } ?: throw java.io.IOException("Could not create artwork storage entry")
                    }

                    val lyricsTarget = lyrics?.let { body ->
                        val name = storage.buildMusicCompanionFileName(
                            request.title,
                            request.subtitle,
                            "lrc"
                        )
                        storage.createPendingMusicCompanion(
                            name,
                            "text/plain",
                            privateStorage
                        )?.also { target ->
                            pendingTargets += target
                            storage.openOutput(target)?.bufferedWriter(Charsets.UTF_8)?.use {
                                it.write(body)
                            } ?: throw java.io.IOException("Could not write lyric storage entry")
                        } ?: throw java.io.IOException("Could not create lyric storage entry")
                    }

                    ensureActive()
                    updateProgress(request, 0.98f, DownloadStatus.DOWNLOADING, finishing = true)

                    // Publish companions first and audio last. A media scanner
                    // can never observe a finished song before everything that
                    // was successfully fetched for it is visible beside it.
                    if (artworkTarget != null && !storage.publish(artworkTarget)) {
                        throw java.io.IOException("Could not publish artwork storage entry")
                    }
                    if (lyricsTarget != null && !storage.publish(lyricsTarget)) {
                        throw java.io.IOException("Could not publish lyric storage entry")
                    }
                    if (!storage.publish(audioTarget)) {
                        throw java.io.IOException("Could not publish audio storage entry")
                    }
                    pendingTargets.clear()

                    val localArtwork = artworkTarget ?: song.albumArtUri
                    val downloaded = song.copy(
                        uri = audioTarget,
                        albumArtUri = localArtwork,
                        thumbnailUrl = artworkTarget?.toString()
                            ?: song.thumbnailUrl
                            ?: song.albumArtUri?.toString(),
                        source = SongSource.LOCAL,
                        lyricsUri = lyricsTarget,
                        dateAdded = System.currentTimeMillis()
                    )
                    _downloadedSongs.value = _downloadedSongs.value + downloaded
                    saveMetadata()
                }

                finishSuccess(request)
                true
            } catch (e: kotlinx.coroutines.CancellationException) {
                withContext(kotlinx.coroutines.NonCancellable) {
                    pendingTargets.forEach(storage::delete)
                    if (!pausedRequests.containsKey(request.id)) {
                        _downloadingIds.update { it - request.id }
                        removeProgress(request.id)
                    }
                }
                throw e
            } catch (e: Exception) {
                pendingTargets.forEach(storage::delete)
                throw e
            } finally {
                taggedAudioTemp?.delete()
                artworkTemp?.delete()
                activeDownloadCalls.remove(request.id)
            }
        }

    /** Decode a bounded, software-backed cover through Coil's shared cache. */
    private suspend fun loadDownloadArtwork(song: Song): Bitmap? {
        val urls = listOfNotNull(song.highResThumbnailUrl, song.thumbnailUrl)
            .distinct()
        for (url in urls) {
            val drawable = runCatching {
                context.imageLoader.execute(
                    ImageRequest.Builder(context)
                        .data(url)
                        .size(DOWNLOAD_ARTWORK_SIZE_PX, DOWNLOAD_ARTWORK_SIZE_PX)
                        .allowHardware(false)
                        .build()
                ).drawable
            }.getOrNull() ?: continue

            return (drawable as? BitmapDrawable)?.bitmap
                ?: drawable.toBitmap(DOWNLOAD_ARTWORK_SIZE_PX, DOWNLOAD_ARTWORK_SIZE_PX)
        }
        return null
    }

    private fun writeArtworkTemp(bitmap: Bitmap): File {
        val file = File.createTempFile("koda_cover_", ".jpg", context.cacheDir)
        val written = file.outputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, DOWNLOAD_ARTWORK_JPEG_QUALITY, out)
        }
        if (!written) {
            file.delete()
            throw java.io.IOException("Could not encode album artwork")
        }
        return file
    }

    /**
     * The soundtrack [request] asked for, re-resolved for this attempt, or null
     * for the original. A track that has gone from the list, or that YouTube
     * now serves only as WebM (which neither the MP4 muxer nor an `.m4a` can
     * hold), falls back to the original rather than failing the download: a
     * file in the original language beats no file.
     */
    private suspend fun requestedAudioTrack(
        request: DownloadRequest,
        streams: VideoStreamResult? = null,
    ): YouTubeAudioTrack? {
        val id = request.audioTrackId ?: return null
        // A failed lookup is treated like a missing track: the caller then
        // takes its ordinary path, so an audio-only dub still saves the
        // original instead of failing outright. Cancellation still propagates.
        val resolved = streams ?: try {
            youtubeRepository.getVideoStreamResult(request.id)
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Exception) {
            KLog.w(TAG, "Could not look up audio track $id for ${request.title}; keeping the original", e)
            return null
        }
        val tracks = resolved.audioTracks
        val track = tracks.firstOrNull { it.id == id }
        return when {
            track == null -> {
                KLog.w(TAG, "Audio track $id is gone for ${request.title}; keeping the original")
                null
            }
            !track.isMp4Audio -> {
                KLog.w(TAG, "Audio track $id for ${request.title} is not AAC; keeping the original")
                null
            }
            else -> track
        }
    }

    private fun copyToPending(source: File, target: Uri, onProgress: ((Long) -> Unit)? = null) {
        val output = storage.openOutput(target)
            ?: throw java.io.IOException("Could not open storage entry")
        output.use { out ->
            source.inputStream().use { input ->
                val buffer = ByteArray(1 shl 20)
                var copied = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    copied += read
                    onProgress?.invoke(copied)
                }
            }
        }
    }

    /**
     * One video download attempt.
     *
     * YouTube serves a single ready-made file only at 360p; everything better
     * is video-only plus a separate audio stream, so the good path downloads
     * both to the cache and remuxes them into the final MP4 (see
     * [DownloadMuxer]). If no adaptive pair is usable - or the MP4 muxer
     * rejects the codec - it falls back to whatever progressive stream exists
     * so the user gets a file rather than an error.
     */
    private suspend fun attemptVideoDownload(request: DownloadRequest): Boolean =
        withContext(Dispatchers.IO) {
            var pendingTarget: Uri? = null
            var videoTemp: File? = null
            var audioTemp: File? = null
            val privateStorage = ThemePreferences.usePrivateDownloadStorage(context)
            updateProgress(request, 0.02f, DownloadStatus.DOWNLOADING)

            try {
                val streams = youtubeRepository.getVideoStreamResult(request.id, includeHdr = request.hdr)
                val qualities = streams.qualities
                if (qualities.isEmpty()) throw java.io.IOException("No streams for ${request.id}")

                ensureActive()

                // MP4-container entries only: the muxer will not accept VP9 or
                // Opus, which is what the webm ladder carries.
                // Every video+audio pair this phone can decode - H.264, VP9 or
                // AV1 - so the highest YouTube quality is downloadable, not just
                // the H.264 ladder that stops at 1080p. VP9/AV1 go to MKV below.
                val splitPairs = qualities.filter { it.isSplitDownloadable() }
                // HDR pairs only when asked for; SDR if HDR has since vanished.
                val mp4Candidates = splitPairs.filter { it.isHdr == request.hdr }
                    .ifEmpty { splitPairs.filterNot { it.isHdr } }
                // The list is sorted highest-first, so "auto" is the head and a
                // requested label resolves to the best entry at or below its
                // height (a picked quality can vanish between the sheet's fetch
                // and this re-resolution), else the lowest available.
                val targetLabel = request.qualityLabel
                    ?: ThemePreferences.currentDownloadVideoQuality(context)
                fun height(label: String): Int =
                    label.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
                val adaptive = if (targetLabel == ThemePreferences.VIDEO_QUALITY_AUTO) {
                    mp4Candidates.firstOrNull()
                } else {
                    mp4Candidates.firstOrNull { height(it.resolution) in 1..height(targetLabel) }
                        ?: mp4Candidates.lastOrNull { height(it.resolution) > 0 }
                        ?: mp4Candidates.firstOrNull()
                }
                val progressive = qualities.firstOrNull {
                    !it.isDASH && !it.isHdr && it.audioUrl == null && it.isMp4Container
                }

                val chosen = adaptive ?: progressive
                    ?: throw java.io.IOException("No downloadable stream for ${request.id}")

                // The soundtrack picked in the sheet replaces the pair's audio
                // half, the same swap the player makes. A progressive file has
                // no half to replace, so it keeps the audio it was muxed with.
                val dub = requestedAudioTrack(request, streams)
                val audioUrl = chosen.audioUrl?.let { original -> dub?.url ?: original }
                if (request.audioTrackId != null && chosen.audioUrl == null) {
                    KLog.w(TAG, "Only a progressive stream for ${request.title}; keeping its own audio")
                }

                val fileName =
                    storage.buildFileName(request.title, request.subtitle, DownloadMediaType.VIDEO)
                val target = storage.createPending(
                    fileName,
                    DownloadMediaType.VIDEO,
                    privateStorage
                )
                    ?: throw java.io.IOException("Could not create storage entry")
                pendingTarget = target

                var muxed = false
                var mkvDone = false

                if (audioUrl != null) {
                    // Two transfers, then a remux. Progress is split so the bar
                    // reflects real work: video is the bulk, audio a slice, and
                    // the tail is the mux.
                    // Both streams at once: the audio is small and rides along
                    // with the video instead of waiting behind it.
                    val streamPair = coroutineScope {
                        val videoJob = async { downloadStream(request, chosen.url, "video", 0.05f, 0.88f) }
                        val audioJob = async { downloadStream(request, audioUrl, "audio", 0.05f, 0.88f) }
                        videoJob.await() to audioJob.await()
                    }
                    videoTemp = streamPair.first
                    audioTemp = streamPair.second
                    ensureActive()

                    // Both files are complete: they can already be played together.
                    previewFiles[request.id] = videoTemp.absolutePath to audioTemp.absolutePath

                    // The finish is real work too: mux the pair, then copy the result
                    // out. Count both in bytes so the percent, speed and time left are real.
                    val inputSize = (videoTemp.length() + audioTemp.length()).coerceAtLeast(1L)
                    val finishTotal = inputSize * 2
                    fun reportFinish(done: Long) {
                        val frac = (done.toFloat() / finishTotal).coerceIn(0f, 1f)
                        updateProgress(
                            request, 0.88f + 0.10f * frac, DownloadStatus.DOWNLOADING,
                            done.coerceAtMost(finishTotal), finishTotal, finishing = true
                        )
                    }
                    reportFinish(0L)

                    // The remux of a long video runs for a while and blocks, so
                    // it is told when to stop: otherwise Cancel did nothing
                    // visible until the whole file had been written.
                    if (!DownloadMuxer.canWriteMp4(videoTemp, audioTemp)) {
                        // VP9 / AV1 / Opus: written into an MKV as they are, so
                        // resolution, frame rate and colour match YouTube.
                        val mkvTemp = File(context.cacheDir, "mkv_${request.id}.mkv")
                        try {
                            if (atBackgroundPriority { MkvRemux.muxFiles(videoTemp, audioTemp, mkvTemp, onProgress = { reportFinish(it.coerceAtMost(inputSize)) }) { isActive } }) {
                                ensureActive()
                                storage.delete(target)
                                val mkvTarget = storage.createPending(
                                    fileName.substringBeforeLast('.') + ".mkv",
                                    DownloadMediaType.VIDEO,
                                    privateStorage,
                                    "video/x-matroska"
                                ) ?: throw java.io.IOException("Could not create storage entry")
                                pendingTarget = mkvTarget
                                atBackgroundPriority {
                                    copyToPending(mkvTemp, mkvTarget) { copied ->
                                        reportFinish(inputSize + inputSize * copied / mkvTemp.length().coerceAtLeast(1L))
                                    }
                                }
                                ensureActive()
                                storage.publish(mkvTarget)
                                recordVideo(request, mkvTarget, chosen.resolution)
                                pendingTarget = null
                                mkvDone = true
                                muxed = true
                            }
                        } finally {
                            mkvTemp.delete()
                        }
                    } else {
                        // Muxed on local disk, then copied out in large blocks:
                        // muxing straight into the shared-storage descriptor is
                        // what made "Finishing up" take minutes.
                        val mp4Temp = File(context.cacheDir, "mp4_${request.id}.mp4")
                        try {
                            mp4Temp.delete()
                            muxed = atBackgroundPriority { DownloadMuxer.mux(videoTemp, audioTemp, mp4Temp.absolutePath, onProgress = { reportFinish(it.coerceAtMost(inputSize)) }) { isActive } }
                            ensureActive()
                            if (muxed) atBackgroundPriority {
                                copyToPending(mp4Temp, target) { copied ->
                                    reportFinish(inputSize + inputSize * copied / mp4Temp.length().coerceAtLeast(1L))
                                }
                            }
                        } finally {
                            mp4Temp.delete()
                        }
                    }
                    // A stopped remux reports false like a refused codec does,
                    // and must not go on to the progressive fallback.
                    ensureActive()

                    if (!muxed) {
                        KLog.w(TAG, "Mux failed for ${request.title}, falling back to progressive")
                    }
                }

                if (!muxed) {
                    val fallback = progressive
                        ?: throw java.io.IOException("Mux failed and no progressive stream")
                    // Re-create the row: a failed mux may have written a partial
                    // container into the existing one.
                    storage.delete(target)
                    val retryTarget = storage.createPending(
                        fileName,
                        DownloadMediaType.VIDEO,
                        privateStorage
                    )
                        ?: throw java.io.IOException("Could not recreate storage entry")
                    pendingTarget = retryTarget

                    val progressiveFile = downloadStream(request, fallback.url, "muxed", 0.1f, 0.98f)
                    ensureActive()
                    copyToPending(progressiveFile, retryTarget)
                    ensureActive()
                    storage.publish(retryTarget)
                    recordVideo(request, retryTarget, fallback.resolution)
                    pendingTarget = null
                } else if (!mkvDone) {
                    ensureActive()
                    storage.publish(target)
                    recordVideo(request, target, chosen.resolution)
                    pendingTarget = null
                }

                // The video is done once it is published and recorded, so the
                // row finishes here. With the captions fetched first it sat in
                // "In progress" beside its own entry under Downloaded, and a
                // pause in that window left a paused row for a finished file
                // that nothing could resume.
                finishSuccess(request)
                saveCaptions(request)
                saveChapters(request)
                true
            } catch (e: kotlinx.coroutines.CancellationException) {
                cleanUpCancelled(request, pendingTarget)
                throw e
            } catch (e: Exception) {
                pendingTarget?.let { storage.delete(it) }
                throw e
            } finally {
                activeDownloadCalls.remove(request.id)
            }
        }

    /**
     * Fetch one stream with several parallel connections, the way aria2c's
     * `-x N -s N -k 1M` does: the file is cut into pieces and N workers take
     * pieces off a shared counter, each over its own HTTP/1.1 connection with
     * a bounded Range request. Falls back to the single-connection path when
     * the server does not answer ranges or the file is tiny.
     */
    private suspend fun downloadStream(
        request: DownloadRequest,
        url: String,
        role: String,
        fromFraction: Float,
        toFraction: Float
    ): File {
        val identity = videoPlaybackCacheKey(request.id, VideoPlaybackCacheStream.MUXED, url, role)
        val checkpoint = checkpoints.get(request.id, role, identity)
        if (checkpoint.complete && checkpoint.file.exists()) {
            val t = checkpoint.totalBytes.coerceAtLeast(0L)
            setStreamStat(request.id, role, t, t)
            return checkpoint.file
        }
        val connections = DownloadSettings.connections(context)
        val resumable = checkpoint.piecePos != null && checkpoint.pieceSize > 0 && checkpoint.totalBytes > 0
        val userAgent = YouTubeRepository.uaForPlaybackUri(Uri.parse(url))
        // A half-written single-connection file carries on in single mode.
        val total: Long? = if (resumable) checkpoint.totalBytes
        else if (connections >= 2 && checkpoint.file.length() == 0L) {
            withContext(Dispatchers.IO) { probeRangedSize(url, userAgent) }
        } else null

        if (total == null || total < MIN_SEGMENTED_BYTES) {
            val file = downloadStreamSingle(request, url, role, fromFraction, toFraction)
            val t = checkpoint.totalBytes.coerceAtLeast(0L)
            setStreamStat(request.id, role, t, t)
            return file
        }

        // v1.60: pieces are only the resume/split grain now (1 MB like Vega's
        // MIN_SPLIT); one HTTP request streams through many pieces in a row.
        val size = if (resumable) checkpoint.pieceSize
        else (total / (connections * 4L)).coerceIn(256L * 1024, 1L * 1024 * 1024)
        val count = ((total + size - 1) / size).toInt()
        if (!resumable) {
            // Piece map first: a player must never read the preallocated zeros.
            checkpoint.pieceSize = size
            checkpoint.totalBytes = total
            checkpoint.piecePos = java.util.concurrent.atomic.AtomicLongArray(LongArray(count) { it * size })
            java.io.RandomAccessFile(checkpoint.file, "rw").use { it.setLength(total) }
            checkpoints.save(checkpoint)
        }
        val piecePos = checkpoint.piecePos!!
        fun pieceEnd(i: Int): Long = minOf(total, (i + 1L) * size)
        val downloaded = java.util.concurrent.atomic.AtomicLong(
            (0 until count).sumOf { piecePos.get(it) - it * size }
        )
        val span = toFraction - fromFraction
        val workerCount = minOf(connections, count)
        setStreamStat(request.id, role, downloaded.get(), total)

        // v1.59: IDM / Vega style ranges. Each connection owns one range of the
        // file and walks it from its start; a connection that runs out takes the
        // second half of the largest range still downloading. A finished range
        // leaves the list, so its number disappears from the popup.
        class Range(var next: Int, var end: Int) {
            @Volatile var cur: Int = -1
            /** v1.61: false = left by a connection (rate limit), waiting to be picked up. */
            @Volatile var owned: Boolean = true
            /** v1.78: the playhead needs this connection; hand the range back and move there. */
            @Volatile var preempt: Boolean = false
            val recv = java.util.concurrent.atomic.AtomicLong(0L)
            var lastRecv = 0L
            var speed = 0.0
        }
        val lock = Any()
        val ranges = ArrayList<Range>()
        // v1.78: front-first chunks instead of one big band per connection. With
        // equal bands the start of the file (what playback needs) came in at the
        // speed of ONE connection while the others filled the far parts, so a
        // video watched during a download stalled. Now every connection takes a
        // small chunk, the next free one takes the next chunk, and the playable
        // part grows at the speed of ALL connections together.
        //
        // Playhead-aware: while a player reads this file, "next" means the next
        // chunk after the playhead (not after the start of the file), chunks
        // behind the playhead wait their turn, and when the buffered bytes ahead
        // of the playhead run low, connections busy far from it drop their work
        // and take single pieces right after it, several at once, so that part
        // loads at the speed of many connections. They go back to the rest after.
        val chunkPieces = 4
        val claimed = BooleanArray(count)
        fun pieceFree(i: Int): Boolean = !claimed[i] && piecePos.get(i) < pieceEnd(i)
        /** Piece the player is reading, or -1 when no player has this file open. */
        fun playPiece(): Int {
            val pos = checkpoint.playPos
            return if (pos < 0L) -1 else (pos / size).toInt().coerceIn(0, count - 1)
        }
        /** Pieces from [from] forward to [piece], wrapping past the end: nearest ahead sorts first. */
        fun distFrom(piece: Int, from: Int): Int = ((piece - from) % count + count) % count
        /** First piece at or after [from] that is not finished, or -1. */
        fun firstPending(from: Int): Int {
            for (i in from.coerceIn(0, count) until count) if (piecePos.get(i) < pieceEnd(i)) return i
            return -1
        }
        /** First unclaimed, unfinished piece at or after [from], wrapping once, or -1. */
        fun firstFree(from: Int): Int {
            for (k in 0 until count) {
                val i = (from + k) % count
                if (pieceFree(i)) return i
            }
            return -1
        }
        /** 0 = nothing to rush, 1 = bytes ahead of the playhead are running low, 2 = nearly out. */
        fun urgency(): Int {
            val pos = checkpoint.playPos
            if (pos < 0L) return 0
            val ahead = checkpoint.available(pos)
            val chunkBytes = chunkPieces * size
            return when {
                ahead < chunkBytes -> 2
                ahead < chunkBytes * 3 -> 1
                else -> 0
            }
        }
        /** A new range of up to [pieces] unclaimed pieces starting at [from] (wrapping). */
        fun newChunk(from: Int, pieces: Int): Range? {
            val start = firstFree(from.coerceIn(0, count - 1))
            if (start < 0) return null
            var end = start + 1
            while (end < count && end - start < pieces && pieceFree(end)) end++
            for (i in start until end) claimed[i] = true
            return Range(start, end)
        }
        synchronized(lock) {
            val at = playPiece().coerceAtLeast(0)
            for (w in 0 until workerCount) {
                ranges += newChunk(at, chunkPieces) ?: Range(count, count)
            }
        }
        fun take(r: Range): Int? = synchronized(lock) {
            while (r.next < r.end) {
                val i = r.next++
                if (piecePos.get(i) < pieceEnd(i)) { r.cur = i; return@synchronized i }
            }
            r.cur = -1
            null
        }
        fun steal(): Range? = synchronized(lock) {
            val ph = playPiece()
            val at = if (ph < 0) 0 else ph
            // Running low on bytes ahead of the playhead: fetch right after it, a
            // piece per connection, so many connections work on that part at once.
            val hot = if (ph >= 0 && urgency() > 0) firstPending(ph) else -1
            // The abandoned or rate-limited range closest ahead of the playhead.
            var orphan: Range? = null
            var orphanFrom = 0
            var orphanDist = Int.MAX_VALUE
            for (r in ranges) {
                if (r.owned || r.next >= r.end) continue
                // Playhead inside the range: only the part from there on is near.
                val es = if (ph > r.next && ph < r.end) ph else r.next
                val d = distFrom(es, at)
                if (d < orphanDist) { orphan = r; orphanFrom = es; orphanDist = d }
            }
            val freshAt = firstFree(if (hot >= 0) hot else at)
            if (orphan != null && (freshAt < 0 || orphanDist <= distFrom(freshAt, at))) {
                val o = orphan
                if (orphanFrom > o.next) {
                    // Keep the part behind the playhead as its own waiting range.
                    val behind = Range(o.next, orphanFrom)
                    behind.owned = false
                    ranges.add(ranges.indexOf(o), behind)
                    claimed.fill(true, behind.next, behind.end)
                    o.next = orphanFrom
                }
                o.owned = true
                return@synchronized o
            }
            // Next chunk after the playhead (the start of the file when nothing plays).
            newChunk(freshAt.coerceAtLeast(0), if (hot >= 0) 1 else chunkPieces)?.let { fresh ->
                ranges.add(fresh)
                return@synchronized fresh
            }
            val largest = ranges.filter { it.owned && it.end - it.next >= 2 }.maxByOrNull { it.end - it.next }
                ?: return@synchronized null
            val mid = largest.next + (largest.end - largest.next) / 2
            val second = Range(mid, largest.end)
            largest.end = mid
            ranges.add(ranges.indexOf(largest) + 1, second)
            second
        }
        fun rangePos(r: Range): Long {
            val c = r.cur
            return if (c >= 0) piecePos.get(c) else r.next.toLong() * size
        }
        fun rangeLeft(r: Range): Long {
            var left = 0L
            val c = r.cur
            if (c >= 0) left += pieceEnd(c) - piecePos.get(c)
            for (i in r.next until r.end) left += pieceEnd(i) - piecePos.get(i)
            return left
        }

        // v1.61 (Vega): rate limits (429 / 503 / refused) lower the live connection
        // count instead of failing; it grows back by one every 30 s.
        val allowed = java.util.concurrent.atomic.AtomicInteger(workerCount)
        val growAt = java.util.concurrent.atomic.AtomicLong(Long.MAX_VALUE)
        val cooldownUntil = java.util.concurrent.atomic.AtomicLong(0L)
        fun onRateLimited(retryAfterMs: Long) {
            val now = System.currentTimeMillis()
            allowed.updateAndGet { maxOf(1, it - maxOf(1, it / 4)) }
            cooldownUntil.set(now + retryAfterMs)
            growAt.set(now + 30_000L)
        }
        var lastEmitMs = System.currentTimeMillis()
        val cellCount = 120
        fun emitThreads() {
            val now = System.currentTimeMillis()
            val dt = ((now - lastEmitMs).coerceAtLeast(1L)) / 1000.0
            lastEmitMs = now
            val live = synchronized(lock) {
                ranges.mapNotNull { r ->
                    val left = rangeLeft(r)
                    val got = r.recv.get()
                    val inst = (got - r.lastRecv) / dt
                    r.lastRecv = got
                    r.speed = if (r.speed == 0.0) inst else r.speed * 0.6 + inst * 0.4
                    if (left <= 0L) null
                    else DownloadRangeStat(pos = rangePos(r), left = left, speedBps = r.speed.toLong(), active = r.cur >= 0)
                }.sortedBy { it.pos }
            }
            val cells = ArrayList<Float>(cellCount)
            val active = ArrayList<Boolean>(cellCount)
            val cellBytes = total.toDouble() / cellCount
            for (c in 0 until cellCount) {
                val cs = (c * cellBytes).toLong()
                val ce = minOf(total, ((c + 1) * cellBytes).toLong()).coerceAtLeast(cs + 1)
                var got = 0L
                var i = (cs / size).toInt()
                while (i < count && i.toLong() * size < ce) {
                    val ds = i.toLong() * size
                    val de = piecePos.get(i)
                    got += (minOf(de, ce) - maxOf(ds, cs)).coerceAtLeast(0L)
                    i++
                }
                cells += (got.toFloat() / (ce - cs)).coerceIn(0f, 1f)
                active += live.any { it.active && it.pos >= cs && it.pos < ce }
            }
            publishThreads(request.id, role, DownloadStreamView(role, live, cells, active, allowed.get(), total))
        }

        java.io.RandomAccessFile(checkpoint.file, "rw").use { raf ->
            val channel = raf.channel
            coroutineScope {
                val reporter = launch {
                    while (true) {
                        reportStream(request, role, downloaded.get(), total, fromFraction, toFraction)
                        val nowMs = System.currentTimeMillis()
                        if (nowMs >= growAt.get() && allowed.get() < workerCount) {
                            allowed.incrementAndGet()
                            growAt.set(if (allowed.get() < workerCount) nowMs + 30_000L else Long.MAX_VALUE)
                        }
                        emitThreads()
                        checkpoints.save(checkpoint)
                        kotlinx.coroutines.delay(500)
                    }
                }
                // v1.78: playhead watcher. When the bytes ahead of the player run low,
                // pull connections that are working far from it (behind it first) over
                // to the pieces right after it. Each one hands its range back and
                // carries on with it once the playhead is safe again.
                val focus = launch {
                    var lastPull = 0L
                    while (true) {
                        kotlinx.coroutines.delay(150)
                        val ph = playPiece()
                        if (ph < 0) continue
                        val level = urgency()
                        if (level == 0) continue
                        val nowMs = System.currentTimeMillis()
                        if (nowMs - lastPull < 600L) continue
                        synchronized(lock) {
                            val hot = firstPending(ph)
                            if (hot < 0) return@synchronized
                            val wanted = (if (level == 2) 8 else 4).coerceAtMost(maxOf(1, workerCount / 2))
                            var near = 0
                            val far = ArrayList<Range>()
                            for (r in ranges) {
                                if (r.preempt) { near++; continue }
                                if (!r.owned || r.cur < 0) continue
                                if (r.cur - hot in 0 until chunkPieces * 2) near++ else far += r
                            }
                            val missing = wanted - near
                            if (missing > 0 && far.isNotEmpty()) {
                                far.sortedByDescending { distFrom(it.cur, ph) }.take(missing)
                                    .forEach { it.preempt = true }
                                lastPull = nowMs
                            }
                        }
                    }
                }
                // v1.60 (Vega speed logic): each connection keeps ONE long Range
                // request open across its whole range instead of a new request per
                // piece, with a 512 KB buffer and Accept-Encoding: identity. That
                // removes the request round-trip + TCP slow start on every piece,
                // which is where most of the speed was lost. googlevideo is capped at
                // 10 MB per request (yt-dlp's http_chunk_size) to avoid throttling.
                val host = runCatching { Uri.parse(url).host.orEmpty() }.getOrDefault("")
                val maxRequestBytes = if (host.contains("googlevideo") || host.contains("youtube"))
                    10L * 1024 * 1024 else 256L * 1024 * 1024
                val maxPiecesPerRequest = (maxRequestBytes / size).toInt().coerceAtLeast(1)
                val workers = (0 until workerCount).map { w ->
                    launch(segmentDispatcher) {
                        val buffer = ByteArray(512 * 1024)
                        var range = synchronized(lock) { ranges[w] }
                        var piece: Int? = null
                        var tries = 0
                        while (true) {
                            ensureActive()
                            // v1.78: the playhead needs this connection. Hand the range
                            // back (its finished bytes stay) and take the nearest work.
                            if (range.preempt) {
                                synchronized(lock) {
                                    range.preempt = false
                                    piece?.let { p -> if (p < range.next) range.next = p }
                                    range.cur = -1
                                    range.owned = false
                                }
                                piece = null
                                range = steal() ?: return@launch
                                continue
                            }
                            // Above the live limit (after a rate limit): hand the range
                            // back for another connection and wait for a free slot.
                            if (w >= allowed.get()) {
                                synchronized(lock) {
                                    piece?.let { p -> if (p < range.next) range.next = p }
                                    range.cur = -1
                                    range.owned = false
                                }
                                piece = null
                                while (w >= allowed.get()) {
                                    ensureActive()
                                    kotlinx.coroutines.delay(1_000L)
                                }
                                range = steal() ?: return@launch
                                continue
                            }
                            val waitMs = cooldownUntil.get() - System.currentTimeMillis()
                            if (waitMs > 0) kotlinx.coroutines.delay(waitMs)
                            var i = piece ?: take(range) ?: run {
                                synchronized(lock) { ranges.remove(range) }
                                range = steal() ?: return@launch
                                null
                            } ?: continue
                            piece = i
                            val start = piecePos.get(i)
                            if (start >= pieceEnd(i)) { piece = null; continue }
                            // Ask for everything up to the range end (capped); reading
                            // stops early if another connection took the tail.
                            val lastPiece = synchronized(lock) { minOf(range.end, i + maxPiecesPerRequest).coerceAtLeast(i + 1) }
                            val reqEnd = pieceEnd(lastPiece - 1)
                            val call = segmentClient.newCall(
                                Request.Builder().url(url)
                                    .header("User-Agent", userAgent)
                                    .header("Accept-Encoding", "identity")
                                    .header("Range", "bytes=$start-${reqEnd - 1}")
                                    .build()
                            )
                            registerCall(request.id, call)
                            try {
                                call.execute().use { response ->
                                    if (response.code == 403 || response.code == 410) {
                                        throw MediaHttpException(response.code, url)
                                    }
                                    if (response.code == 429 || response.code == 503) {
                                        val retry = response.header("Retry-After")?.trim()?.toLongOrNull()
                                            ?.times(1000L)?.coerceIn(1_000L, 60_000L) ?: 2_000L
                                        throw RateLimitedException(retry)
                                    }
                                    if (response.code != 206) {
                                        throw java.io.IOException("HTTP ${response.code} for range")
                                    }
                                    val rangeStart = response.header("Content-Range")
                                        ?.substringAfter("bytes ")?.substringBefore('-')?.toLongOrNull()
                                    if (rangeStart != start) throw java.io.IOException("Unexpected range start")
                                    val body = response.body ?: throw java.io.IOException("Empty body")
                                    body.byteStream().use { input ->
                                        var position = start
                                        var pieceEndAt = pieceEnd(i)
                                        reading@ while (position < reqEnd) {
                                            ensureActive()
                                            val want = minOf(buffer.size.toLong(), pieceEndAt - position).toInt()
                                            val read = input.read(buffer, 0, want)
                                            if (read == -1) break@reading
                                            val bb = java.nio.ByteBuffer.wrap(buffer, 0, read)
                                            var at = position
                                            while (bb.hasRemaining()) at += channel.write(bb, at)
                                            position += read
                                            piecePos.set(i, position)
                                            downloaded.addAndGet(read.toLong())
                                            range.recv.addAndGet(read.toLong())
                                            tries = 0
                                            if (position >= pieceEndAt) {
                                                // Piece done: keep streaming into the next
                                                // piece of this range if it is still ours.
                                                val nextPiece = synchronized(lock) {
                                                    val n = range.next
                                                    if (n < range.end && n == i + 1 && n < lastPiece &&
                                                        piecePos.get(n) == n.toLong() * size) {
                                                        range.next = n + 1
                                                        range.cur = n
                                                        n
                                                    } else {
                                                        if (range.cur == i) range.cur = -1
                                                        -1
                                                    }
                                                }
                                                if (nextPiece < 0) { piece = null; break@reading }
                                                i = nextPiece
                                                piece = i
                                                pieceEndAt = pieceEnd(i)
                                            }
                                            // v1.78: leave this request at once for the playhead.
                                            if (range.preempt) break@reading
                                        }
                                        if (position == start && piece != null) {
                                            throw java.io.IOException("Connection gave no data")
                                        }
                                    }
                                }
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: MediaHttpException) {
                                throw e
                            } catch (e: RateLimitedException) {
                                // v1.61: fewer connections, not a failed download.
                                ensureActive()
                                onRateLimited(e.retryAfterMs)
                            } catch (e: Exception) {
                                // A cancelled call surfaces as an IOException.
                                ensureActive()
                                // v1.61 (Vega): no internet -> wait for it, don't burn retries.
                                if (!hasUsableNetwork()) {
                                    while (!hasUsableNetwork()) {
                                        ensureActive()
                                        kotlinx.coroutines.delay(1_000L)
                                    }
                                    continue
                                }
                                // Refused / reset connections often mean "too many": back off.
                                if (e is java.net.ConnectException || e is java.net.SocketException) {
                                    onRateLimited(2_000L)
                                }
                                if (++tries >= 6) throw e
                                kotlinx.coroutines.delay(minOf(30_000L, 1_000L shl (tries - 1)))
                            } finally {
                                unregisterCall(request.id, call)
                            }
                        }
                    }
                }
                workers.forEach { it.join() }
                reporter.cancel()
                focus.cancel()
                emitThreads()
            }
        }
        if (downloaded.get() != total) throw java.io.IOException("Media transfer incomplete")
        checkpoint.complete = true
        // v1.78: on disk straight away, so a kill during "Finishing up" resumes
        // at the mux/publish step instead of downloading the whole file again.
        checkpoints.save(checkpoint)
        setStreamStat(request.id, role, total, total)
        return checkpoint.file
    }

    /** v1.61: server said too many requests / busy; carries how long to wait. */
    private class RateLimitedException(val retryAfterMs: Long) : java.io.IOException("Rate limited")

    /** v1.61: true when the device has a network with internet. */
    private fun hasUsableNetwork(): Boolean = runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return@runCatching false
        caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(true)

    /** Total size of a ranged-capable media URL, or null when the server does not do ranges. */
    private fun probeRangedSize(url: String, userAgent: String): Long? {
        val call = segmentClient.newCall(
            Request.Builder().url(url)
                .header("User-Agent", userAgent)
                .header("Range", "bytes=0-0")
                .build()
        )
        return call.execute().use { response ->
            when {
                response.code == 206 -> parseContentRangeTotal(response.header("Content-Range"))
                response.code == 403 || response.code == 410 -> throw MediaHttpException(response.code, url)
                else -> null
            }
        }
    }

    /**
     * Stream [url] into a session checkpoint, reporting progress scaled into
     * [fromFraction]..[toFraction] of the overall download. Fetches in
     * bounded ranged chunks: googlevideo paces open-ended requests to
     * roughly the media bitrate, which made downloads crawl at playback
     * speed (same server behavior ChunkedStreamDataSource works around for
     * playback). The User-Agent must match the URL's issuing client
     * (`?c=` param) or googlevideo answers 403. Throws on a truncated
     * transfer so a short read is never published as a complete file.
     */
    private suspend fun downloadStreamSingle(
        request: DownloadRequest,
        url: String,
        role: String,
        fromFraction: Float,
        toFraction: Float
    ): File {
        val identity = videoPlaybackCacheKey(request.id, VideoPlaybackCacheStream.MUXED, url, role)
        val checkpoint = checkpoints.get(request.id, role, identity)
        if (checkpoint.complete && checkpoint.file.exists()) return checkpoint.file
        val userAgent = YouTubeRepository.uaForPlaybackUri(Uri.parse(url))
        val buffer = ByteArray(BUFFER_SIZE)
        val span = toFraction - fromFraction
        var position = checkpoint.file.length()
        var totalBytes = checkpoint.totalBytes
        java.io.RandomAccessFile(checkpoint.file, "rw").use { out ->
            out.seek(position)
            while (totalBytes <= 0 || position < totalBytes) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val call = client.newCall(
                    Request.Builder().url(url)
                        .header("User-Agent", userAgent)
                        .header("Range", "bytes=$position-${position + DOWNLOAD_CHUNK_BYTES - 1}")
                        .build()
                )
                registerCall(request.id, call)
                // Close the registration race with pause/cancel on the main thread.
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                call.execute().use { response ->
                    if (response.code == 416 && position > 0 &&
                        parseContentRangeTotal(response.header("Content-Range")) == position) {
                        totalBytes = position
                        return@use
                    }
                    if (!response.isSuccessful) throw MediaHttpException(response.code, url)
                    val body = response.body ?: throw java.io.IOException("Empty body")
                    val ranged = response.code == 206
                    if (ranged) {
                        val start = response.header("Content-Range")
                            ?.substringAfter("bytes ")?.substringBefore('-')?.toLongOrNull()
                        if (start != position) throw java.io.IOException("Unexpected range start")
                        totalBytes = parseContentRangeTotal(response.header("Content-Range")) ?: -1L
                    } else {
                        // Servers may ignore Range. Replace rather than appending
                        // a second copy of the beginning to a partial file.
                        position = 0L
                        out.setLength(0L)
                        out.seek(0L)
                        totalBytes = body.contentLength()
                    }
                    checkpoint.totalBytes = totalBytes
                    checkpoints.save(checkpoint)
                    var chunkBytes = 0L
                    body.byteStream().use { input ->
                        while (true) {
                            kotlinx.coroutines.currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            out.write(buffer, 0, read)
                            position += read
                            chunkBytes += read
                            if (totalBytes > 0 && position > totalBytes) {
                                out.setLength(0L)
                                throw java.io.IOException("Media exceeds declared length")
                            }
                            reportStream(request, role, position, totalBytes.coerceAtLeast(0L), fromFraction, toFraction)
                        }
                    }
                    if (chunkBytes == 0L && (totalBytes <= 0L || position < totalBytes)) {
                        throw java.io.IOException("Media transfer made no progress")
                    }
                    if (!ranged && totalBytes <= 0L) totalBytes = position
                    if (ranged && totalBytes <= 0L) throw java.io.IOException("Missing range total")
                }
            }
        }
        checkpoint.totalBytes = totalBytes
        checkpoint.complete = true
        checkpoints.save(checkpoint)
        return checkpoint.file
    }

    /**
     * Ask googlevideo for one bounded byte and read the total from
     * Content-Range. This keeps the size preview cheap and preserves the
     * repository-wide rule that media URLs are never fetched open-ended.
     */
    private suspend fun remoteMediaSize(url: String): Long? {
        val call = client.newCall(
            Request.Builder()
                .url(url)
                .header("User-Agent", YouTubeRepository.uaForPlaybackUri(Uri.parse(url)))
                .header("Range", "bytes=0-0")
                .build()
        )
        // The download sheets hold their button until this answers, and the
        // transfer client waits 30s to connect and 60s to read. Enqueued rather
        // than executed so the budget and a changed quality pill really end the
        // request: a timeout around a blocking execute() only fires once the
        // call has returned by itself.
        return kotlinx.coroutines.withTimeoutOrNull(SIZE_PROBE_TIMEOUT_MS) {
            kotlinx.coroutines.suspendCancellableCoroutine { continuation ->
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : okhttp3.Callback {
                    override fun onFailure(call: okhttp3.Call, e: java.io.IOException) {
                        continuation.resumeWith(Result.success(null))
                    }

                    override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                        val size = response.use {
                            when {
                                !it.isSuccessful -> null
                                it.code == 206 -> parseContentRangeTotal(it.header("Content-Range"))
                                else -> it.body?.contentLength()?.takeIf { length -> length > 0L }
                            }
                        }
                        continuation.resumeWith(Result.success(size))
                    }
                })
            }
        }
    }

    /**
     * A googlevideo media fetch that came back with a non-2xx status, carrying
     * the code so [runTask] can tell a refusal apart from an ordinary transport
     * failure. Plain IOException would flatten that back into a message string.
     * [url] traces a refusal to the visitorData that signed it.
     */
    private class MediaHttpException(val code: Int, val url: String) : java.io.IOException("HTTP $code")

    /**
     * googlevideo refusing to serve the media, which is the flagged-token
     * signature rather than anything wrong with this download; null for any
     * other failure. Walks the cause chain: the muxing path wraps failures on
     * its way out.
     */
    private fun mediaForbidden(error: Throwable?): MediaHttpException? {
        var cause: Throwable? = error
        while (cause != null) {
            if (cause is MediaHttpException && (cause.code == 403 || cause.code == 410)) return cause
            cause = cause.cause
        }
        return null
    }

    /** Total size out of a "bytes 0-1023/4096" Content-Range; null when absent. */
    private fun parseContentRangeTotal(contentRange: String?): Long? =
        contentRange?.substringAfterLast('/')?.toLongOrNull()?.takeIf { it > 0 }

    /**
     * Keep the video's caption tracks beside it, so they are there offline.
     *
     * After the video is published and recorded, and best-effort throughout:
     * the download is the video, and a caption track that will not fetch must
     * never turn a finished file into a failed download. The track list is
     * normally already in memory - the stream resolution a few lines up reads
     * the same /player response - so this costs one small request per track.
     *
     * Which tracks is the user's choice where the download sheet asked for
     * one, and [DownloadedCaptionStore.preferredTracks] where nothing did.
     */
    /**
     * The video's chapters, kept beside its captions so they show when it is
     * played offline. One `/next`, made only for a finished download.
     */
    private suspend fun saveChapters(request: DownloadRequest) {
        try {
            val chapters = youtubeRepository.getWatchNextData(request.id).chapters
            captionStore.saveChapters(request.id, chapters)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            KLog.w(TAG, "Chapters not saved for ${request.title}: ${e.message}")
        }
    }

    private suspend fun saveCaptions(request: DownloadRequest) {
        val chosen = request.captionKeys
        // The user was asked and wanted none.
        if (chosen != null && chosen.isEmpty()) return
        try {
            val available = youtubeRepository.getCaptionTracks(request.id)
            if (available.isEmpty()) return
            val wanted = if (chosen != null) {
                available.filter { DownloadedCaptionStore.keyOf(it) in chosen }
            } else {
                val locales = context.resources.configuration.locales
                DownloadedCaptionStore.preferredTracks(
                    available = available,
                    savedLanguage = ThemePreferences(context).getCaptionLanguageCode(),
                    deviceLanguages = (0 until locales.size()).map { locales[it].language },
                )
            }
            var saved = 0
            for (track in wanted) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val vtt = youtubeRepository.getCaptionVtt(track) ?: continue
                captionStore.save(request.id, track, vtt)
                saved++
            }
            KLog.d(TAG, "Saved $saved of ${wanted.size} wanted caption tracks for ${request.title}")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            KLog.w(TAG, "Captions not saved for ${request.title}: ${e.message}")
        }
    }

    private fun recordVideo(request: DownloadRequest, uri: Uri, quality: String?) {
        _downloadedVideos.value = _downloadedVideos.value + DownloadedVideo(
            id = request.id,
            title = request.title,
            channelName = request.subtitle,
            uri = uri,
            thumbnailUrl = request.thumbnailUrl,
            durationMs = request.durationMs,
            quality = quality
        )
        saveVideoMetadata()
    }

    private fun finishSuccess(request: DownloadRequest) {
        pausedRequests.remove(request.id)
        updateProgress(request, 1f, DownloadStatus.DOWNLOADED)
        _downloadingIds.update { it - request.id }
        removeProgressAfterCompletion(request.id)
        KLog.d(TAG, "Downloaded ${request.title}")
        if (request.saveToDevice) exportToDevice(request)
    }

    /** The Save half of Download + Save: copies the finished file to the phone, off the caller's thread. */
    private fun exportToDevice(request: DownloadRequest) {
        repositoryScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val source = when (request.type) {
                DownloadMediaType.MUSIC -> _downloadedSongs.value.firstOrNull { it.id == request.id }?.uri
                DownloadMediaType.VIDEO -> _downloadedVideos.value.firstOrNull { it.id == request.id }?.uri
            }
            val name = storage.buildFileName(request.title, request.subtitle, request.type)
            val category = when {
                request.type == DownloadMediaType.VIDEO -> SaveCategory.VIDEO
                request.fromVideo -> SaveCategory.VIDEO_AUDIO
                else -> SaveCategory.MUSIC
            }
            val where = source?.let { DeviceSave.copyOut(context, it, name, request.type, category) }
            // File-only download: the app copy goes once the phone has its own.
            // A failed copy keeps the app copy so nothing is lost.
            val removedFromApp = where != null && !request.keepInApp
            if (removedFromApp) {
                when (request.type) {
                    DownloadMediaType.MUSIC -> deleteDownload(request.id)
                    DownloadMediaType.VIDEO -> deleteVideoDownload(request.id)
                }
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                android.widget.Toast.makeText(
                    context,
                    if (where != null) "Saved to $where: ${request.title}" +
                        (if (removedFromApp) " (removed from app)" else "")
                    else "Could not save ${request.title}. Check Set folder in Settings > Storage. It stays in the app.",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    /**
     * NonCancellable: the job is already cancelled, so a plain suspend cleanup
     * here would itself be cancelled and leak the pending row.
     */
    private suspend fun cleanUpCancelled(request: DownloadRequest, pendingTarget: Uri?) {
        withContext(kotlinx.coroutines.NonCancellable) {
            pendingTarget?.let { storage.delete(it) }
            if (!pausedRequests.containsKey(request.id)) {
                _downloadingIds.update { it - request.id }
                removeProgress(request.id)
            }
        }
    }

    /**
     * Clear a finished download from the progress map after a beat, so the UI
     * shows the completed state briefly instead of the row vanishing.
     * Deliberately not tied to the task's job, which is about to end.
     */
    private fun removeProgressAfterCompletion(songId: String) {
        repositoryScope.launch {
            kotlinx.coroutines.delay(COMPLETION_LINGER_MS)
            val entry = _downloadProgress.value[songId]
            if (entry?.status == DownloadStatus.DOWNLOADED) {
                _downloadProgress.update { snapshot ->
                    val current = snapshot.toMutableMap()
                current.remove(songId)
                    current
                }
            }
        }
    }

    /**
     * Cancel a queued or in-flight download. Safe to call for an id that is
     * neither.
     */
    fun pauseDownload(id: String) {
        repositoryScope.launch {
            queueMutex.withLock {
                val entry = _downloadProgress.value[id] ?: return@withLock
                if (entry.status != DownloadStatus.DOWNLOADING && entry.status != DownloadStatus.QUEUED) return@withLock
                pausedRequests[id] = entry.request
                _downloadQueue.value = _downloadQueue.value.filterNot { it.id == id }
                updateProgress(entry.request, entry.progress, DownloadStatus.PAUSED, entry.bytesDownloaded, entry.totalBytes)
                activeJobs[id]?.let { job ->
                    job.cancel()
                    cancelCalls(id)
                }
            }
        }
    }

    fun resumeDownload(id: String) {
        repositoryScope.launch {
            // Let the old task close files before a new one can append to them.
            val stopping = queueMutex.withLock { activeJobs[id] }
            stopping?.join()
            val request = queueMutex.withLock {
                pausedRequests.remove(id)
            } ?: return@launch
            enqueue(listOf(request))
        }
    }

    fun cancelDownload(songId: String) {
        KLog.d(TAG, "Cancelling download for $songId")

        repositoryScope.launch {
            val wasQueued = queueMutex.withLock {
                pausedRequests.remove(songId)
                val before = _downloadQueue.value
                val after = before.filterNot { it.id == songId }
                _downloadQueue.value = after
                before.size != after.size
            }

            val running = activeJobs[songId]
            if (!wasQueued && running != null) {
                // Cancel the HTTP calls as well as the job: a blocking read on
                // the socket will not notice job cancellation on its own.
                cancelCalls(songId)
                running.cancel()
            }

            running?.join()
            checkpoints.remove(songId)
            _downloadingIds.update { it - songId }
            removeProgress(songId)
        }
    }

    /** Cancel everything, queued and active. */
    fun cancelAll() {
        repositoryScope.launch {
            val cleared = queueMutex.withLock {
                val queued = _downloadQueue.value + pausedRequests.values
                pausedRequests.clear()
                _downloadQueue.value = emptyList()
                queued
            }
            cleared.forEach { removeProgress(it.id); checkpoints.remove(it.id) }
            activeJobs.keys.toList().forEach { id ->
                cancelCalls(id)
                activeJobs[id]?.cancel()
                removeProgress(id)
            }
            _downloadingIds.value = emptySet()
        }
    }

    /** Re-queue a download that previously failed. */
    fun retryDownload(request: DownloadRequest) {
        repositoryScope.launch {
            removeProgress(request.id)
            // Retry continues from the partial file, but over FRESH links: a
            // cached ladder from the failed run holds the expired URLs.
            runCatching {
                if (request.isVideo || request.audioTrackId != null) {
                    youtubeRepository.invalidateVideoStreamResult(request.id)
                }
                VideoStreamResolutionCache.clear()
            }
            enqueue(listOf(request))
        }
    }

    /**
     * Re-read the downloads from disk: drops entries whose file is gone and, when
     * all-files access is granted, adopts files in Download/JODX that the index
     * does not know (this is the Refresh button on the Downloads screen).
     * Does file work, so call it off the main thread.
     */
    fun refreshDownloads() {
        loadDownloadedSongs()
        loadDownloadedVideos()
        recoverOrphanedDownloads(force = true)
    }

    /** Delete a completed video download. */
    fun deleteVideoDownload(videoId: String) {
        val current = _downloadedVideos.value
        val video = current.find { it.id == videoId } ?: return
        storage.delete(video.uri)
        captionStore.delete(videoId)
        _downloadedVideos.value = current - video
        saveVideoMetadata()
    }

    fun deleteDownload(songId: String) {
        val currentList = _downloadedSongs.value.toMutableList()
        val songToDelete = currentList.find { it.id == songId } ?: return

        songToDelete.uri?.let { uri ->
            if (uri.scheme == "file") {
                // Legacy entry that never made it through migration.
                uri.path?.let { File(it).delete() }
            } else {
                storage.delete(uri)
            }
        }
        listOfNotNull(songToDelete.albumArtUri, songToDelete.lyricsUri)
            .filter(storage::isMusicCompanion)
            .forEach(storage::delete)

        currentList.remove(songToDelete)
        _downloadedSongs.value = currentList
        saveMetadata()
        pruneEmptyDownloadedPlaylists()
    }

    fun isDownloaded(songId: String): Boolean {
        return _downloadedSongs.value.any { it.id == songId }
    }
    
    fun getDownloadStatus(songId: String): DownloadStatus {
        if (isDownloaded(songId)) return DownloadStatus.DOWNLOADED
        // The progress map distinguishes queued from in-flight from failed;
        // downloadingIds only says "somewhere in the pipeline".
        _downloadProgress.value[songId]?.let { return it.status }
        if (_downloadingIds.value.contains(songId)) return DownloadStatus.QUEUED
        return DownloadStatus.NOT_DOWNLOADED
    }
    
    /**
     * A song the user already had on the device, as opposed to one JODX
     * downloaded. Previously inferred from the file living outside filesDir,
     * which stopped working once downloads moved to shared storage - our own
     * downloads are outside filesDir now too. Membership in the downloaded set
     * is the direct question.
     */
    fun isLocalOriginal(song: Song): Boolean {
        return song.source == SongSource.LOCAL && !isDownloaded(song.id)
    }

    fun clearFailedDownloads() {
        _downloadProgress.value.values
            .filter { it.status == DownloadStatus.FAILED }
            .forEach { checkpoints.remove(it.songId) }
        _downloadProgress.update { snapshot ->
            val current = snapshot.toMutableMap()
        current.entries.removeAll { it.value.status == DownloadStatus.FAILED }
            current
        }
    }
}


/**
 * A video+audio pair the phone can decode, any codec. Used by the download
 * worker and the quality sheet so both offer the same choices.
 */
internal fun VideoQuality.isSplitDownloadable(): Boolean {
    if (isDASH || isLive || audioUrl == null) return false
    val codec = codec
    if (codec.isNullOrBlank()) return true
    return DeviceVideoDecoders.score(codec, width, height, frameRate) > 0
}

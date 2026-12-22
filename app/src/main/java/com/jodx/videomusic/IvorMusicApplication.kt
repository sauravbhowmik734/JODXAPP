package com.jodx.videomusic

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.jodx.videomusic.data.CrashReporter
import com.jodx.videomusic.data.LocalVideoThumbnail
import com.jodx.videomusic.data.LocalVideoThumbnailFetcher

class IvorMusicApplication : Application(), ImageLoaderFactory {

    override fun onCreate() {
        super.onCreate()
        // Installed before anything else can crash, so the bug reporter has a
        // file to offer on the next launch. It wraps - never replaces - the
        // platform handler.
        CrashReporter.install(this)
        // Learns whether the connection is weak, so every request can be patient
        // with it. Must never block or fail startup.
        com.jodx.videomusic.data.NetworkHealth.start(this)
        // Reconcile the persisted periodic job with the user's current opt-in.
        // The setting handler does the same immediately when the value changes.
        com.jodx.videomusic.work.UploadCheckWorker.sync(this)
        com.jodx.videomusic.work.MusicReleaseCheckWorker.sync(this)
        // Loads the cached AI-artist blocklist and refreshes it once a day, off the main thread.
        com.jodx.videomusic.data.AiArtistBlocklist.start(this)
        com.jodx.videomusic.work.ScheduledBackupWorker.sync(this)
        // Discord Rich Presence (no-ops until the user turns it on in Settings
        // AND the Discord app is installed and signed in).
        // Observes playback state only; it can never affect audio delivery,
        // and every failure stays contained so a missing Discord install
        // cannot reach startup.
        com.jodx.videomusic.presence.DiscordPresenceManager.start(this)
        com.jodx.videomusic.spotify.SpotifySession.init(this)
    }

    /**
     * The one Coil loader for the whole process. AsyncImage and every direct
     * ImageRequest (artwork color extraction, notification artwork, downloads)
     * resolve to this instance through Context.imageLoader, so they share one
     * memory cache, one disk cache and one connection pool instead of each
     * call site building its own loader.
     *
     * The only component added is the device-video frame fetcher, which is
     * keyed on its own [LocalVideoThumbnail] model and so cannot affect any
     * other image: every existing request still resolves exactly as it did.
     */
    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            // Thumbnails and avatars get the same patience as API calls:
            // Coil's stock client gives up after 10 s and never retries, so on
            // a weak connection the pictures stayed blank.
            .callFactory {
                okhttp3.OkHttpClient.Builder()
                    .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
                    .addInterceptor(com.jodx.videomusic.data.ResilientInterceptor(this))
                    .build()
            }
            // Scrolling back through a feed draws from memory, not the network or a decode.
            .memoryCache {
                coil.memory.MemoryCache.Builder(this)
                    .maxSizePercent(0.30)
                    .build()
            }
            .diskCache {
                coil.disk.DiskCache.Builder()
                    .directory(java.io.File(cacheDir, "image_cache"))
                    .maxSizeBytes(256L * 1024 * 1024)
                    .build()
            }
            // YouTube thumbnails never change for a given URL; reuse the stored copy.
            .respectCacheHeaders(false)
            .components {
                add(LocalVideoThumbnailFetcher.Factory(this@IvorMusicApplication))
                add(LocalVideoThumbnailFetcher.ThumbnailKeyer())
            }
            .build()
}

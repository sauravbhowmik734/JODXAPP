package com.jodx.videomusic.work

import android.content.Context
import com.jodx.videomusic.data.LocalSubscriptionsRepository
import com.jodx.videomusic.data.MusicReleaseNotification
import com.jodx.videomusic.data.MusicReleaseReason
import com.jodx.videomusic.data.MusicReleaseStore
import com.jodx.videomusic.data.ProfileManager
import com.jodx.videomusic.data.SessionManager
import com.jodx.videomusic.data.SimilarArtist
import com.jodx.videomusic.data.StatsRepository
import com.jodx.videomusic.data.ThemePreferences
import com.jodx.videomusic.data.YouTubeRateLimit
import com.jodx.videomusic.data.YouTubeRepository
import com.jodx.videomusic.ui.home.primaryArtist
import com.jodx.videomusic.ui.home.topArtistsFrom
import com.jodx.videomusic.util.KLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore

/**
 * Looks for releases the user has not been told about, from the artists the
 * active profile cares about.
 *
 * It is the one routine behind both halves of the music release bell: the
 * background worker (which then also posts to the phone) and the bell's own
 * sheet (which only shows). Whoever runs it, the new releases land in
 * [MusicReleaseStore], so the bell is the same either way.
 *
 * **Where the artists come from**, in this order and de-duplicated by name:
 *  1. what is playing now - the newest play in the history - and then the Home
 *     screen's own Top artists ([topArtistsFrom]), reason LISTENED;
 *  2. channels followed on this device and, when signed in, the account's
 *     subscriptions, reason FOLLOWED. There can be hundreds, so each round
 *     reads a few, a different few each day, and an id that has no music
 *     releases (a plain creator channel) is remembered and not asked again;
 *  3. up to [MAX_RELATED] artists from "Fans might also like" of the ones in 1,
 *     reason RELATED: a find or two from smaller names around the user's taste,
 *     each announced once on first sight with its newest release.
 *
 * **An artist's releases cost one artist page each**, which is several
 * requests, so a round reads at most [MAX_SOURCES] artists plus the related
 * ones, [CONCURRENCY] at a time, and stands down while a rate-limit hold is on.
 * A failed artist only costs that artist this round; nothing is marked seen
 * for it.
 */
internal class MusicReleaseChecker(context: Context) {

    private val appContext = context.applicationContext
    private val store = MusicReleaseStore(appContext)

    /** One artist to read: a name, an id when already known, and why they are here. */
    private data class Source(val name: String, val id: String?, val reason: MusicReleaseReason) {
        val key: String get() = name.trim().lowercase()
    }

    /** What reading one artist gave: news, and who sits around them. */
    private data class Read(
        val news: List<MusicReleaseNotification> = emptyList(),
        val similar: List<SimilarArtist> = emptyList(),
    )

    /**
     * Run one check for the active profile and return what is new, newest first.
     * A baseline round (first time an artist is read) returns nothing by design,
     * except for the related artists, which are announced on first sight.
     */
    suspend fun check(): List<MusicReleaseNotification> {
        // Local only means no network from the app; this is nothing but network.
        if (ThemePreferences.isLocalOnly(appContext)) return emptyList()
        val profileId = ProfileManager.activeProfileId(appContext)

        val history = StatsRepository(appContext).loadHistory()
        val now = System.currentTimeMillis()
        val repository = YouTubeRepository(appContext)

        // 1. What is playing now, then the usual suspects.
        val listened = buildList {
            history.firstOrNull()?.let { primaryArtist(it.artist) }?.let { add(it) }
            topArtistsFrom(history, now, limit = MAX_LISTENED).forEach { add(it.name) }
        }.map { Source(it, null, MusicReleaseReason.LISTENED) }

        if (YouTubeRateLimit.isHeld()) {
            KLog.w(TAG, "Release check skipped: rate limited")
            return emptyList()
        }

        // 2. Follows and subscriptions. A failed account list only means none
        // of them this round.
        val followed = try {
            val local = LocalSubscriptionsRepository(appContext).getAll()
                .map { Source(it.name, it.channelId, MusicReleaseReason.FOLLOWED) }
            val account = if (SessionManager(appContext).isLoggedIn()) {
                repository.getSubscribedChannels()
                    .map { Source(it.name, it.channelId, MusicReleaseReason.FOLLOWED) }
            } else {
                emptyList()
            }
            (local + account)
                .filter { it.id != null && !store.isNoMusic(it.id) }
                // A different few each day, so a long list is covered over time.
                .shuffled(java.util.Random(now / DAY_MS))
                .take(MAX_FOLLOWED)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }

        val sources = (listened + followed).distinctBy { it.key }.take(MAX_SOURCES)
        if (sources.isEmpty()) {
            store.markChecked(profileId)
            return emptyList()
        }

        val gate = Semaphore(CONCURRENCY)
        val reads = coroutineScope {
            sources.map { source ->
                async<Pair<Source, Read>> {
                    gate.acquire()
                    try {
                        source to readArtist(repository, profileId, source)
                    } finally {
                        gate.release()
                    }
                }
            }.awaitAll()
        }

        // 3. A find or two from around what is listened to, the current artist's
        // neighbours first.
        val taken = sources.mapTo(HashSet()) { it.key }
        val related = reads
            .filter { (source, _) -> source.reason == MusicReleaseReason.LISTENED }
            .flatMap { (_, read) -> read.similar }
            .filter { it.name.isNotBlank() && it.id.startsWith("UC") }
            .distinctBy { it.id }
            .filter { it.name.trim().lowercase() !in taken && !store.hasBaseline(profileId, it.id.lowercase()) }
            .take(MAX_RELATED)
        val suggestions = coroutineScope {
            related.map { artist ->
                async<Read> {
                    gate.acquire()
                    try {
                        readArtist(
                            repository, profileId,
                            Source(artist.name, artist.id, MusicReleaseReason.RELATED)
                        )
                    } finally {
                        gate.release()
                    }
                }
            }.awaitAll()
        }

        // The profile may have been switched while the round ran; what was
        // recorded went under the profile read at the start, which is right.
        store.markChecked(profileId)
        return (reads.flatMap { it.second.news } + suggestions.flatMap { it.news })
            .sortedByDescending { it.releaseYear ?: 0 }
    }

    /** One artist's page, folded into the store. Never throws except to cancel. */
    private suspend fun readArtist(
        repository: YouTubeRepository,
        profileId: String,
        source: Source,
    ): Read {
        try {
            // A sibling tripped the limit mid-round; the rest stand down rather
            // than each finding out the hard way.
            if (YouTubeRateLimit.isHeld()) return Read()
            val artistId = source.id
                ?: store.cachedArtistId(source.key)
                ?: resolveArtistId(repository, source.name)?.also { store.cacheArtistId(source.key, it) }
                ?: return Read()
            val page = repository.getArtistPage(artistId) ?: return Read()
            val releases = page.albums + page.singles
            if (releases.isEmpty()) {
                // A creator's channel, not an artist: not worth a page a round.
                if (source.reason == MusicReleaseReason.FOLLOWED) store.markNoMusic(artistId)
                return Read(similar = page.similarArtists)
            }
            val related = source.reason == MusicReleaseReason.RELATED
            val news = store.record(
                profileId = profileId,
                // A related artist is keyed by id so a later round can tell it
                // has already been announced (see the filter in check()).
                artistKey = if (related) artistId.lowercase() else source.key,
                artistName = page.name.ifBlank { source.name },
                artistId = artistId,
                releases = if (related) {
                    // The newest one only: a find, not a discography.
                    listOfNotNull(releases.maxByOrNull { it.releaseYear ?: 0 })
                } else {
                    releases
                },
                reason = source.reason,
                announceFirstSight = related,
                maxNew = if (related) 1 else MusicReleaseStore.MAX_NEW_PER_ARTIST,
            )
            return Read(news = news, similar = page.similarArtists)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            KLog.w(TAG, "Release check failed for ${source.name}: ${e.message}")
            return Read()
        }
    }

    /**
     * The artist behind a name from the listening history, which carries a
     * name and no id. Only an exact (case-insensitive) match is taken: a wrong
     * artist's releases under somebody's taste is worse than a missing one.
     */
    private suspend fun resolveArtistId(repository: YouTubeRepository, name: String): String? =
        repository.searchArtists(name)
            .firstOrNull { it.name.trim().equals(name.trim(), ignoreCase = true) && it.id.startsWith("UC") }
            ?.id

    companion object {
        private const val TAG = "MusicReleaseChecker"
        /** The most-played artists read each round, the one playing now among them. */
        private const val MAX_LISTENED = 10
        private const val MAX_FOLLOWED = 6
        private const val MAX_SOURCES = 16
        private const val MAX_RELATED = 2
        private const val CONCURRENCY = 3
        private const val DAY_MS = 24L * 60 * 60 * 1000
        /** A reopened sheet within this long of a check shows what it has. */
        const val FRESH_FOR_MS = 30L * 60 * 1000
    }
}

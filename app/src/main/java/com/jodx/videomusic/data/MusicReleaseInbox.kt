package com.jodx.videomusic.data

import android.content.Context
import com.jodx.videomusic.util.KLog
import org.json.JSONArray
import org.json.JSONObject

/** Why a release is in the bell, which the row says when it is not the obvious reason. */
enum class MusicReleaseReason { LISTENED, FOLLOWED, RELATED }

/**
 * One entry of the music release bell: an artist this profile listens to has a
 * release the device had not seen before.
 *
 * It names the release the way an album row elsewhere does ([url] is the same
 * `/browse/MPREb...` or playlist address a [PlaylistDisplayItem] carries), so a
 * tap opens it through the Library's existing album page.
 */
data class MusicReleaseNotification(
    /** The release's own id (`MPREb...`): what "already seen" is decided by. */
    val id: String,
    val artistName: String,
    val artistId: String,
    val title: String,
    val url: String,
    val thumbnailUrl: String? = null,
    val releaseType: MusicReleaseType? = null,
    val releaseYear: Int? = null,
    /** When this device first saw the release, which is the time the row shows. */
    val firstSeenMs: Long,
    val isRead: Boolean = false,
    val reason: MusicReleaseReason = MusicReleaseReason.LISTENED,
) {
    /** The release as the Library's album page wants to be handed it. */
    fun toDisplayItem(): PlaylistDisplayItem = PlaylistDisplayItem(
        name = title,
        url = url,
        uploaderName = artistName,
        thumbnailUrl = thumbnailUrl,
        releaseType = releaseType,
        releaseYear = releaseYear,
    )
}

/**
 * What this device has told a profile about new releases, and what it has
 * already seen from each artist so that nothing is told twice.
 *
 * **First sight of an artist sets a baseline silently**, exactly as the upload
 * check does for a channel: following an artist should not greet you with their
 * whole discography. Only a release that appears after that is news.
 *
 * Keyed by profile id directly, like [NotificationHistoryStore]: a listening
 * history is one profile's, so its releases must not show up under another. A
 * cache rather than user data - rebuilt by listening and checking - so it has
 * its own preference file and is deliberately absent from [BackupRepository].
 *
 * Writes are synchronised because two callers share the file: the background
 * worker and the sheet's own refresh.
 */
internal class MusicReleaseStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** The inbox, newest first. */
    @Synchronized
    fun items(profileId: String): List<MusicReleaseNotification> = readItems(profileId)

    @Synchronized
    fun unreadCount(profileId: String): Int = readItems(profileId).count { !it.isRead }

    @Synchronized
    fun markAllRead(profileId: String) {
        val items = readItems(profileId)
        if (items.none { !it.isRead }) return
        writeItems(profileId, items.map { it.copy(isRead = true) })
    }

    /**
     * Fold what a check found for one artist into the store and return the
     * releases that are news (empty on a baseline, and for an artist whose
     * releases were all known).
     *
     * [releases] is the artist's whole discography as served, so a release is
     * new only by not being in the set remembered for them.
     */
    @Synchronized
    fun record(
        profileId: String,
        artistKey: String,
        artistName: String,
        artistId: String,
        releases: List<PlaylistDisplayItem>,
        reason: MusicReleaseReason = MusicReleaseReason.LISTENED,
        // A suggestion is announced on first sight (its newest release), where
        // an artist already followed only announces what appears afterwards.
        announceFirstSight: Boolean = false,
        maxNew: Int = MAX_NEW_PER_ARTIST,
        nowMs: Long = System.currentTimeMillis(),
    ): List<MusicReleaseNotification> {
        val currentIds = releases.map { it.id }.filter { it.isNotBlank() }
        if (currentIds.isEmpty()) return emptyList()

        val knownKey = knownKey(profileId, artistKey)
        val known = prefs.getStringSet(knownKey, null)
        if (known == null && !announceFirstSight) {
            // Baseline: remember, tell nobody.
            prefs.edit().putStringSet(knownKey, currentIds.toSet()).apply()
            return emptyList()
        }
        val knownIds: Set<String> = known ?: emptySet()

        val fresh = releases
            .filter { it.id.isNotBlank() && it.id !in knownIds }
            .distinctBy { it.id }
            .take(maxNew)
            .map { release ->
                MusicReleaseNotification(
                    id = release.id,
                    artistName = artistName,
                    artistId = artistId,
                    title = release.name,
                    url = release.url,
                    thumbnailUrl = release.thumbnailUrl,
                    releaseType = release.releaseType,
                    releaseYear = release.releaseYear,
                    firstSeenMs = nowMs,
                    reason = reason,
                )
            }
        // Remember everything served, not just what was kept: a seventh new
        // release dropped by the cap must not come back as news next round.
        prefs.edit().putStringSet(knownKey, knownIds + currentIds).apply()
        if (fresh.isEmpty()) return emptyList()

        val existing = readItems(profileId)
        val have = existing.mapTo(HashSet()) { it.id }
        val merged = (fresh.filter { it.id !in have } + existing)
            .take(MAX_ITEMS)
        writeItems(profileId, merged)
        return fresh.filter { it.id !in have }
    }

    /** Whether this profile has already read (and so remembered) this artist's releases. */
    @Synchronized
    fun hasBaseline(profileId: String, artistKey: String): Boolean =
        prefs.getStringSet(knownKey(profileId, artistKey), null) != null

    /** Ids that turned out to have no music releases (a plain channel), so they are not asked again. */
    @Synchronized
    fun isNoMusic(artistId: String): Boolean =
        prefs.getStringSet(NO_MUSIC_KEY, emptySet()).orEmpty().contains(artistId)

    @Synchronized
    fun markNoMusic(artistId: String) {
        val now = prefs.getStringSet(NO_MUSIC_KEY, emptySet()).orEmpty()
        prefs.edit().putStringSet(NO_MUSIC_KEY, now + artistId).apply()
    }

    /** The artist id found for a name, so the next check does not search again. */
    @Synchronized
    fun cachedArtistId(artistKey: String): String? =
        prefs.getString("$ARTIST_ID_PREFIX$artistKey", null)?.takeIf { it.isNotBlank() }

    @Synchronized
    fun cacheArtistId(artistKey: String, artistId: String) {
        prefs.edit().putString("$ARTIST_ID_PREFIX$artistKey", artistId).apply()
    }

    /** Whether [artistKey] has ever been read for [profileId], suggested or followed. */
    @Synchronized
    fun hasSeenArtist(profileId: String, artistKey: String): Boolean =
        prefs.contains(knownKey(profileId, artistKey))

    /** When suggestions were last added, so they stay a once-a-day extra. */
    @Synchronized
    fun lastDiscoveryMs(profileId: String): Long = prefs.getLong("$DISCOVERY_PREFIX$profileId", 0L)

    @Synchronized
    fun markDiscovery(profileId: String, nowMs: Long = System.currentTimeMillis()) {
        prefs.edit().putLong("$DISCOVERY_PREFIX$profileId", nowMs).apply()
    }

    /** When the last check for [profileId] finished, so a reopened sheet need not repeat it. */
    @Synchronized
    fun lastCheckedMs(profileId: String): Long = prefs.getLong("$CHECKED_PREFIX$profileId", 0L)

    @Synchronized
    fun markChecked(profileId: String, nowMs: Long = System.currentTimeMillis()) {
        prefs.edit().putLong("$CHECKED_PREFIX$profileId", nowMs).apply()
    }

    private fun readItems(profileId: String): List<MusicReleaseNotification> {
        val raw = prefs.getString(itemsKey(profileId), null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(::fromJson) }
                .take(MAX_ITEMS) // an older, longer list is trimmed to the newest 30 too
        } catch (e: org.json.JSONException) {
            KLog.w(TAG, "Dropping unreadable release history", e)
            emptyList()
        }
    }

    private fun writeItems(profileId: String, items: List<MusicReleaseNotification>) {
        val array = JSONArray()
        items.forEach { array.put(toJson(it)) }
        prefs.edit().putString(itemsKey(profileId), array.toString()).apply()
    }

    private fun toJson(item: MusicReleaseNotification) = JSONObject().apply {
        put("id", item.id)
        put("artist", item.artistName)
        put("artistId", item.artistId)
        put("title", item.title)
        put("url", item.url)
        put("thumb", item.thumbnailUrl ?: JSONObject.NULL)
        put("type", item.releaseType?.name ?: JSONObject.NULL)
        put("year", item.releaseYear ?: JSONObject.NULL)
        put("seen", item.firstSeenMs)
        put("read", item.isRead)
        put("reason", item.reason.name)
    }

    private fun fromJson(obj: JSONObject): MusicReleaseNotification? {
        val id = obj.optString("id").takeIf { it.isNotBlank() } ?: return null
        val title = obj.optString("title").takeIf { it.isNotBlank() } ?: return null
        val url = obj.optString("url").takeIf { it.isNotBlank() } ?: return null
        fun text(key: String) = obj.optString(key).takeIf { it.isNotBlank() && !obj.isNull(key) }
        return MusicReleaseNotification(
            id = id,
            artistName = obj.optString("artist"),
            artistId = obj.optString("artistId"),
            title = title,
            url = url,
            thumbnailUrl = text("thumb"),
            releaseType = text("type")?.let { name ->
                MusicReleaseType.entries.firstOrNull { it.name == name }
            },
            releaseYear = if (obj.isNull("year")) null else obj.optInt("year").takeIf { it > 0 },
            firstSeenMs = obj.optLong("seen"),
            isRead = obj.optBoolean("read", false),
            reason = MusicReleaseReason.entries.firstOrNull { it.name == obj.optString("reason") }
                ?: MusicReleaseReason.LISTENED,
        )
    }

    private fun itemsKey(profileId: String) = "$ITEMS_PREFIX$profileId"
    private fun knownKey(profileId: String, artistKey: String) = "$KNOWN_PREFIX${profileId}_$artistKey"

    companion object {
        private const val TAG = "MusicReleaseStore"
        private const val PREFS_NAME = "music_release_inbox"
        private const val ITEMS_PREFIX = "items_"
        private const val KNOWN_PREFIX = "known_"
        private const val ARTIST_ID_PREFIX = "artist_id_"
        private const val CHECKED_PREFIX = "checked_"
        private const val NO_MUSIC_KEY = "no_music_ids"
        private const val DISCOVERY_PREFIX = "discovery_"

        /** A busy week for one artist is an album and a few singles. */
        const val MAX_NEW_PER_ARTIST = 4
        /** Only the newest 30 releases are kept; older ones drop off as new ones arrive. */
        const val MAX_ITEMS = 30
    }
}

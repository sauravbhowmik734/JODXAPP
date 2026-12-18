package com.jodx.videomusic.discord

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * What the Discord Integration page edits.
 *
 * Two modes:
 * - Automatic (default): JODX decides everything about the card.
 * - Manual: every field below that the user has changed overrides JODX's
 *   choice; a field left empty/untouched stays automatic.
 */
data class DiscordUiSettings(
    val auto: Boolean = true,
    val useDetails: Boolean = true,
    val advanced: Boolean = false,
    val status: String = DiscordDefaults.USER_STATUS,
    val activityType: Int = DiscordActivity.TYPE_LISTENING,
    val activityName: String = "",
    val button1On: Boolean = true,
    val button1Label: String = "",
    val button1Url: String = "",
    val button2On: Boolean = true,
    val button2Label: String = "",
    val button2Url: String = "",
)

object DiscordSettings {
    private const val FILE = "discord_integration"
    private var prefs: SharedPreferences? = null
    private val _state = MutableStateFlow(DiscordUiSettings())
    val state: StateFlow<DiscordUiSettings> = _state

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        prefs = p
        _state.value = DiscordUiSettings(
            auto = p.getBoolean("auto", true),
            useDetails = p.getBoolean("use_details", true),
            advanced = p.getBoolean("advanced", false),
            status = p.getString("status", DiscordDefaults.USER_STATUS) ?: DiscordDefaults.USER_STATUS,
            activityType = p.getInt("activity_type", DiscordActivity.TYPE_LISTENING),
            activityName = p.getString("activity_name", "") ?: "",
            button1On = p.getBoolean("b1_on", true),
            button1Label = p.getString("b1_label", "") ?: "",
            button1Url = p.getString("b1_url", "") ?: "",
            button2On = p.getBoolean("b2_on", true),
            button2Label = p.getString("b2_label", "") ?: "",
            button2Url = p.getString("b2_url", "") ?: "",
        )
    }

    fun update(block: (DiscordUiSettings) -> DiscordUiSettings) {
        val s = block(_state.value)
        _state.value = s
        prefs?.edit()
            ?.putBoolean("auto", s.auto)?.putBoolean("use_details", s.useDetails)
            ?.putBoolean("advanced", s.advanced)?.putString("status", s.status)
            ?.putInt("activity_type", s.activityType)?.putString("activity_name", s.activityName)
            ?.putBoolean("b1_on", s.button1On)?.putString("b1_label", s.button1Label)
            ?.putString("b1_url", s.button1Url)?.putBoolean("b2_on", s.button2On)
            ?.putString("b2_label", s.button2Label)?.putString("b2_url", s.button2Url)
            ?.apply()
        runCatching { DiscordRpcManager.notifySettingsChanged() }
    }

    /** Replaces {song_name}, {artist_name} and {album_name}. */
    fun fill(template: String, song: String?, artist: String?, album: String?): String =
        template
            .replace("{song_name}", song.orEmpty())
            .replace("{artist_name}", artist.orEmpty())
            .replace("{album_name}", album.orEmpty())

    fun statusOf(): PresenceStatus {
        val s = _state.value
        if (s.auto) return PresenceStatus.Online
        return PresenceStatus.values().firstOrNull { it.wire == s.status } ?: PresenceStatus.Online
    }

    /**
     * Applies the user's choices to the card JODX built. Automatic mode only
     * honours nothing but the card itself; Manual overrides just the fields
     * the user filled in.
     */
    fun apply(a: DiscordActivity, song: String?, artist: String?, album: String?): DiscordActivity {
        val s = _state.value
        if (s.auto) return a
        var out = a
        if (!s.useDetails) {
            out = out.copy(details = a.state, state = a.details ?: a.state)
        }
        out = out.copy(activityType = s.activityType)
        if (s.activityName.isNotBlank()) out = out.copy(name = fill(s.activityName, song, artist, album))
        out = out.copy(
            button1Label = if (!s.button1On) null else s.button1Label.takeIf { it.isNotBlank() }
                ?.let { fill(it, song, artist, album) } ?: out.button1Label,
            button1Url = if (!s.button1On) null else s.button1Url.takeIf { it.isNotBlank() }
                ?.let { fill(it, song, artist, album) } ?: out.button1Url,
            button2Label = if (!s.button2On) null else s.button2Label.takeIf { it.isNotBlank() }
                ?.let { fill(it, song, artist, album) } ?: out.button2Label,
            button2Url = if (!s.button2On) null else s.button2Url.takeIf { it.isNotBlank() }
                ?.let { fill(it, song, artist, album) } ?: out.button2Url,
        )
        return out
    }
}

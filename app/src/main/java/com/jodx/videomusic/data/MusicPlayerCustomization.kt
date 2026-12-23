package com.jodx.videomusic.data

/**
 * How loud a track may play before normalisation turns it down.
 *
 * Normalisation only ever attenuates (see [TrackLoudnessStore.gainFor]), so a
 * level moves the line where attenuation starts: [LOUD] leaves more of the
 * original punch, [QUIET] brings loud masters further down.
 *
 * Stored by [id]; ids are frozen.
 */
enum class MusicLoudnessLevel(val id: String, val offsetDb: Float) {
    LOUD("loud", -4f),
    BALANCED("balanced", 0f),
    QUIET("quiet", 4f);

    companion object {
        fun fromId(id: String?): MusicLoudnessLevel = entries.firstOrNull { it.id == id } ?: BALANCED
    }
}

/**
 * Which days the automatic sleep timer is allowed to start on. A night counts
 * for the day it starts on. Stored by [id]; ids are frozen.
 */
enum class AutoSleepDays(val id: String) {
    DAILY("daily"),
    WEEKDAYS("weekdays"),
    WEEKENDS("weekends");

    /** [dayOfWeek] is `java.util.Calendar.DAY_OF_WEEK` (Sunday is 1). */
    fun allows(dayOfWeek: Int): Boolean {
        val weekend = dayOfWeek == java.util.Calendar.SATURDAY || dayOfWeek == java.util.Calendar.SUNDAY
        return when (this) {
            DAILY -> true
            WEEKDAYS -> !weekend
            WEEKENDS -> weekend
        }
    }

    companion object {
        fun fromId(id: String?): AutoSleepDays = entries.firstOrNull { it.id == id } ?: DAILY
    }
}

/**
 * The music player's behaviour switches, one snapshot for the "Player and
 * audio" page. The page reads and writes it through its own `ThemePreferences`;
 * the service and view models that act on a value read it fresh
 * ([ThemePreferences.readMusicPlayer]) at decision time, because flows do not
 * cross instances.
 *
 * Defaults keep what the app did before each switch existed.
 */
data class MusicPlayerCustomization(
    /** Do not take audio focus: music keeps playing under other apps' sound. Off by default. */
    val playOverOtherAudio: Boolean = false,
    /** Where normalisation starts turning loud tracks down. Only used while Normalise volume is on. */
    val loudnessLevel: MusicLoudnessLevel = MusicLoudnessLevel.BALANCED,
    /** Hold the screen on while the full player is open and playing. */
    val keepScreenOn: Boolean = true,
    /** Save the queue so the next launch picks up where playback stopped. */
    val persistentQueue: Boolean = true,
    /** Remember shuffle and repeat between launches. */
    val rememberShuffleAndRepeat: Boolean = true,
    /** Do not top the queue up with recommendations while repeat-all is on. */
    val disableLoadMoreWhenRepeatAll: Boolean = false,
    /** Download a song when it is liked. */
    val autoDownloadOnLike: Boolean = false,
    /** Adding a song already in the queue does nothing. */
    val preventDuplicatesInQueue: Boolean = false,
    /** Move on to the next song when one cannot be played, instead of stopping. */
    val autoSkipOnError: Boolean = true,
    /** Swiping JODX away from recents stops the music, even while it plays. */
    val stopOnTaskClear: Boolean = false,
    /** Pause when the media volume is turned all the way down. */
    val pauseOnMute: Boolean = false,
    /** Picking another song while paused keeps playback paused instead of starting it. */
    val keepPausedOnSongChange: Boolean = false,
    /** Resume the music when Bluetooth audio connects. */
    val resumeOnBluetoothConnect: Boolean = false,
    /** New songs added to a playlist go to the top instead of the end. */
    val addToPlaylistAtTop: Boolean = false,
    /** Screenshots, screen recording and the recents preview are blocked. */
    val blockScreenshots: Boolean = false,
    /** Keep shuffle on when a new song or playlist is started. Off: a plain play turns it off. */
    val persistentShuffle: Boolean = true,
    /** Play on into the next song. Off: playback pauses at the end of every song. */
    val autoplay: Boolean = true,
    /** A song started on its own is topped up with songs like it. Needs the automatic queue on. */
    val autoRadioQueue: Boolean = true,
    /** Tape-style speed: the pitch follows the playback speed instead of staying put. */
    val varispeed: Boolean = false,
    /** Start the sleep timer by itself when music plays inside the window below. */
    val autoSleepTimer: Boolean = false,
    /** Hour of the day, 0-23, the window opens. */
    val autoSleepStartHour: Int = 22,
    /** Hour of the day, 0-23, the window closes. May be earlier than the start: the window crosses midnight. */
    val autoSleepEndHour: Int = 6,
    val autoSleepDays: AutoSleepDays = AutoSleepDays.DAILY,
    /** Minutes the automatic timer runs for. */
    val autoSleepMinutes: Int = 30,
    /**
     * Video Canvas: the song's own video, cut down to a few of its best moments and dissolved
     * into one another, plays in place of the cover in the full player. Off by default.
     */
    val videoCanvas: Boolean = false,
    /** Video Canvas waits for an unmetered Wi-Fi connection when this is on. Off by default: it works on mobile data too. */
    val videoCanvasWifiOnly: Boolean = false,
    /** Video Canvas picture height in pixels (144, 240, 360, 480 or 720); 0 follows the network. */
    val videoCanvasResolution: Int = 0,
) {
    /** Whether [hour] on [dayOfWeek] falls inside the automatic sleep window. */
    fun inAutoSleepWindow(hour: Int, dayOfWeek: Int): Boolean {
        if (!autoSleepTimer) return false
        val crossesMidnight = autoSleepStartHour > autoSleepEndHour
        val inside = if (crossesMidnight) hour >= autoSleepStartHour || hour < autoSleepEndHour
        else hour in autoSleepStartHour until autoSleepEndHour
        if (!inside) return false
        // After midnight the night belongs to the day before.
        val startedOn = if (crossesMidnight && hour < autoSleepEndHour) {
            if (dayOfWeek == java.util.Calendar.SUNDAY) java.util.Calendar.SATURDAY else dayOfWeek - 1
        } else dayOfWeek
        return autoSleepDays.allows(startedOn)
    }
}

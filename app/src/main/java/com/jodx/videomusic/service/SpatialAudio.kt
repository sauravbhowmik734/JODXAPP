package com.jodx.videomusic.service

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The three ways a song can be heard. Stored by [storageId], never the ordinal. */
enum class SpatialMode(val storageId: String) {
    NORMAL("normal"),
    EIGHT_D("8d"),
    THREE_SIXTY("360");

    companion object {
        fun fromStorageId(value: String?): SpatialMode =
            entries.firstOrNull { it.storageId == value } ?: NORMAL
    }
}

/**
 * The live settings of 8D and 360° music.
 *
 * One process-wide object, like [VisualizerBus]: the song options sheet writes
 * it, the audio processors of both crossfade engines read it on the audio
 * thread, and nothing has to be restarted for a change to be heard.
 *
 * "Use on all music" off means the chosen mode belongs to the song it was
 * picked on ([pinnedTrackId]); the moment another song becomes current the
 * effective mode is Normal again, and picking it is a manual act.
 */
object SpatialAudio {

    private const val PREFS_NAME = "ivor_music_theme_prefs"
    private const val KEY_MODE = "spatial_mode"
    private const val KEY_ALL = "spatial_use_all"
    private const val KEY_SPEED_8D = "spatial_speed_8d"
    private const val KEY_DEPTH_8D = "spatial_depth_8d"
    private const val KEY_SPEED_360 = "spatial_speed_360"
    private const val KEY_DEPTH_360 = "spatial_depth_360"
    private const val KEY_DIST_360 = "spatial_distance_360"

    private var prefs: SharedPreferences? = null

    private val _mode = MutableStateFlow(SpatialMode.NORMAL)
    /** The mode the person picked. See [effectiveMode] for what is heard. */
    val mode: StateFlow<SpatialMode> = _mode.asStateFlow()

    private val _useForAll = MutableStateFlow(true)
    val useForAll: StateFlow<Boolean> = _useForAll.asStateFlow()

    private val _speed8d = MutableStateFlow(0.5f)
    val speed8d: StateFlow<Float> = _speed8d.asStateFlow()
    private val _depth8d = MutableStateFlow(0.8f)
    val depth8d: StateFlow<Float> = _depth8d.asStateFlow()
    private val _speed360 = MutableStateFlow(0.4f)
    val speed360: StateFlow<Float> = _speed360.asStateFlow()
    private val _depth360 = MutableStateFlow(0.8f)
    val depth360: StateFlow<Float> = _depth360.asStateFlow()
    private val _distance360 = MutableStateFlow(0.2f)
    val distance360: StateFlow<Float> = _distance360.asStateFlow()

    private val _effective = MutableStateFlow(SpatialMode.NORMAL)
    /** What is actually being applied to the song that is playing. */
    val effectiveMode: StateFlow<SpatialMode> = _effective.asStateFlow()

    private var pinnedTrackId: String? = null
    private var currentTrackId: String? = null

    // Audio-thread copies.
    @Volatile var audioMode: SpatialMode = SpatialMode.NORMAL; private set
    @Volatile var audioSpeed8d = 0.5f; private set
    @Volatile var audioDepth8d = 0.8f; private set
    @Volatile var audioSpeed360 = 0.4f; private set
    @Volatile var audioDepth360 = 0.8f; private set
    @Volatile var audioDistance360 = 0.2f; private set

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = p
        _useForAll.value = p.getBoolean(KEY_ALL, true)
        _speed8d.value = p.getFloat(KEY_SPEED_8D, 0.5f)
        _depth8d.value = p.getFloat(KEY_DEPTH_8D, 0.8f)
        _speed360.value = p.getFloat(KEY_SPEED_360, 0.4f)
        _depth360.value = p.getFloat(KEY_DEPTH_360, 0.8f)
        _distance360.value = p.getFloat(KEY_DIST_360, 0.2f)
        // A per-song choice does not outlive the process: nothing is pinned.
        _mode.value = if (_useForAll.value) {
            SpatialMode.fromStorageId(p.getString(KEY_MODE, null))
        } else SpatialMode.NORMAL
        publish()
    }

    /** Called whenever a different song becomes the one that is playing. */
    @Synchronized
    fun onTrackChanged(trackId: String?) {
        if (trackId == currentTrackId) return
        currentTrackId = trackId
        publish()
    }

    /** [trackId] is the song the sheet is open on; the choice is pinned to it. */
    @Synchronized
    fun selectMode(mode: SpatialMode, trackId: String?) {
        _mode.value = mode
        pinnedTrackId = if (mode == SpatialMode.NORMAL) null else trackId
        if (trackId != null) currentTrackId = trackId
        prefs?.edit()?.putString(KEY_MODE, if (_useForAll.value) mode.storageId else "normal")?.apply()
        publish()
    }

    @Synchronized
    fun setUseForAll(on: Boolean) {
        _useForAll.value = on
        // Turning it off keeps the mode on the song that is playing now.
        if (!on && _mode.value != SpatialMode.NORMAL) pinnedTrackId = currentTrackId
        prefs?.edit()
            ?.putBoolean(KEY_ALL, on)
            ?.putString(KEY_MODE, if (on) _mode.value.storageId else "normal")
            ?.apply()
        publish()
    }

    fun setSpeed8d(v: Float) { _speed8d.value = v; save(KEY_SPEED_8D, v); publish() }
    fun setDepth8d(v: Float) { _depth8d.value = v; save(KEY_DEPTH_8D, v); publish() }
    fun setSpeed360(v: Float) { _speed360.value = v; save(KEY_SPEED_360, v); publish() }
    fun setDepth360(v: Float) { _depth360.value = v; save(KEY_DEPTH_360, v); publish() }
    fun setDistance360(v: Float) { _distance360.value = v; save(KEY_DIST_360, v); publish() }

    private fun save(key: String, v: Float) {
        prefs?.edit()?.putFloat(key, v)?.apply()
    }

    private fun publish() {
        val m = _mode.value
        val active = m != SpatialMode.NORMAL &&
            (_useForAll.value || (pinnedTrackId != null && pinnedTrackId == currentTrackId))
        val eff = if (active) m else SpatialMode.NORMAL
        _effective.value = eff
        audioSpeed8d = _speed8d.value
        audioDepth8d = _depth8d.value
        audioSpeed360 = _speed360.value
        audioDepth360 = _depth360.value
        audioDistance360 = _distance360.value
        audioMode = eff
    }
}

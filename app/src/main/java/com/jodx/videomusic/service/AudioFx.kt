package com.jodx.videomusic.service

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One slider effect. Values are 0..1 except [SPEED] (a playback rate) and [ON_OFF] ones. */
enum class FxParam(val label: String, val default: Float = 0f, val toggle: Boolean = false) {
    SPEED("Slowed  ↔  Nightcore", 1f),
    REVERB("Reverb"),
    HALL("Concert Hall / Room"),
    SURROUND("Surround (Virtual 7.1)"),
    WIDE("Wide / Stereo Widener"),
    ECHO("Echo / Delay"),
    KARAOKE("Karaoke / Vocal Remove"),
    LOFI("Lo-fi"),
    UNDERWATER("Underwater / Muffled"),
    RADIO("Telephone / Radio", toggle = true),
    MONO("Mono mode", toggle = true),
    BASS("Bass Boost"),
    TREBLE("Treble / Clarity"),
    LOUDNESS("Loudness / Volume Boost"),
}

/**
 * Live audio effect settings. Written by the effects sheet, read by
 * [AudioFxProcessor] on the audio thread, so a slider is heard at once.
 */
object AudioFx {
    const val MIN_SPEED = 0.7f
    const val MAX_SPEED = 1.35f
    val BAND_HZ = intArrayOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)

    val presets: List<Pair<String, FloatArray>> = listOf(
        "Flat" to FloatArray(10),
        "Bass" to floatArrayOf(7f, 6f, 5f, 3f, 1f, 0f, 0f, 0f, 0f, 0f),
        "Treble" to floatArrayOf(0f, 0f, 0f, 0f, 0f, 1f, 3f, 5f, 6f, 6f),
        "Rock" to floatArrayOf(5f, 4f, 2f, -1f, -2f, 0f, 2f, 4f, 5f, 5f),
        "Pop" to floatArrayOf(-1f, 1f, 3f, 4f, 3f, 1f, 0f, -1f, -1f, -1f),
        "Vocal" to floatArrayOf(-3f, -2f, -1f, 1f, 4f, 4f, 3f, 1f, 0f, -1f),
        "Dance" to floatArrayOf(6f, 5f, 2f, 0f, 0f, -2f, 0f, 2f, 4f, 3f),
        "Classical" to floatArrayOf(3f, 2f, 1f, 0f, 0f, 0f, -1f, 1f, 2f, 3f),
    )

    private var prefs: SharedPreferences? = null

    private val _enabled = MutableStateFlow(false)
    /** The "External audio effects" switch. Off: nothing is processed. */
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()
    private val _frontBass = MutableStateFlow(false)
    /** "Front Bass" in Playback and quality: clean bass on every song. Off by default. */
    val frontBass: StateFlow<Boolean> = _frontBass.asStateFlow()
    /** The audio thread's copy; works whether or not effects are enabled. */
    @Volatile var frontBassOn = false
        private set
    /** True while sound comes from the phone itself: no earphones, Bluetooth, USB or HDMI. */
    @Volatile var onPhoneSpeaker = false
        private set

    private fun watchOutputs(context: Context) {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val external = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_LINE_ANALOG,
            AudioDeviceInfo.TYPE_HEARING_AID,
            26, 27, // Bluetooth LE headset and speaker (Android 12+)
        )
        fun update() {
            onPhoneSpeaker = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).none { it.type in external }
        }
        update()
        audio.registerAudioDeviceCallback(object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = update()
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = update()
        }, null)
    }

    private val _allLoud = MutableStateFlow(false)
    val allLoud: StateFlow<Boolean> = _allLoud.asStateFlow()
    private val _useForAll = MutableStateFlow(true)
    val useForAll: StateFlow<Boolean> = _useForAll.asStateFlow()
    private val _values = MutableStateFlow(FxParam.entries.associateWith { it.default })
    val values: StateFlow<Map<FxParam, Float>> = _values.asStateFlow()
    private val _bands = MutableStateFlow(FloatArray(10).toList())
    val bands: StateFlow<List<Float>> = _bands.asStateFlow()

    private var currentTrackId: String? = null
    private var pinnedTrackId: String? = null

    /** What the audio thread reads. Replaced whole, never mutated. */
    class Snapshot(
        val enabled: Boolean,
        val useForAll: Boolean,
        val onPinnedTrack: Boolean,
        val values: Map<FxParam, Float>,
        val bands: FloatArray,
        val allLoud: Boolean,
    ) {
        operator fun get(p: FxParam) = values[p] ?: p.default
    }

    @Volatile var snapshot = Snapshot(false, true, false, emptyMap(), FloatArray(10), false)
        private set

    private val _rate = MutableStateFlow(1f)
    /** Speed (and pitch) multiplier the music engine applies. */
    val musicRate: StateFlow<Float> = _rate.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences("jodx_audio_fx", Context.MODE_PRIVATE)
        prefs = p
        watchOutputs(context.applicationContext)
        _enabled.value = p.getBoolean("enabled", false)
        _allLoud.value = p.getBoolean("all_loud", false)
        _frontBass.value = p.getBoolean("front_bass", false)
        frontBassOn = _frontBass.value
        _useForAll.value = p.getBoolean("use_all", true)
        if (_useForAll.value) {
            _values.value = FxParam.entries.associateWith { p.getFloat("fx_${it.name}", it.default) }
            _bands.value = List(10) { p.getFloat("band_$it", 0f) }
        }
        publish()
    }

    @Synchronized
    fun setEnabled(on: Boolean) { _enabled.value = on; prefs?.edit()?.putBoolean("enabled", on)?.apply(); publish() }

    @Synchronized
    fun setFrontBass(on: Boolean) {
        _frontBass.value = on
        frontBassOn = on
        prefs?.edit()?.putBoolean("front_bass", on)?.apply()
    }

    @Synchronized
    fun setAllLoud(on: Boolean) { _allLoud.value = on; prefs?.edit()?.putBoolean("all_loud", on)?.apply(); publish() }

    @Synchronized
    fun setUseForAll(on: Boolean) {
        _useForAll.value = on
        pinnedTrackId = currentTrackId
        prefs?.edit()?.putBoolean("use_all", on)?.apply()
        if (on) saveAll()
        publish()
    }

    @Synchronized
    fun set(param: FxParam, v: Float) {
        _values.value = _values.value + (param to v)
        changed()
    }

    @Synchronized
    fun setBand(index: Int, db: Float) {
        _bands.value = _bands.value.toMutableList().also { it[index] = db }
        changed()
    }

    @Synchronized
    fun setPreset(db: FloatArray) { _bands.value = db.toList(); changed() }

    @Synchronized
    fun slowedReverb() {
        _values.value = _values.value + (FxParam.SPEED to 0.85f) + (FxParam.REVERB to 0.5f)
        changed()
    }

    @Synchronized
    fun reset() {
        _values.value = FxParam.entries.associateWith { it.default }
        _bands.value = FloatArray(10).toList()
        _allLoud.value = false
        prefs?.edit()?.putBoolean("all_loud", false)?.apply()
        changed()
    }

    @Synchronized
    fun onTrackChanged(trackId: String?) {
        if (trackId == currentTrackId) return
        currentTrackId = trackId
        // A choice made for one song ends with that song.
        if (!_useForAll.value && pinnedTrackId != trackId) {
            _values.value = FxParam.entries.associateWith { it.default }
            _bands.value = FloatArray(10).toList()
        }
        publish()
    }

    private fun changed() {
        pinnedTrackId = currentTrackId
        if (_useForAll.value) saveAll()
        publish()
    }

    private fun saveAll() {
        val e = prefs?.edit() ?: return
        _values.value.forEach { (k, v) -> e.putFloat("fx_${k.name}", v) }
        _bands.value.forEachIndexed { i, v -> e.putFloat("band_$i", v) }
        e.apply()
    }

    private fun publish() {
        val pinned = pinnedTrackId == currentTrackId
        snapshot = Snapshot(
            _enabled.value, _useForAll.value, pinned,
            _values.value, _bands.value.toFloatArray(), _allLoud.value,
        )
        _rate.value = if (_enabled.value) _values.value[FxParam.SPEED] ?: 1f else 1f
    }
}

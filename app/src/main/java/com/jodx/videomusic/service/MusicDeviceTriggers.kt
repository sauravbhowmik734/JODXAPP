package com.jodx.videomusic.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import com.jodx.videomusic.data.MusicPlayerCustomization
import com.jodx.videomusic.util.KLog

/**
 * Two things the listener's hardware does to the music: turning the media
 * volume all the way down, and connecting Bluetooth audio.
 *
 * Both are owned by the service rather than a screen, so they work with the
 * app closed, which is when headphones connect. Each reads its switch fresh
 * at the moment it acts ([settings]), so turning one on applies to music that
 * is already playing and no listener has to be re-registered.
 *
 * - **Pause when muted** pauses when the music stream reaches zero and, only
 *   if it was this that paused, resumes when the volume comes back. A song the
 *   listener paused themselves is never started by a volume key.
 * - **Resume on Bluetooth** starts a paused queue when a Bluetooth output
 *   appears. Devices already connected when the service starts are ignored,
 *   so starting the service never starts the music.
 */
internal class MusicDeviceTriggers(
    private val context: Context,
    private val settings: () -> MusicPlayerCustomization,
    private val player: () -> Player?,
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val main = Handler(Looper.getMainLooper())

    private var pausedByMute = false
    private var started = false

    /** Outputs present when [start] ran or last seen, so only a new one counts as a connection. */
    private val knownOutputs = HashSet<Int>()

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, -1) != AudioManager.STREAM_MUSIC) return
            onMusicVolume(intent.getIntExtra(EXTRA_VOLUME_STREAM_VALUE, -1))
        }
    }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            val newlyConnected = addedDevices.filter { it.isSink && knownOutputs.add(it.id) }
            if (newlyConnected.any { it.isBluetoothOutput() }) onBluetoothConnected()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            removedDevices.forEach { knownOutputs.remove(it.id) }
        }
    }

    fun start() {
        if (started) return
        started = true
        audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).forEach { knownOutputs.add(it.id) }
        audioManager.registerAudioDeviceCallback(deviceCallback, main)
        // The volume broadcast is the system's own and is not part of the public API, so a
        // build that stops sending it only loses Pause when muted.
        ContextCompat.registerReceiver(
            context, volumeReceiver, IntentFilter(VOLUME_CHANGED_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    fun release() {
        if (!started) return
        started = false
        runCatching { audioManager.unregisterAudioDeviceCallback(deviceCallback) }
        runCatching { context.unregisterReceiver(volumeReceiver) }
        pausedByMute = false
    }

    private fun onMusicVolume(volume: Int) {
        val current = player() ?: return
        if (volume == 0) {
            if (settings().pauseOnMute && current.playWhenReady && current.mediaItemCount > 0) {
                pausedByMute = true
                current.pause()
            }
        } else if (volume > 0 && pausedByMute) {
            pausedByMute = false
            // Only a pause this caused is undone, and only while the queue is still there.
            if (settings().pauseOnMute && !current.playWhenReady && current.mediaItemCount > 0) current.play()
        }
    }

    private fun onBluetoothConnected() {
        if (!settings().resumeOnBluetoothConnect) return
        val current = player() ?: return
        if (current.mediaItemCount == 0 || current.playWhenReady) return
        if (current.playbackState == Player.STATE_ENDED) return
        KLog.d(TAG, "Bluetooth audio connected, resuming")
        current.play()
    }

    private fun AudioDeviceInfo.isBluetoothOutput(): Boolean =
        type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            (Build.VERSION.SDK_INT >= 31 && (
                type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                    type == AudioDeviceInfo.TYPE_BLE_SPEAKER
                ))

    private companion object {
        const val TAG = "MusicDeviceTriggers"
        const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
        const val EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"
        const val EXTRA_VOLUME_STREAM_VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE"
    }
}

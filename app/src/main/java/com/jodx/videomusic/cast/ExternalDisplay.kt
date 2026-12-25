package com.jodx.videomusic.cast

import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.view.ViewGroup
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

/**
 * Plays the video on a screen that is plugged in by cable (USB-C to HDMI, a
 * USB-C display, a dock) and sends the sound the same way. The picture is
 * drawn by this app on the second display, so it does not depend on the phone
 * mirroring by itself; the phone screen stays free for the controls.
 */
object ExternalDisplay {
    /** Name of the screen the video is on, or null when it is not on one. */
    var activeName by mutableStateOf<String?>(null)
        private set

    val isActive: Boolean get() = activeName != null

    private var presentation: Presentation? = null

    fun available(context: Context): Boolean = try {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).isNotEmpty()
    } catch (e: Exception) {
        false
    }

    /** Starts the video on the wired screen. Returns false if there is none or it cannot be shown. */
    fun start(context: Context, player: ExoPlayer): Boolean {
        stop()
        return try {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val display = dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).firstOrNull()
                ?: return false
            val p = Presentation(context, display)
            val view = PlayerView(p.context).apply {
                useController = false
                setBackgroundColor(Color.BLACK)
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
            p.setContentView(view)
            p.setOnDismissListener {
                view.player = null
                presentation = null
                activeName = null
                try { player.setPreferredAudioDevice(null) } catch (e: Exception) {}
            }
            p.show()
            presentation = p
            activeName = display.name
            // Send the sound down the same cable (HDMI or USB audio) when it offers one.
            try {
                val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val sink = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_HDMI ||
                        it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                        it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                        it.type == AudioDeviceInfo.TYPE_USB_ACCESSORY
                }
                if (sink != null) player.setPreferredAudioDevice(sink)
            } catch (e: Exception) {
            }
            view.player = player
            true
        } catch (e: Exception) {
            presentation = null
            activeName = null
            false
        }
    }

    fun stop() {
        try { presentation?.dismiss() } catch (e: Exception) {}
        presentation = null
        activeName = null
    }
}

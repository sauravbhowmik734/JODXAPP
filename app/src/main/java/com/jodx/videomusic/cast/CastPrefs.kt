package com.jodx.videomusic.cast

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** The ways a video can leave the phone. */
enum class CastMode(val label: String, val hint: String) {
    AUTO("Auto", "Looks at every kind of connection and shows whatever is available."),
    WIFI("Wi-Fi", "Chromecast, Google TV, smart TVs, Roku, Xbox and laptops on the same Wi-Fi."),
    BLUETOOTH("Bluetooth", "Cars, speakers and headphones. The sound plays on the Bluetooth device."),
    HDMI("HDMI", "A TV or monitor on a USB-C to HDMI cable or adapter. Video and sound go over the cable."),
    USB("USB", "A phone cable to a USB-C display, TV, dock or USB audio device. Video and sound both go over the cable.");
}

/** Cast on / off and the chosen connection type, remembered between launches. */
object CastPrefs {
    var enabled by mutableStateOf(true)
        private set
    var mode by mutableStateOf(CastMode.AUTO)
        private set
    private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val p = context.applicationContext.getSharedPreferences("jodx_cast", Context.MODE_PRIVATE)
        enabled = p.getBoolean("enabled", true)
        mode = CastMode.values().firstOrNull { it.name == p.getString("mode", null) } ?: CastMode.AUTO
    }

    fun setEnabled(context: Context, value: Boolean) {
        enabled = value
        context.applicationContext.getSharedPreferences("jodx_cast", Context.MODE_PRIVATE)
            .edit().putBoolean("enabled", value).apply()
    }

    fun setMode(context: Context, value: CastMode) {
        mode = value
        context.applicationContext.getSharedPreferences("jodx_cast", Context.MODE_PRIVATE)
            .edit().putString("mode", value.name).apply()
    }
}

/** What is plugged in or paired right now, read from the system. */
data class LocalOutputs(
    val bluetooth: List<String>,
    val usbAudio: List<String>,
    val hdmiAudio: List<String>,
    val displays: List<String>,
)

fun detectOutputs(context: Context): LocalOutputs {
    val bt = mutableListOf<String>()
    val usb = mutableListOf<String>()
    val hdmi = mutableListOf<String>()
    try {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        for (d in audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            val name = d.productName?.toString()?.takeIf { it.isNotBlank() } ?: "Device"
            when (d.type) {
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> bt += name
                AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET,
                AudioDeviceInfo.TYPE_USB_ACCESSORY -> usb += name
                AudioDeviceInfo.TYPE_HDMI -> hdmi += name
            }
        }
    } catch (e: Exception) {
    }
    val displays = try {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).map { it.name }
    } catch (e: Exception) {
        emptyList()
    }
    return LocalOutputs(bt.distinct(), usb.distinct(), hdmi.distinct(), displays.distinct())
}

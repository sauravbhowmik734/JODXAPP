package com.jodx.videomusic.ui.onboarding

import android.content.Context
import org.json.JSONObject

/** The "All settings" switch of first-run setup: applies a bundled set of settings, or undoes it. */
object OnboardingPreset {
    private const val SETTINGS = "ivor_music_theme_prefs"
    private const val STATE = "jodx_onboarding_preset"
    private const val KEY_ON = "on"
    private const val KEY_UNDO = "undo"

    /** On unless the user has switched it off. */
    fun isOn(context: Context): Boolean =
        context.getSharedPreferences(STATE, Context.MODE_PRIVATE).getBoolean(KEY_ON, true)

    /** First visit: apply once, so the switches on screen start in step. */
    fun applyIfFirstRun(context: Context) {
        val state = context.getSharedPreferences(STATE, Context.MODE_PRIVATE)
        if (!state.contains(KEY_ON)) set(context, true)
    }

    fun set(context: Context, on: Boolean) {
        val state = context.getSharedPreferences(STATE, Context.MODE_PRIVATE)
        val prefs = context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE)
        val preset = read(context)
        val editor = prefs.edit()
        if (on) {
            val undo = JSONObject()
            val current = prefs.all
            preset.keys().forEach { key ->
                current[key]?.let { value ->
                    val type = when (value) {
                        is Boolean -> "b"
                        is Int -> "i"
                        is Long -> "l"
                        is Float -> "f"
                        else -> "s"
                    }
                    undo.put(key, JSONObject().put("t", type).put("v", value))
                }
                editor.put(key, preset.getJSONObject(key))
            }
            state.edit().putBoolean(KEY_ON, true).putString(KEY_UNDO, undo.toString()).apply()
        } else {
            val undo = JSONObject(state.getString(KEY_UNDO, null) ?: "{}")
            preset.keys().forEach { key ->
                val old = undo.optJSONObject(key)
                if (old == null) editor.remove(key) else editor.put(key, old)
            }
            state.edit().putBoolean(KEY_ON, false).apply()
        }
        editor.apply()
    }

    /** Parses DEFAULT_SETTINGS.md; lines that are not a `key: value` setting are ignored. */
    private fun read(context: Context): JSONObject {
        val line = Regex("""^([a-z0-9_]+):\s*(.+?)(?:\s+#.*)?\s*$""")
        val result = JSONObject()
        context.assets.open("DEFAULT_SETTINGS.md").bufferedReader().useLines { lines ->
            lines.forEach { text ->
                val (key, raw) = line.find(text)?.destructured ?: return@forEach
                val entry = when {
                    raw == "'default'" -> null
                    raw == "'on'" || raw == "'off'" -> "b" to (raw == "'on'")
                    raw.length >= 2 && raw.startsWith('"') && raw.endsWith('"') ->
                        "s" to raw.substring(1, raw.length - 1)
                    raw.endsWith("L") -> raw.dropLast(1).toLongOrNull()?.let { "l" to it }
                    raw.endsWith("f") -> raw.dropLast(1).toFloatOrNull()?.let { "f" to it }
                    else -> raw.toIntOrNull()?.let { "i" to it }
                }
                if (entry != null) {
                    result.put(key, JSONObject().put("t", entry.first).put("v", entry.second))
                }
            }
        }
        return result
    }

    private fun android.content.SharedPreferences.Editor.put(key: String, entry: JSONObject) {
        when (entry.getString("t")) {
            "b" -> putBoolean(key, entry.getBoolean("v"))
            "i" -> putInt(key, entry.getInt("v"))
            "l" -> putLong(key, entry.getLong("v"))
            "f" -> putFloat(key, entry.getDouble("v").toFloat())
            else -> putString(key, entry.getString("v"))
        }
    }
}

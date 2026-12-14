package com.jodx.videomusic.instagram

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Stored Instagram login: access token, the Instagram account id and username, and the upload-button switch. */
object InstagramSession {
    private lateinit var prefs: SharedPreferences
    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()
    private val _showUpload = MutableStateFlow(false)
    val showUpload: StateFlow<Boolean> = _showUpload.asStateFlow()
    private val _username = MutableStateFlow("")
    val username: StateFlow<String> = _username.asStateFlow()

    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences("instagram_session", Context.MODE_PRIVATE)
        refresh()
    }

    private fun refresh() {
        _connected.value = !token.isNullOrBlank() && !igUserId.isNullOrBlank()
        _showUpload.value = prefs.getBoolean("show_upload", false)
        _username.value = prefs.getString("username", "").orEmpty()
    }

    val token: String? get() = prefs.getString("token", null)
    val igUserId: String? get() = prefs.getString("ig_user_id", null)

    fun save(token: String, igUserId: String, username: String) {
        prefs.edit().putString("token", token).putString("ig_user_id", igUserId).putString("username", username).apply()
        refresh()
    }

    fun setShowUpload(on: Boolean) {
        prefs.edit().putBoolean("show_upload", on).apply()
        refresh()
    }

    fun signOut() {
        prefs.edit().remove("token").remove("ig_user_id").remove("username").putBoolean("show_upload", false).apply()
        refresh()
    }
}

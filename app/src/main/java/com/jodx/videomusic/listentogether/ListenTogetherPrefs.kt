package com.jodx.videomusic.listentogether

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class BlockedUser(val userId: String, val username: String)

data class LtSettings(
    val enabled: Boolean = true,
    val username: String = "Android user",
    val server: String = ListenTogether.DEFAULT_SERVER,
    val servers: List<LtServer> = listOf(LtServer("The Meowery", ListenTogether.DEFAULT_SERVER)),
    val autoApproveJoin: Boolean = false,
    val autoApproveSuggestions: Boolean = false,
    val syncHostVolume: Boolean = true,
    val chatPopup: Boolean = true,
    val blocked: List<BlockedUser> = emptyList(),
)

data class LtServer(val name: String, val url: String)

/** Persistent Listen Together settings. Call [init] once (Application / MainActivity). */
object ListenTogetherPrefs {
    private var prefs: SharedPreferences? = null
    private val _state = MutableStateFlow(LtSettings())
    val state: StateFlow<LtSettings> = _state.asStateFlow()

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences("jodx_listen_together", Context.MODE_PRIVATE)
        prefs = p
        _state.value = load(p)
    }

    private fun load(p: SharedPreferences): LtSettings {
        val servers = runCatching {
            val a = JSONArray(p.getString("servers", "[]"))
            (0 until a.length()).map { a.getJSONObject(it).let { o -> LtServer(o.getString("n"), o.getString("u")) } }
        }.getOrDefault(emptyList()).ifEmpty { LtSettings().servers }
        val blocked = runCatching {
            val a = JSONArray(p.getString("blocked", "[]"))
            (0 until a.length()).map { a.getJSONObject(it).let { o -> BlockedUser(o.getString("i"), o.getString("n")) } }
        }.getOrDefault(emptyList())
        return LtSettings(
            enabled = p.getBoolean("enabled", true),
            username = p.getString("username", "Android user").orEmpty().ifBlank { "Android user" },
            server = p.getString("server", ListenTogether.DEFAULT_SERVER).orEmpty(),
            servers = servers,
            autoApproveJoin = p.getBoolean("auto_join", false),
            autoApproveSuggestions = p.getBoolean("auto_suggest", false),
            syncHostVolume = p.getBoolean("sync_volume", true),
            chatPopup = p.getBoolean("chat_popup", true),
            blocked = blocked,
        )
    }

    private fun save(s: LtSettings) {
        _state.value = s
        prefs?.edit()
            ?.putBoolean("enabled", s.enabled)
            ?.putString("username", s.username)
            ?.putString("server", s.server)
            ?.putBoolean("auto_join", s.autoApproveJoin)
            ?.putBoolean("auto_suggest", s.autoApproveSuggestions)
            ?.putBoolean("sync_volume", s.syncHostVolume)
            ?.putBoolean("chat_popup", s.chatPopup)
            ?.putString("servers", JSONArray().also { a ->
                s.servers.forEach { a.put(JSONObject().put("n", it.name).put("u", it.url)) }
            }.toString())
            ?.putString("blocked", JSONArray().also { a ->
                s.blocked.forEach { a.put(JSONObject().put("i", it.userId).put("n", it.username)) }
            }.toString())
            ?.apply()
    }

    fun update(block: (LtSettings) -> LtSettings) = save(block(_state.value))

    fun addServer(name: String, url: String) = update { s ->
        val u = url.trim()
        if (u.isEmpty() || s.servers.any { it.url == u }) s
        else s.copy(servers = s.servers + LtServer(name.trim().ifEmpty { u }, u), server = u)
    }

    fun removeServer(url: String) = update { s ->
        val left = s.servers.filterNot { it.url == url }.ifEmpty { LtSettings().servers }
        s.copy(servers = left, server = if (s.server == url) left.first().url else s.server)
    }

    fun block(user: BlockedUser) = update { s ->
        if (s.blocked.any { it.userId == user.userId }) s else s.copy(blocked = s.blocked + user)
    }

    fun unblock(userId: String) = update { s -> s.copy(blocked = s.blocked.filterNot { it.userId == userId }) }
}

/** In-memory debug log shown in "Server logs". */
object ListenTogetherLog {
    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = _lines.asStateFlow()
    private val fmt = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)

    fun add(msg: String) {
        val line = "${fmt.format(java.util.Date())}  $msg"
        _lines.value = (_lines.value + line).takeLast(300)
    }

    fun clear() { _lines.value = emptyList() }
}

package com.jodx.videomusic.data

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.core.content.ContextCompat
import com.jodx.videomusic.discord.DiscordTokenStore
import com.jodx.videomusic.spotify.SpotifySession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.spec.SecretKeySpec
import android.os.Environment
import androidx.credentials.CreatePasswordRequest
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetPasswordOption
import androidx.credentials.PasswordCredential
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * One phone unlock for every login.
 *
 * Once a passkey is created, the app keeps an encrypted copy of each login it
 * holds (YouTube accounts, Spotify, Discord). The copy is sealed with an AES
 * key that lives inside the phone's Keystore and cannot be taken off the phone.
 * Signing in again later is one fingerprint, face or screen-lock check, after
 * which every saved login is put back at once.
 *
 * This is JODX's own passkey: it restores the sessions JODX already holds, it
 * does not register anything with Google or Spotify. Signing out never removes
 * a saved copy; removing the passkey does.
 */
object PasskeyVault {
    private const val PREFS = "jodx_passkey"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_ALIAS = "jodx_passkey_aes"
    private const val DIR = "passkey"
    private const val STORE = "AndroidKeyStore"

    enum class Service(val file: String, val defaultOn: Boolean = true) {
        YOUTUBE("youtube.bin"), SPOTIFY("spotify.bin"), DISCORD("discord.bin"),
        LASTFM("lastfm.bin"), SCROBBLERS("scrobblers.bin"), SETTINGS("settings.bin", defaultOn = false)
    }

    private val SETTINGS_FILES = listOf(
        "ivor_music_theme_prefs", "jodx_gyro_3d", "jodx_liquid_ui", "jodx_refresh_rate",
        "scrobble_options", "playback_options", "jodx_audio_fx", "card_animation", "app_time_limit",
        "ai_lyrics", "koda_icon_styles", "saved_playlists", "hidden_playlists", "playlist_modes",
        "jodx_listen_together", "lt_chat_look", "jodx_video_strip", "inline_preview_prefs",
        "subscription_channel_rail", "recognition_history", "remote_api",
        "jiosaavn", "jodx_download_destination", "jodx_download_control", "jodx_cast"
    )
    private val SETTINGS_SKIP = setOf(
        "last_song_id", "last_song_title", "last_song_artist", "last_song_album",
        "last_song_artwork", "last_song_duration"
    )

    data class RestoreResult(
        val youtubeAccounts: Int = 0,
        val spotify: Boolean = false,
        val discord: Boolean = false,
        val lastfm: Boolean = false,
        val scrobblers: Boolean = false,
        val settings: Boolean = false,
        val cancelled: Boolean = false,
        val missing: Boolean = false
    ) {
        val anything: Boolean get() = youtubeAccounts > 0 || spotify || discord || lastfm || scrobblers || settings
    }

    /** Which parts the passkey keeps. Logins start on; Settings starts off. */
    fun isSelected(context: Context, s: Service): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean("sel_${s.name}", s.defaultOn)

    /**
     * Saves the new choice of parts, drops the saved copy of each part that was
     * unticked, and saves a fresh copy of each ticked one, Settings included.
     * The caller has just checked the person.
     */
    fun updateSelection(context: Context, selected: Set<Service>, onDone: () -> Unit) {
        val app = context.applicationContext
        val e = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        Service.entries.forEach { e.putBoolean("sel_${it.name}", it in selected) }
        e.apply()
        CoroutineScope(Dispatchers.IO).launch {
            Service.entries.filter { it !in selected }.forEach { deleteSealed(app, it) }
            snapshotAll(app, includeSettings = true)
            withContext(Dispatchers.Main) { onDone() }
        }
    }

    /** Relaunches the app so restored settings are read fresh. */
    fun restartApp(activity: Activity) {
        val intent = activity.packageManager.getLaunchIntentForPackage(activity.packageName) ?: return
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            activity.startActivity(intent)
            android.os.Process.killProcess(android.os.Process.myPid())
        }, 1200)
    }

    /** Needs the system prompt (Android 9+) and a screen lock to check against. */
    fun isSupported(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        return km?.isDeviceSecure == true
    }

    fun isEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)

    fun savedServices(context: Context): List<Service> =
        Service.entries.filter { sealedFile(context.applicationContext, it) != null }

    /** True when the passkey is on and has something to restore. */
    fun hasVault(context: Context): Boolean = savedServices(context).isNotEmpty()

    /** True when a saved copy of [s] exists, even after the app's data was cleared. */
    fun hasService(context: Context, s: Service): Boolean = sealedFile(context.applicationContext, s) != null

    /** True when the passkey secret still has to be saved to Google Password Manager. */
    fun googleSavePending(context: Context): Boolean {
        val app = context.applicationContext
        return isEnabled(app) && hasLocalSecret(app) &&
            !app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("google_saved", false)
    }

    /** Saves the passkey secret to Google Password Manager (best effort). */
    fun saveToGoogle(activity: Activity, onDone: (Boolean) -> Unit) {
        val app = activity.applicationContext
        CoroutineScope(Dispatchers.Main).launch {
            val secret = withContext(Dispatchers.IO) { localSecret(app) }
            val ok = secret != null && saveSecretToGoogle(activity, secret)
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("google_saved", ok).apply()
            onDone(ok)
        }
    }

    fun findActivity(context: Context): Activity? {
        var c: Context? = context
        while (c is ContextWrapper) {
            if (c is Activity) return c
            c = c.baseContext
        }
        return null
    }

    // ---------------- prompt ----------------

    /** The phone's own fingerprint, face or screen-lock prompt. [onDone] runs on the main thread. */
    fun authenticate(activity: Activity, title: String, subtitle: String, cancel: String, onDone: (Boolean) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) { onDone(false); return }
        val executor = ContextCompat.getMainExecutor(activity)
        val builder = BiometricPrompt.Builder(activity).setTitle(title).setSubtitle(subtitle)
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> builder.setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
            Build.VERSION.SDK_INT == Build.VERSION_CODES.Q -> {
                @Suppress("DEPRECATION")
                builder.setDeviceCredentialAllowed(true)
            }
            else -> builder.setNegativeButton(cancel, executor) { _, _ -> }
        }
        var finished = false
        fun finish(ok: Boolean) {
            if (finished) return
            finished = true
            onDone(ok)
        }
        runCatching {
            builder.build().authenticate(
                CancellationSignal(), executor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) = finish(true)
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) = finish(false)
                }
            )
        }.onFailure { finish(false) }
    }

    // ---------------- turn on / off ----------------

    /**
     * Checks the person first, makes the passkey secret, saves it to Google
     * Password Manager (so it survives clearing app data) and saves every login
     * held now. [onDone] gets (confirmed, savedToGoogle).
     */
    fun enroll(activity: Activity, title: String, subtitle: String, cancel: String, onDone: (Boolean, Boolean) -> Unit) {
        authenticate(activity, title, subtitle, cancel) { ok ->
            if (!ok) { onDone(false, false); return@authenticate }
            val app = activity.applicationContext
            CoroutineScope(Dispatchers.Main).launch {
                val secret = withContext(Dispatchers.IO) {
                    (localSecret(app) ?: newSecret()).also { cacheSecret(app, it) }
                }
                val g = saveSecretToGoogle(activity, secret)
                app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("google_saved", g).apply()
                withContext(Dispatchers.IO) { snapshotAll(app) }
                onDone(true, g)
            }
        }
    }

    /** Deletes every saved copy and the key that sealed them. */
    fun disable(context: Context) {
        val app = context.applicationContext
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, false).apply()
        dir(app).listFiles()?.forEach { it.delete() }
        mirrorDirs(app).forEach { d -> runCatching { d.listFiles()?.forEach { it.delete() } } }
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("google_saved", false).apply()
        runCatching { KeyStore.getInstance(STORE).apply { load(null) }.deleteEntry(KEY_ALIAS) }
    }

    // ---------------- save ----------------

    /**
     * Refreshes the saved copy of each login that is held right now. A service
     * with no login at the moment keeps its older copy, so signing out is not
     * what the passkey is for undoing.
     */
    fun snapshotAll(context: Context, includeSettings: Boolean = false) {
        val app = context.applicationContext
        if (!isEnabled(app)) return
        migrateLegacy(app)
        if (isSelected(app, Service.YOUTUBE)) runCatching { snapshotYouTube(app) }
        if (isSelected(app, Service.SPOTIFY)) runCatching { snapshotSpotify(app) }
        if (isSelected(app, Service.DISCORD)) runCatching { snapshotDiscord(app) }
        if (isSelected(app, Service.LASTFM)) runCatching { snapshotLastFm(app) }
        if (isSelected(app, Service.SCROBBLERS)) runCatching { snapshotScrobblers(app) }
        // Settings are saved only when the person updates the passkey, so a
        // changed setting waits for that check instead of saving itself.
        if (includeSettings && isSelected(app, Service.SETTINGS)) runCatching { snapshotSettings(app) }
    }

    private fun snapshotLastFm(app: Context) {
        val o = com.jodx.videomusic.data.LastFmRepository.get(app).exportCredentials() ?: return
        write(app, Service.LASTFM, o.toString())
    }

    private fun snapshotScrobblers(app: Context) {
        val o = ExtraScrobbleRepository.get(app).exportCredentials() ?: return
        write(app, Service.SCROBBLERS, o.toString())
    }

    private fun snapshotSettings(app: Context) {
        val root = JSONObject()
        for (name in SETTINGS_FILES) {
            val file = JSONObject()
            for ((k, v) in app.getSharedPreferences(name, Context.MODE_PRIVATE).all) {
                // The remote opens a port on the network, so it is never switched on by a restore.
                if (k in SETTINGS_SKIP || (name == "remote_api" && k == "enabled")) continue
                val entry = JSONObject()
                when (v) {
                    is String -> entry.put("t", "s").put("v", v)
                    is Boolean -> entry.put("t", "b").put("v", v)
                    is Int -> entry.put("t", "i").put("v", v)
                    is Long -> entry.put("t", "l").put("v", v)
                    is Float -> entry.put("t", "f").put("v", v.toDouble())
                    is Set<*> -> entry.put("t", "set").put("v", JSONArray(v.map { it.toString() }))
                    else -> continue
                }
                file.put(k, entry)
            }
            root.put(name, file)
        }
        write(app, Service.SETTINGS, root.toString())
    }

    private fun restoreSettings(app: Context, root: JSONObject) {
        for (name in SETTINGS_FILES) {
            val file = root.optJSONObject(name) ?: continue
            val e = app.getSharedPreferences(name, Context.MODE_PRIVATE).edit()
            for (k in file.keys()) {
                val en = file.getJSONObject(k)
                when (en.getString("t")) {
                    "s" -> e.putString(k, en.getString("v"))
                    "b" -> e.putBoolean(k, en.getBoolean("v"))
                    "i" -> e.putInt(k, en.getInt("v"))
                    "l" -> e.putLong(k, en.getLong("v"))
                    "f" -> e.putFloat(k, en.getDouble("v").toFloat())
                    "set" -> {
                        val a = en.getJSONArray("v")
                        e.putStringSet(k, (0 until a.length()).map { a.getString(it) }.toSet())
                    }
                }
            }
            // commit: the app is relaunched right after, and a queued apply would be lost.
            e.commit()
        }
    }

    private fun snapshotYouTube(app: Context) {
        val pm = ProfileManager(app)
        val activeId = pm.active().id
        val arr = JSONArray()
        for (p in pm.profiles.value) {
            if (p.kind != ProfileKind.YOUTUBE || p.pageId != null || p.expired) continue
            val cookies = pm.cookiesFor(p.id) ?: continue
            arr.put(JSONObject().apply {
                put("name", p.name)
                put("handle", p.handle ?: "")
                put("avatarUrl", p.avatarUrl ?: "")
                put("datasyncId", p.datasyncId ?: "")
                put("cookies", cookies)
                put("active", p.id == activeId)
            })
        }
        if (arr.length() > 0) write(app, Service.YOUTUBE, arr.toString())
    }

    private fun snapshotSpotify(app: Context) {
        SpotifySession.init(app)
        val creds = SpotifySession.exportCredentials() ?: return
        write(app, Service.SPOTIFY, JSONObject().put("spDc", creds.first).put("spKey", creds.second).toString())
    }

    private fun snapshotDiscord(app: Context) {
        DiscordTokenStore.init(app)
        val access = DiscordTokenStore.retrieve()?.takeIf { it.isNotBlank() } ?: return
        write(
            app, Service.DISCORD,
            JSONObject().put("access", access)
                .put("refresh", DiscordTokenStore.getRefreshToken().orEmpty())
                .put("expiresAt", DiscordTokenStore.getExpiresAt()).toString()
        )
    }

    // ---------------- restore ----------------

    /**
     * Called where a person is about to sign in to [service]. When a passkey
     * holds that login, the phone check comes first; passing it signs in to
     * that one service only, and [onRestored] runs. Cancelling, failing, or no
     * saved login runs [onSkip], and the normal sign-in carries on as before.
     */
    fun offer(
        activity: Activity,
        service: Service,
        label: String,
        onRestored: () -> Unit,
        onSkip: () -> Unit,
        manual: Boolean = false
    ) {
        val app = activity.applicationContext
        val available = isSelected(app, service) && sealedFile(app, service) != null
        if (!available) { if (manual) noVault(activity) else onSkip(); return }
        unlock(
            activity,
            app.getString(com.jodx.videomusic.R.string.pk_prompt_service_title, label),
            app.getString(com.jodx.videomusic.R.string.pk_prompt_service_sub, label),
            app.getString(com.jodx.videomusic.R.string.pk_cancel)
        ) { ok ->
            if (!ok) { onSkip(); return@unlock }
            CoroutineScope(Dispatchers.IO).launch {
                val r = restoreNow(app, setOf(service))
                val done = when (service) {
                    Service.YOUTUBE -> r.youtubeAccounts > 0
                    Service.SPOTIFY -> r.spotify
                    Service.DISCORD -> r.discord
                    Service.LASTFM -> r.lastfm
                    Service.SCROBBLERS -> r.scrobblers
                    Service.SETTINGS -> r.settings
                }
                withContext(Dispatchers.Main) {
                    if (done) {
                        android.widget.Toast.makeText(
                            app, app.getString(com.jodx.videomusic.R.string.pk_signed_in_one, label),
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                        onRestored()
                    } else onSkip()
                }
            }
        }
    }

    /** One check, then every saved login is put back. [onDone] runs on the main thread. */
    fun restoreAll(activity: Activity, title: String, subtitle: String, cancel: String, onDone: (RestoreResult) -> Unit) {
        val app0 = activity.applicationContext
        if (!hasLocalSecret(app0) && savedServices(app0).isEmpty()) {
            noVault(activity); onDone(RestoreResult(cancelled = true, missing = true)); return
        }
        unlock(activity, title, subtitle, cancel) { ok ->
            if (!ok) { onDone(RestoreResult(cancelled = true)); return@unlock }
            val app = activity.applicationContext
            CoroutineScope(Dispatchers.IO).launch {
                val result = restoreNow(app)
                withContext(Dispatchers.Main) {
                    onDone(result)
                    if (result.settings) restartApp(activity)
                }
            }
        }
    }

    private suspend fun restoreNow(app: Context, only: Set<Service>? = null): RestoreResult {
        fun want(s: Service) = only == null || s in only
        var yt = 0
        var sp = false
        var dc = false
        if (want(Service.YOUTUBE)) runCatching { read(app, Service.YOUTUBE)?.let { yt = restoreYouTube(app, JSONArray(it)) } }
        if (want(Service.SPOTIFY)) runCatching {
            read(app, Service.SPOTIFY)?.let {
                val o = JSONObject(it)
                SpotifySession.init(app)
                sp = SpotifySession.signIn(o.optString("spDc"), o.optString("spKey")).isSuccess
            }
        }
        if (want(Service.DISCORD)) runCatching {
            read(app, Service.DISCORD)?.let {
                val o = JSONObject(it)
                DiscordTokenStore.init(app)
                val left = o.optLong("expiresAt") - System.currentTimeMillis() / 1000L
                DiscordTokenStore.storeFull(o.optString("access"), o.optString("refresh"), left.coerceAtLeast(0L))
                dc = true
                com.jodx.videomusic.discord.DiscordRpcManager.reconnectFromStore(app)
            }
        }
        var lf = false
        if (want(Service.LASTFM)) runCatching {
            read(app, Service.LASTFM)?.let {
                com.jodx.videomusic.data.LastFmRepository.get(app).importCredentials(JSONObject(it))
                lf = true
            }
        }
        var sc = false
        if (want(Service.SCROBBLERS)) runCatching {
            read(app, Service.SCROBBLERS)?.let {
                ExtraScrobbleRepository.get(app).importCredentials(JSONObject(it))
                sc = true
            }
        }
        var st = false
        if (want(Service.SETTINGS)) runCatching {
            read(app, Service.SETTINGS)?.let { restoreSettings(app, JSONObject(it)); st = true }
        }
        return RestoreResult(yt, sp, dc, lf, sc, st)
    }

    private fun restoreYouTube(app: Context, arr: JSONArray): Int {
        val pm = ProfileManager(app)
        var count = 0
        var wantedActive: String? = null
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val cookies = o.optString("cookies")
            if (cookies.isBlank()) continue
            fun s(k: String) = o.optString(k).takeIf { it.isNotBlank() }
            val ds = s("datasyncId")
            val name = s("name")
            val existing = pm.profiles.value.firstOrNull {
                it.kind == ProfileKind.YOUTUBE && it.pageId == null &&
                    ((ds != null && it.datasyncId == ds) || (ds == null && it.name == name))
            }
            val id = if (existing != null) {
                pm.saveCookiesFor(existing.id, cookies)
                pm.setExpired(existing.id, false)
                existing.id
            } else {
                pm.addYouTubeProfile(cookies, name, s("handle"), s("avatarUrl"), ds).id
            }
            if (o.optBoolean("active")) wantedActive = id
            count++
        }
        val active = pm.active()
        val activeUsable = !active.isLocal && !active.expired && pm.cookiesFor(active.id) != null
        val target = wantedActive
        if (target != null && target != active.id && !activeUsable) {
            pm.setActive(target) { AccountSwitcher.prepareForActiveProfile(app) }
        } else {
            SessionManager(app).setSessionExpired(false)
        }
        return count
    }

    // ---------------- sealed files ----------------

    private fun dir(app: Context) = File(app.filesDir, DIR).apply { mkdirs() }
    private fun file(app: Context, s: Service) = File(File(app.applicationContext.filesDir, DIR), s.file)

    /**
     * Nothing readable was found. After a reinstall Android takes back the
     * all-files access, so the saved copy on the phone cannot be read until it is
     * given again: open that screen, otherwise say there is no passkey yet.
     */
    fun noVault(activity: Activity) {
        val app = activity.applicationContext
        val need = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            !runCatching { Environment.isExternalStorageManager() }.getOrDefault(true)
        if (need) {
            android.widget.Toast.makeText(app, app.getString(com.jodx.videomusic.R.string.pk_need_storage), android.widget.Toast.LENGTH_LONG).show()
            runCatching {
                activity.startActivity(
                    android.content.Intent(
                        android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        android.net.Uri.parse("package:" + app.packageName)
                    )
                )
            }
        } else {
            android.widget.Toast.makeText(app, app.getString(com.jodx.videomusic.R.string.pk_none), android.widget.Toast.LENGTH_LONG).show()
        }
    }

    // ---------------- survive "clear data" ----------------
    // The vault files are sealed with a random secret. The secret lives in Google
    // Password Manager (survives clearing data / reinstalling) and, sealed by the
    // phone's Keystore, in app data. The sealed files are mirrored to phone storage
    // outside app data. After clearing data: Google gives the secret back, the
    // mirrored files are read, every login returns.

    private const val CRED_ID = "JODX passkey"

    private fun newSecret(): String {
        val b = ByteArray(32).also { SecureRandom().nextBytes(it) }
        return android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP)
    }

    private fun secretFile(app: Context) = File(dir(app), "secret.bin")
    fun hasLocalSecret(app: Context): Boolean = secretFile(app).exists()

    private fun localSecret(app: Context): String? = runCatching {
        val f = secretFile(app).takeIf { it.exists() } ?: return null
        unseal(deviceKey(), f.readBytes())
    }.getOrNull()

    private fun cacheSecret(app: Context, secret: String) {
        dir(app)
        secretFile(app).writeBytes(seal(deviceKey(), secret))
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, true).apply()
    }

    private fun vaultKey(secret: String): SecretKey =
        SecretKeySpec(MessageDigest.getInstance("SHA-256").digest(secret.toByteArray(Charsets.UTF_8)), "AES")

    private fun vaultKey(app: Context): SecretKey? = localSecret(app)?.let { vaultKey(it) }

    private suspend fun saveSecretToGoogle(activity: Activity, secret: String): Boolean = try {
        CredentialManager.create(activity).createCredential(activity, CreatePasswordRequest(id = CRED_ID, password = secret))
        true
    } catch (e: Exception) { false }

    private suspend fun fetchSecretFromGoogle(activity: Activity): String? = try {
        val res = CredentialManager.create(activity)
            .getCredential(activity, GetCredentialRequest(listOf(GetPasswordOption())))
        (res.credential as? PasswordCredential)?.takeIf { it.id == CRED_ID }?.password
    } catch (e: Exception) { null }

    /** Phone check when the secret is here; Google Password Manager when data was cleared. */
    private fun unlock(activity: Activity, title: String, subtitle: String, cancel: String, onDone: (Boolean) -> Unit) {
        val app = activity.applicationContext
        if (hasLocalSecret(app)) { authenticate(activity, title, subtitle, cancel, onDone); return }
        CoroutineScope(Dispatchers.Main).launch {
            val secret = fetchSecretFromGoogle(activity)
            val good = secret != null && withContext(Dispatchers.IO) {
                if (!verifies(app, secret)) false else {
                    cacheSecret(app, secret)
                    app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("google_saved", true).apply()
                    true
                }
            }
            onDone(good)
        }
    }

    private fun verifies(app: Context, secret: String): Boolean {
        val k = vaultKey(secret)
        return Service.entries.any { s -> candidates(app, s).any { f -> f.exists() && runCatching { unseal(k, f.readBytes()) }.getOrNull() != null } }
    }

    /** Old passkeys were sealed by the Keystore alone: re-seal them with a secret. */
    private fun migrateLegacy(app: Context) {
        if (!isEnabled(app) || hasLocalSecret(app)) return
        val plains = Service.entries.mapNotNull { s ->
            val f = file(app, s).takeIf { it.exists() } ?: return@mapNotNull null
            runCatching { unseal(deviceKey(), f.readBytes()) }.getOrNull()?.let { s to it }
        }
        cacheSecret(app, newSecret())
        plains.forEach { (s, p) -> write(app, s, p) }
    }

    @Suppress("DEPRECATION")
    private fun mirrorDirs(app: Context): List<File> = buildList {
        runCatching { app.externalMediaDirs.firstOrNull()?.let { add(File(it, ".passkey")) } }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)) {
            add(File(Environment.getExternalStorageDirectory(), "Documents/JODX/.passkey"))
        }
    }

    private fun candidates(app: Context, s: Service): List<File> =
        listOf(file(app, s)) + mirrorDirs(app).map { File(it, s.file) }

    private fun sealedFile(app: Context, s: Service): File? = candidates(app, s).firstOrNull { it.exists() }

    private fun deleteSealed(app: Context, s: Service) = candidates(app, s).forEach { runCatching { it.delete() } }

    // ---------------- sealed files ----------------


    private fun deviceKey(): SecretKey {
        val ks = KeyStore.getInstance(STORE).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE)
        gen.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun seal(k: SecretKey, plain: String): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, k)
        return cipher.iv + cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
    }

    private fun unseal(k: SecretKey, all: ByteArray): String? {
        if (all.size <= 12) return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, all.copyOfRange(0, 12)))
        return String(cipher.doFinal(all, 12, all.size - 12), Charsets.UTF_8)
    }

    private fun write(app: Context, s: Service, plain: String) {
        val k = vaultKey(app) ?: return
        val out = seal(k, plain)
        dir(app)
        val target = file(app, s)
        val tmp = File(target.parentFile, s.file + ".tmp")
        tmp.writeBytes(out)
        if (!tmp.renameTo(target)) { target.delete(); tmp.renameTo(target) }
        mirrorDirs(app).forEach { d -> runCatching { d.mkdirs(); File(d, s.file).writeBytes(out) } }
    }

    private fun read(app: Context, s: Service): String? {
        val k = vaultKey(app) ?: return null
        return candidates(app, s).filter { it.exists() }
            .firstNotNullOfOrNull { f -> runCatching { unseal(k, f.readBytes()) }.getOrNull() }
    }
}

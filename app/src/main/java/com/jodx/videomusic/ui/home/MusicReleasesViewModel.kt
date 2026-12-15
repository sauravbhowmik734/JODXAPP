package com.jodx.videomusic.ui.home

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.jodx.videomusic.data.MusicReleaseNotification
import com.jodx.videomusic.data.MusicReleaseStore
import com.jodx.videomusic.data.ProfileManager
import com.jodx.videomusic.data.RequestPriority
import com.jodx.videomusic.work.MusicReleaseChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * State behind the music release bell on Home: the releases the device has
 * found for the active profile, and the check that finds more.
 *
 * It follows the active profile by observing [ProfileManager.activeProfileId],
 * like the other account-derived state, so a switch shows that profile's
 * releases and never the previous one's. The profile is read before a check
 * and the result is stored under it by [MusicReleaseChecker], so a check that
 * lands after a switch is neither shown to nor remembered for the new profile.
 */
class MusicReleasesViewModel(app: Application) : AndroidViewModel(app) {

    private val store = MusicReleaseStore(app)
    private val checker = MusicReleaseChecker(app)

    private val _releases = MutableStateFlow<List<MusicReleaseNotification>>(emptyList())

    /** Newest first. The bell's badge is the unread ones. */
    val releases: StateFlow<List<MusicReleaseNotification>> = _releases.asStateFlow()

    private val _isChecking = MutableStateFlow(false)
    val isChecking: StateFlow<Boolean> = _isChecking.asStateFlow()

    init {
        viewModelScope.launch {
            // Emits the current profile first, then every switch.
            ProfileManager(app).activeProfileId.collect { reload() }
        }
    }

    /** Re-read the store: what the background worker found since is picked up here. */
    fun reload() {
        viewModelScope.launch { _releases.value = readStore() }
    }

    /**
     * Look for new releases. Without [force] a check made in the last half hour
     * stands, so reopening the sheet does not cost artist pages every time; the
     * sheet's refresh button forces one.
     *
     * [automatic] marks a check the app started by itself (the bell looking on
     * its own when Home opens) rather than one somebody asked for, so a
     * rate-limit hold keeps it on the device; see [RequestPriority].
     */
    fun check(force: Boolean = false, automatic: Boolean = false) {
        if (_isChecking.value) return
        viewModelScope.launch {
            _isChecking.value = true
            try {
                val profileId = ProfileManager.activeProfileId(getApplication())
                val recent = System.currentTimeMillis() - store.lastCheckedMs(profileId) <
                    MusicReleaseChecker.FRESH_FOR_MS
                if (force || !recent) {
                    val priority: CoroutineContext =
                        if (automatic) RequestPriority.Automatic else EmptyCoroutineContext
                    withContext(Dispatchers.IO + priority) { checker.check() }
                }
                _releases.value = readStore()
            } finally {
                _isChecking.value = false
            }
        }
    }

    /** Called when the sheet closes: what it showed has been seen. */
    fun markAllRead() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                store.markAllRead(ProfileManager.activeProfileId(getApplication()))
            }
            _releases.value = readStore()
        }
    }

    private suspend fun readStore(): List<MusicReleaseNotification> = withContext(Dispatchers.IO) {
        store.items(ProfileManager.activeProfileId(getApplication()))
    }
}

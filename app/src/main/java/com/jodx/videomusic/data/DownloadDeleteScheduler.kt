package com.jodx.videomusic.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Delayed delete for downloads: the user confirms, then a countdown runs and the
 * file is removed only when it reaches zero. Pressing Undo inside the countdown
 * cancels the delete and nothing is touched.
 *
 * The countdown lives here, not in a composable, so leaving the Downloads screen
 * or rotating the phone does not cancel it or fire it early. If the whole
 * process dies mid-countdown the delete simply never happens, which is the safe
 * direction to fail in.
 */
object DownloadDeleteScheduler {
    enum class Kind { SONG, VIDEO }

    const val DEFAULT_UNDO_SECONDS = 7
    const val MAX_UNDO_SECONDS = 120

    private const val PREFS = "download_delete_prefs"
    private const val KEY_UNDO_SECONDS = "undo_seconds"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val jobs = HashMap<String, Job>()
    private val _pending = MutableStateFlow<Map<String, Int>>(emptyMap())

    /** Key ([key]) to seconds left, for every delete that is counting down. */
    val pending: StateFlow<Map<String, Int>> = _pending.asStateFlow()

    fun key(kind: Kind, id: String): String = "${kind.name}:$id"

    /** How long the countdown runs. 0 means delete right after confirming. */
    fun undoSeconds(context: Context): Int =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_UNDO_SECONDS, DEFAULT_UNDO_SECONDS)
            .coerceIn(0, MAX_UNDO_SECONDS)

    fun setUndoSeconds(context: Context, seconds: Int) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putInt(KEY_UNDO_SECONDS, seconds.coerceIn(0, MAX_UNDO_SECONDS)).apply()
    }

    fun schedule(context: Context, kind: Kind, id: String, seconds: Int = undoSeconds(context)) {
        val key = key(kind, id)
        if (jobs.containsKey(key)) return
        val repository = DownloadRepository.getInstance(context)
        jobs[key] = scope.launch {
            var left = seconds.coerceAtLeast(0)
            while (left > 0) {
                _pending.update { it + (key to left) }
                delay(1_000)
                left--
            }
            _pending.update { it - key }
            jobs.remove(key)
            withContext(Dispatchers.IO) {
                when (kind) {
                    Kind.SONG -> repository.deleteDownload(id)
                    Kind.VIDEO -> repository.deleteVideoDownload(id)
                }
            }
        }
    }

    fun cancel(kind: Kind, id: String) {
        val key = key(kind, id)
        jobs.remove(key)?.cancel()
        _pending.update { it - key }
    }
}

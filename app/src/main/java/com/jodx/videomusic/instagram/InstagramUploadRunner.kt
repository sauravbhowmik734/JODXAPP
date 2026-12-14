package com.jodx.videomusic.instagram

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.jodx.videomusic.ui.shorts.ShortsPlayerViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Runs an Instagram upload on the app scope so closing the Shorts screen does not cancel it. */
object InstagramUploadRunner {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())

    private fun toast(app: Context, msg: String) = main.post { Toast.makeText(app, msg, Toast.LENGTH_LONG).show() }

    fun start(app: Context, vm: ShortsPlayerViewModel, videoId: String, title: String, asPost: Boolean) {
        scope.launch {
            try {
                toast(app, "Instagram upload started")
                val q = vm.qualitiesForUpload(videoId)
                InstagramApi.uploadShort(app, q, title, asPost) { toast(app, it) }
                toast(app, if (asPost) "Posted to Instagram" else "Reel posted to Instagram")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(app, "Instagram upload failed: ${e.message}")
            }
        }
    }
}

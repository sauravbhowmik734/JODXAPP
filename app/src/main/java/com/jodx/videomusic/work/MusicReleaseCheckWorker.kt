package com.jodx.videomusic.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.jodx.videomusic.R
import com.jodx.videomusic.data.MusicReleaseNotification
import com.jodx.videomusic.data.RequestPriority
import com.jodx.videomusic.data.ThemePreferences
import com.jodx.videomusic.data.YouTubeRateLimit
import com.jodx.videomusic.util.KLog
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * The phone half of the music release bell: while the user has switched
 * "phone alerts" on in the release sheet, check every few hours for new
 * releases from the artists they listen to and post them to the shade.
 *
 * The inbox itself does not depend on this. [MusicReleaseChecker] writes every
 * new release into the store whoever calls it, and the sheet runs the same
 * check when it opens, so with this off the bell still fills - it just fills
 * when the app is opened rather than on its own.
 *
 * Unlike the upload check, a round that cannot post (permission or the
 * system switch off) does not stand down before fetching: nothing is lost by
 * checking anyway, because the release is already in the bell, which is the
 * record. It only skips the post.
 */
class MusicReleaseCheckWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {

    // Background by definition: every request this round makes is the app's own
    // work, so a rate-limit hold that begins mid-round keeps the rest on the device.
    override suspend fun doWork(): Result = withContext(RequestPriority.Automatic) {
        // Fresh read: workers run in a process where every ViewModel is long dead.
        if (!ThemePreferences(applicationContext).getMusicReleaseNotificationsEnabled()) {
            return@withContext Result.success()
        }
        if (YouTubeRateLimit.isHeld()) {
            KLog.w(TAG, "Release check skipped: rate limited")
            return@withContext Result.retry()
        }
        val fresh = MusicReleaseChecker(applicationContext).check()
        if (fresh.isNotEmpty() && UploadCheckWorker.canPostNotifications(applicationContext)) {
            fresh.groupBy { it.artistId }.values.forEach { post(it) }
        }
        Result.success()
    }

    /** One notification per artist: their new releases, newest first. */
    private fun post(releases: List<MusicReleaseNotification>) {
        val context = applicationContext
        val artist = releases.first().artistName
        ensureChannel(context)

        val openApp = android.content.Intent(context, com.jodx.videomusic.MainActivity::class.java)
        val pending = android.app.PendingIntent.getActivity(
            context,
            releases.first().artistId.hashCode(),
            openApp,
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
        )
        val titles = releases.map { it.title }
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_playback_notification)
            .setContentTitle(
                if (releases.size == 1) context.getString(R.string.music_release_notification_title_one, artist)
                else context.getString(R.string.music_release_notification_title_many, artist, releases.size)
            )
            .setContentText(titles.joinToString(", "))
            .setStyle(NotificationCompat.InboxStyle().also { style -> titles.forEach { style.addLine(it) } })
            .setAutoCancel(true)
            .setContentIntent(pending)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)

        try {
            NotificationManagerCompat.from(context)
                .notify(NOTIFICATION_TAG, releases.first().artistId.hashCode(), builder.build())
        } catch (e: SecurityException) {
            // Revoked between the check and this binder call; the bell has it.
            KLog.w(TAG, "Notification permission changed before post: ${e.message}")
        }
    }

    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.music_release_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = context.getString(R.string.music_release_channel_description)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        private const val TAG = "MusicReleaseWorker"
        private const val CHANNEL_ID = "music_releases"
        private const val NOTIFICATION_TAG = "music_release"
        private const val UNIQUE_WORK_NAME = "music_release_check"

        /** Keep exactly one periodic check while the user has opted in. */
        fun sync(context: Context) {
            setEnabled(context, ThemePreferences(context).getMusicReleaseNotificationsEnabled())
        }

        fun setEnabled(context: Context, enabled: Boolean) {
            if (!enabled) {
                WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK_NAME)
                return
            }
            val request = PeriodicWorkRequestBuilder<MusicReleaseCheckWorker>(6, TimeUnit.HOURS)
                .setConstraints(
                    androidx.work.Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }
}

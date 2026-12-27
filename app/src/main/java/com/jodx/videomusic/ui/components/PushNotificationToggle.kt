package com.jodx.videomusic.ui.components

import android.Manifest
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.jodx.videomusic.R
import com.jodx.videomusic.ui.theme.liquidGlass
import com.jodx.videomusic.work.UploadCheckWorker

/**
 * The button at the top of a notification sheet that switches the same alerts
 * on or off on the phone's own notification shade.
 *
 * The bell inside the app fills whether or not this is on; this only decides
 * whether the background check goes on to post to the phone. It is shared by
 * the video inbox (new uploads) and the music inbox (new releases), which
 * differ only in what [enabled] reads and what [onEnabledChange] persists and
 * schedules.
 *
 * Turning it on is the moment the notification permission means something, so
 * that is where it is asked for. The button then has three looks: off, on, and
 * on-but-blocked (the permission or the app-wide switch in system settings is
 * off), where a tap goes to the system's notification settings instead of
 * toggling, because toggling could not make a post arrive.
 */
@Composable
fun PushNotificationToggleButton(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var canPost by remember { mutableStateOf(UploadCheckWorker.canPostNotifications(context)) }

    // The permission and the system switch can change while the app is in the
    // background (the settings screen below leaves for exactly that).
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                canPost = UploadCheckWorker.canPostNotifications(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        canPost = UploadCheckWorker.canPostNotifications(context)
    }

    val blocked = enabled && !canPost
    val haptics = com.jodx.videomusic.util.rememberJODXHaptics()
    val onToast = stringResource(R.string.push_toggle_on)
    val offToast = stringResource(R.string.push_toggle_off)
    val blockedToast = stringResource(R.string.push_toggle_blocked)
    val description = when {
        blocked -> stringResource(R.string.push_toggle_cd_blocked)
        enabled -> stringResource(R.string.push_toggle_cd_on)
        else -> stringResource(R.string.push_toggle_cd_off)
    }

    IconButton(
        onClick = {
            haptics.tick()
            if (blocked) {
                Toast.makeText(context, blockedToast, Toast.LENGTH_LONG).show()
                val intent = Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                runCatching { context.startActivity(intent) }
            } else {
                val next = !enabled
                onEnabledChange(next)
                Toast.makeText(context, if (next) onToast else offToast, Toast.LENGTH_SHORT).show()
                // A permanent denial returns at once without a dialog; the
                // blocked look then says so.
                if (next && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !canPost) {
                    permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        },
        modifier = modifier.liquidGlass(CircleShape, 0.8f)
    ) {
        Icon(
            imageVector = if (enabled) Icons.Rounded.NotificationsActive else Icons.Rounded.NotificationsOff,
            contentDescription = description,
            tint = when {
                blocked -> MaterialTheme.colorScheme.error
                enabled -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.size(24.dp)
        )
    }
}

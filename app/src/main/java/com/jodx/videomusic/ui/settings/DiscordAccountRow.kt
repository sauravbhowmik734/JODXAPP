package com.jodx.videomusic.ui.settings

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.jodx.videomusic.R
import com.jodx.videomusic.discord.DiscordRpcManager

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Signs JODX in to the user's Discord account (the same gateway login Meld
 * uses), which is what lets Rich Presence show music and video, with the
 * artwork, from JODX itself. Without it the card goes through the Discord app.
 */
@Composable
internal fun DiscordAccountRow(onSignedIn: () -> Unit = {}) {
    val context = LocalContext.current
    val status by DiscordRpcManager.connectionStatus.collectAsState()
    val user by DiscordRpcManager.currentUser.collectAsState()
    val token by DiscordRpcManager.accessTokenFlow.collectAsState()
    val signedIn = token != null

    LaunchedEffect(Unit) { DiscordRpcManager.init(context.applicationContext) }

    SettingsRow(
        icon = Icons.Rounded.AccountCircle,
        title = if (signedIn) stringResource(R.string.sp_discord_account_signed_in)
        else stringResource(R.string.sp_discord_account_sign_in),
        subtitle = when {
            status == DiscordRpcManager.Status.Authorizing -> stringResource(R.string.sp_discord_account_waiting)
            signedIn -> stringResource(
                R.string.sp_discord_account_sub_on,
                user?.name ?: user?.username ?: "Discord"
            )
            else -> stringResource(R.string.sp_discord_account_sub_off)
        },
        onClick = {
            if (signedIn) {
                DiscordRpcManager.logout()
            } else {
                context.findActivity()?.let { a ->
                    com.jodx.videomusic.data.PasskeyVault.offer(
                        a, com.jodx.videomusic.data.PasskeyVault.Service.DISCORD, "Discord",
                        onRestored = { onSignedIn() },
                        onSkip = { DiscordRpcManager.authorize(a) { ok -> if (ok) onSignedIn() } }
                    )
                }
            }
        }
    )
    if (!signedIn) PasskeySignInButton(
        com.jodx.videomusic.data.PasskeyVault.Service.DISCORD, "Discord"
    ) { onSignedIn() }
}

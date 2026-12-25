package com.jodx.videomusic.ui.settings

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.jodx.videomusic.R
import com.jodx.videomusic.data.PasskeyVault

/** What a restore actually brought back, in words. */
internal fun passkeySummary(context: android.content.Context, r: PasskeyVault.RestoreResult): String {
    val parts = buildList {
        if (r.youtubeAccounts > 0) add(context.getString(R.string.pk_svc_youtube, r.youtubeAccounts))
        if (r.spotify) add(context.getString(R.string.pk_svc_spotify))
        if (r.discord) add(context.getString(R.string.pk_svc_discord))
        if (r.lastfm) add(context.getString(R.string.pk_svc_lastfm))
        if (r.scrobblers) add("ListenBrainz, Sonosphere, teal.fm")
        if (r.settings) add(context.getString(R.string.pk_svc_settings))
    }
    return if (parts.isEmpty()) context.getString(R.string.pk_nothing)
    else context.getString(R.string.pk_restored, parts.joinToString(", "))
}

/**
 * One passkey for every login: create it once on this phone, then one
 * fingerprint, face or screen-lock check restores all saved accounts.
 */
@Composable
internal fun PasskeySection() {
    val context = LocalContext.current
    var version by remember { mutableIntStateOf(0) }
    @Suppress("UNUSED_VARIABLE") val read = version
    val supported = PasskeyVault.isSupported(context)
    val enabled = PasskeyVault.isEnabled(context) || PasskeyVault.hasVault(context)
    val saved = PasskeyVault.savedServices(context)
    val activity = PasskeyVault.findActivity(context)

    val title = stringResource(R.string.pk_prompt_title)
    val subCreate = stringResource(R.string.pk_prompt_create)
    val subSignIn = stringResource(R.string.pk_prompt_signin)
    val cancel = stringResource(R.string.pk_cancel)
    val stringResource_edit = stringResource(R.string.pk_prompt_edit)
    val subUpdate = stringResource(R.string.pk_prompt_update)
    // Older passkeys (and fresh ones) get saved to Google Password Manager once.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (activity != null && PasskeyVault.googleSavePending(context)) {
            PasskeyVault.saveToGoogle(activity) { version++ }
        }
    }
    var editOpen by remember { androidx.compose.runtime.mutableStateOf(false) }
    var selection by remember { androidx.compose.runtime.mutableStateOf(emptySet<PasskeyVault.Service>()) }

    if (editOpen) {
        val labels = listOf(
            PasskeyVault.Service.YOUTUBE to stringResource(R.string.pk_opt_google),
            PasskeyVault.Service.DISCORD to stringResource(R.string.pk_opt_discord),
            PasskeyVault.Service.SPOTIFY to stringResource(R.string.pk_opt_spotify),
            PasskeyVault.Service.LASTFM to stringResource(R.string.pk_opt_lastfm),
            PasskeyVault.Service.SCROBBLERS to stringResource(R.string.pk_opt_scrobblers),
            PasskeyVault.Service.SETTINGS to stringResource(R.string.pk_opt_settings),
        )
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { editOpen = false },
            title = { androidx.compose.material3.Text(stringResource(R.string.pk_edit)) },
            text = {
                androidx.compose.foundation.layout.Column {
                    androidx.compose.material3.Text(
                        stringResource(R.string.pk_edit_hint),
                        style = androidx.compose.material3.MaterialTheme.typography.bodySmall
                    )
                    androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.height(8.dp))
                    labels.forEach { (svc, label) ->
                        androidx.compose.foundation.layout.Row(
                            modifier = androidx.compose.ui.Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selection = if (svc in selection) selection - svc else selection + svc
                                },
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                        ) {
                            androidx.compose.material3.Checkbox(
                                checked = svc in selection,
                                onCheckedChange = { selection = if (it) selection + svc else selection - svc }
                            )
                            androidx.compose.material3.Text(label)
                        }
                    }
                    androidx.compose.material3.TextButton(onClick = {
                        editOpen = false
                        PasskeyVault.disable(context)
                        Toast.makeText(context, context.getString(R.string.pk_removed), Toast.LENGTH_SHORT).show()
                        version++
                    }) { androidx.compose.material3.Text(stringResource(R.string.pk_remove)) }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    val a = activity ?: return@TextButton
                    PasskeyVault.authenticate(a, title, subUpdate, cancel) { ok ->
                        if (ok) {
                            editOpen = false
                            PasskeyVault.updateSelection(context, selection) {
                                Toast.makeText(context, context.getString(R.string.pk_updated), Toast.LENGTH_LONG).show()
                                version++
                            }
                        } else {
                            Toast.makeText(context, context.getString(R.string.pk_cancelled), Toast.LENGTH_SHORT).show()
                        }
                    }
                }) { androidx.compose.material3.Text(stringResource(R.string.pk_update)) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { editOpen = false }) {
                    androidx.compose.material3.Text(cancel)
                }
            }
        )
    }

    SettingsSection(title = stringResource(R.string.pk_title)) {
        SettingsCard {
            when {
                !supported -> SettingsFootnote(
                    icon = Icons.Rounded.Fingerprint,
                    text = stringResource(R.string.pk_unsupported)
                )
                !enabled -> {
                SettingsRow(
                    icon = Icons.Rounded.Fingerprint,
                    title = stringResource(R.string.pk_signin),
                    subtitle = stringResource(R.string.pk_signin_found_sub),
                    onClick = {
                        activity?.let { a ->
                            PasskeyVault.restoreAll(a, title, subSignIn, cancel) { r ->
                                if (r.missing) return@restoreAll
                                Toast.makeText(
                                    context,
                                    if (r.cancelled) context.getString(R.string.pk_cancelled) else passkeySummary(context, r),
                                    Toast.LENGTH_LONG
                                ).show()
                                version++
                            }
                        }
                    },
                    showChevron = true
                )
                SettingsRow(
                    icon = Icons.Rounded.Fingerprint,
                    title = stringResource(R.string.pk_create),
                    subtitle = stringResource(R.string.pk_create_sub),
                    onClick = {
                        activity?.let { a ->
                            PasskeyVault.enroll(a, title, subCreate, cancel) { ok, google ->
                                Toast.makeText(
                                    context,
                                    context.getString(if (!ok) R.string.pk_cancelled else if (google) R.string.pk_created else R.string.pk_created_local),
                                    Toast.LENGTH_LONG
                                ).show()
                                version++
                            }
                        }
                    },
                    showChevron = true
                )
                }
                else -> {
                    SettingsRow(
                        icon = Icons.Rounded.Fingerprint,
                        title = stringResource(R.string.pk_signin),
                        subtitle = if (saved.isEmpty()) stringResource(R.string.pk_waiting_first) else
                            stringResource(
                                R.string.pk_signin_sub,
                                saved.joinToString(", ") {
                                    when (it) {
                                        PasskeyVault.Service.YOUTUBE -> "YouTube"
                                        PasskeyVault.Service.SPOTIFY -> "Spotify"
                                        PasskeyVault.Service.DISCORD -> "Discord"
                                        PasskeyVault.Service.LASTFM -> "Last.fm"
                                        PasskeyVault.Service.SCROBBLERS -> "ListenBrainz, Sonosphere, teal.fm"
                                        PasskeyVault.Service.SETTINGS -> "Settings"
                                    }
                                }
                            ),
                        onClick = {
                            activity?.let { a ->
                                PasskeyVault.restoreAll(a, title, subSignIn, cancel) { r ->
                                    Toast.makeText(
                                        context,
                                        if (r.cancelled) context.getString(R.string.pk_cancelled) else passkeySummary(context, r),
                                        Toast.LENGTH_LONG
                                    ).show()
                                    version++
                                }
                            }
                        },
                        showChevron = true
                    )
                    SettingsRow(
                        icon = Icons.Rounded.Edit,
                        title = stringResource(R.string.pk_edit),
                        subtitle = stringResource(R.string.pk_edit_sub),
                        onClick = {
                            activity?.let { a ->
                                PasskeyVault.authenticate(a, title, stringResource_edit, cancel) { ok ->
                                    if (ok) {
                                        selection = PasskeyVault.Service.entries
                                            .filter { PasskeyVault.isSelected(context, it) }.toSet()
                                        editOpen = true
                                    } else {
                                        Toast.makeText(context, context.getString(R.string.pk_cancelled), Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        },
                        showChevron = true
                    )
                }
            }
        }
    }
}


/**
 * Small "Sign in with passkey" button shown under a login. Appears only when
 * a saved login for [service] exists (also after the app's data was cleared).
 */
@Composable
internal fun PasskeySignInButton(
    service: PasskeyVault.Service,
    label: String,
    onRestored: () -> Unit
) {
    val context = LocalContext.current
    if (!PasskeyVault.isSupported(context)) return
    androidx.compose.material3.TextButton(
        onClick = {
            PasskeyVault.findActivity(context)?.let { a ->
                PasskeyVault.offer(a, service, label, onRestored = onRestored, onSkip = {}, manual = true)
            }
        },
        modifier = androidx.compose.ui.Modifier.fillMaxWidth()
    ) {
        androidx.compose.material3.Icon(
            Icons.Rounded.Fingerprint, contentDescription = null,
            modifier = androidx.compose.ui.Modifier.size(18.dp)
        )
        androidx.compose.material3.Text("  " + stringResource(R.string.pk_signin))
    }
}

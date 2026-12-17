package com.jodx.videomusic.ui.settings

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jodx.videomusic.R
import com.jodx.videomusic.ui.theme.liquidGlass
import com.jodx.videomusic.ui.theme.RefreshChoice
import com.jodx.videomusic.ui.theme.RefreshOutcome
import com.jodx.videomusic.ui.theme.RefreshRate

/**
 * Refresh rate: Auto, Standard (60), Fast (120), Max (144). Every line of text
 * under the buttons comes from what this screen reports, not from a guess: the
 * rates it supports, and the rate it is running at right now.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun RefreshRateSection() {
    val context = LocalContext.current
    LaunchedLoad(context)
    val choice = RefreshRate.choice
    val force = RefreshRate.force

    var tick by remember { mutableStateOf(0) }
    DisposableEffect(context) {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) {}
            override fun onDisplayRemoved(displayId: Int) {}
            override fun onDisplayChanged(displayId: Int) { tick++ }
        }
        dm.registerDisplayListener(listener, null)
        onDispose { dm.unregisterDisplayListener(listener) }
    }

    val display: Display? = RefreshRate.displayOf(context)
    val rates = remember(display, tick) { display?.let { RefreshRate.supportedRates(it) }.orEmpty() }
    val nowHz = display?.refreshRate?.let { RefreshRate.label(it) }
    val resolution = remember(choice, rates, force) { RefreshRate.resolve(choice, rates, force) }

    val options = listOf(
        RefreshChoice.AUTO to stringResource(R.string.cz_refresh_auto),
        RefreshChoice.STANDARD to stringResource(R.string.cz_refresh_standard),
        RefreshChoice.SMOOTH to stringResource(R.string.cz_refresh_smooth),
        RefreshChoice.FAST to stringResource(R.string.cz_refresh_fast),
        RefreshChoice.MAX to stringResource(R.string.cz_refresh_max),
    )

    SettingsSection(title = stringResource(R.string.cz_refresh_title)) {
        SettingsCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 14.dp)
            ) {
                Text(
                    text = stringResource(R.string.cz_refresh_sub),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(10.dp))
                options.chunked(3).forEachIndexed { rowIndex, rowOptions ->
                    if (rowIndex > 0) Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                    ) {
                        rowOptions.forEachIndexed { index, (c, label) ->
                            ToggleButton(
                                checked = choice == c,
                                onCheckedChange = { RefreshRate.setChoice(context, c) },
                                modifier = Modifier
                                    .weight(1f)
                                    .liquidGlass(androidx.compose.foundation.shape.RoundedCornerShape(50), 0.8f),
                                shapes = when (index) {
                                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                                    rowOptions.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                                },
                                colors = ToggleButtonDefaults.colors(
                                    containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f),
                                    checkedContainerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                    checkedContentColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                            ) {
                                Text(label, maxLines = 1)
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                val supportedList = rates.joinToString(", ") { RefreshRate.label(it).toString() }
                val status = when {
                    rates.isEmpty() -> stringResource(R.string.cz_refresh_unknown)
                    resolution.outcome == RefreshOutcome.SYSTEM ->
                        stringResource(R.string.cz_refresh_status_auto)
                    resolution.outcome == RefreshOutcome.EXACT ->
                        stringResource(R.string.cz_refresh_status_exact, RefreshRate.label(resolution.appliedHz ?: 0f))
                    resolution.outcome == RefreshOutcome.FORCED_TOP ->
                        stringResource(R.string.cz_refresh_status_forced_top, RefreshRate.label(resolution.appliedHz ?: 0f))
                    resolution.outcome == RefreshOutcome.FORCED_NEAR ->
                        stringResource(
                            R.string.cz_refresh_status_forced_near,
                            choice.targetHz,
                            RefreshRate.label(resolution.appliedHz ?: 0f)
                        )
                    resolution.outcome == RefreshOutcome.LOWER_USED ->
                        stringResource(
                            R.string.cz_refresh_status_lower,
                            choice.targetHz,
                            RefreshRate.label(resolution.appliedHz ?: 0f)
                        )
                    else ->
                        stringResource(
                            R.string.cz_refresh_status_higher,
                            choice.targetHz,
                            RefreshRate.label(resolution.appliedHz ?: 0f)
                        )
                }
                Text(
                    text = status,
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.bodySmall
                )
                if (rates.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.cz_refresh_supported, supportedList),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (nowHz != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.cz_refresh_now, nowHz),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                if (force) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.cz_refresh_force_on_note),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.cz_refresh_desc),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall
                )
            }
            SettingsToggleRow(
                icon = Icons.Rounded.Speed,
                title = stringResource(R.string.cz_refresh_force),
                subtitle = stringResource(R.string.cz_refresh_force_sub),
                enabled = force,
                onToggle = { RefreshRate.setForce(context, it) },
                tint = MaterialTheme.colorScheme.tertiary
            )
        }
    }
}

@Composable
private fun LaunchedLoad(context: Context) {
    remember(context) { RefreshRate.load(context); true }
}

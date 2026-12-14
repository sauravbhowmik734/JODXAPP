package com.jodx.videomusic.ui.settings

import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.setValue
import com.jodx.videomusic.ui.home.titleRes
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.RoundedCorner
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jodx.videomusic.R
import com.jodx.videomusic.data.PlayerStyle
import com.jodx.videomusic.data.ThemePreferences
import com.jodx.videomusic.ui.theme.ThemeMode
import kotlin.math.roundToInt

/**
 * Everything about how JODX looks and behaves, in one place and sorted by the
 * part of the app it changes: its colours, its players, its layout and how it
 * answers a touch.
 *
 * A page of ways in rather than a page of settings. Each row opens the page
 * that owns that surface and shows what is chosen there now, as the hub's rows
 * do, so the whole look of the app can be read off this one screen. A setting
 * that changes how something looks or what a gesture does belongs behind one of
 * these rows; a new surface gets a row of its own here, not a row on the hub.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun CustomizationSettingsPage(
    currentThemeMode: ThemeMode,
    colorPalette: String,
    appIcon: String,
    uiScale: Float,
    playerStyle: PlayerStyle,
    spotlightHome: Boolean,
    nonExpressiveNavigationBar: Boolean,
    hapticsLevel: String,
    onOpenPage: (SettingsPage) -> Unit,
    onBack: () -> Unit
) {
    val themeLabel = when (currentThemeMode) {
        ThemeMode.SYSTEM -> "System"
        ThemeMode.LIGHT -> "Light"
        ThemeMode.DARK -> "Dark"
    }
    val paletteName = if (colorPalette == ThemePreferences.DEFAULT_COLOR_PALETTE) {
        "Dynamic"
    } else {
        com.jodx.videomusic.ui.theme.findPalette(colorPalette)?.name ?: "Dynamic"
    }
    val currentAppIcon = remember(appIcon) { AppIcon.fromId(appIcon) }
    val hapticsLabel = stringResource(
        when (hapticsLevel) {
            "off" -> R.string.haptic_level_off
            "subtle" -> R.string.haptic_level_subtle
            "expressive" -> R.string.haptic_level_rich
            else -> R.string.haptic_level_balanced
        }
    )

    val scope = LocalSettingsScope.current

    SettingsDetailScaffold(
        title = stringResource(R.string.settings_customization),
        onBack = onBack
    ) {
        item {
            SettingsSection(title = stringResource(R.string.cz_section_look)) {
                SettingsCard {
                    SettingsHubRow(
                        icon = Icons.Rounded.Palette,
                        title = stringResource(R.string.settings_theme_and_colors),
                        value = "$themeLabel, $paletteName",
                        onClick = { onOpenPage(SettingsPage.APPEARANCE) },
                        tint = MaterialTheme.colorScheme.tertiary,
                        iconShape = MaterialShapes.Cookie9Sided.toShape(),
                        explanation = stringResource(R.string.cz_info_theme)
                    )
                    SettingsHubRow(
                        icon = Icons.Rounded.AutoAwesome,
                        title = stringResource(R.string.sp_app_icon),
                        value = stringResource(currentAppIcon.titleRes),
                        onClick = { onOpenPage(SettingsPage.APP_ICON) },
                        tint = MaterialTheme.colorScheme.tertiary,
                        iconShape = MaterialShapes.Sunny.toShape(),
                        explanation = stringResource(R.string.si_app_icon)
                    )
                    SettingsHubRow(
                        icon = Icons.Rounded.FormatSize,
                        title = stringResource(R.string.sp_display_size),
                        value = "${(uiScale * 100).roundToInt()}%",
                        onClick = { onOpenPage(SettingsPage.DISPLAY_SIZE) },
                        tint = MaterialTheme.colorScheme.tertiary,
                        iconShape = MaterialShapes.Pentagon.toShape(),
                        explanation = stringResource(R.string.si_display_size)
                    )
                    val glassContext = LocalContext.current
                    val glassPrefs = remember(glassContext) { ThemePreferences(glassContext.applicationContext) }
                    val glass by glassPrefs.glassCustomization.collectAsState()
                    SettingsToggleRow(
                        icon = Icons.Rounded.AutoAwesome,
                        title = stringResource(R.string.cz_glass_all),
                        subtitle = stringResource(R.string.cz_glass_all_sub),
                        enabled = glass.all,
                        onToggle = { glassPrefs.setGlassCustomization(glass.withAll(it)) },
                        tint = MaterialTheme.colorScheme.tertiary
                    )
                    SettingsToggleRow(
                        icon = Icons.Rounded.BlurOn,
                        title = stringResource(R.string.cz_glass),
                        subtitle = stringResource(R.string.cz_glass_sub),
                        enabled = glass.enabled,
                        onToggle = { glassPrefs.setGlassCustomization(glass.copy(enabled = it)) },
                        tint = MaterialTheme.colorScheme.tertiary
                    )
                    AnimatedVisibility(
                        visible = glass.enabled,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        SettingsToggleRow(
                            icon = Icons.Rounded.Home,
                            title = stringResource(R.string.cz_glass_tabs),
                            subtitle = stringResource(R.string.cz_glass_tabs_sub),
                            enabled = glass.tabs,
                            onToggle = { glassPrefs.setGlassCustomization(glass.copy(tabs = it)) },
                            tint = MaterialTheme.colorScheme.tertiary
                        )
                    }
                    AnimatedVisibility(
                        visible = glass.enabled,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        SettingsToggleRow(
                            icon = Icons.Rounded.Layers,
                            title = stringResource(R.string.cz_glass_everywhere),
                            subtitle = stringResource(R.string.cz_glass_everywhere_sub),
                            enabled = glass.everywhere,
                            onToggle = { glassPrefs.setGlassCustomization(glass.copy(everywhere = it)) },
                            tint = MaterialTheme.colorScheme.tertiary
                        )
                    }
                    AnimatedVisibility(
                        visible = glass.enabled,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        SettingsToggleRow(
                            icon = Icons.Rounded.Settings,
                            title = stringResource(R.string.cz_glass_settings),
                            subtitle = stringResource(R.string.cz_glass_settings_sub),
                            enabled = glass.settings,
                            onToggle = { glassPrefs.setGlassCustomization(glass.copy(settings = it)) },
                            tint = MaterialTheme.colorScheme.tertiary
                        )
                    }
                    AnimatedVisibility(
                        visible = glass.enabled,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        SettingsToggleRow(
                            icon = Icons.Rounded.ViewInAr,
                            title = "Gyro 3D",
                            subtitle = "Tilt your phone a little and every glass surface moves in 3D",
                            enabled = com.jodx.videomusic.ui.theme.GyroTilt.enabled,
                            onToggle = { com.jodx.videomusic.ui.theme.GyroTilt.setEnabled(glassContext, it) },
                            tint = MaterialTheme.colorScheme.tertiary
                        )
                    }
                }
            }
        }

        item {
            RefreshRateSection()
        }

        if (scope.video) {
            item {
                AmbientLightSection()
            }
        }

        item {
            SettingsSection(title = stringResource(R.string.cz_section_players)) {
                SettingsCard {
                    if (scope.music) {
                        SettingsHubRow(
                            icon = Icons.Rounded.PlayCircle,
                            title = stringResource(R.string.settings_player),
                            value = com.jodx.videomusic.ui.player.playerStyleInfo(playerStyle).label,
                            onClick = { onOpenPage(SettingsPage.PLAYER) },
                            iconShape = MaterialShapes.Clover4Leaf.toShape(),
                            explanation = stringResource(R.string.si_hub_player)
                        )
                    }
                    if (scope.music) {
                        SettingsHubRow(
                            icon = Icons.Rounded.PictureInPictureAlt,
                            title = stringResource(R.string.sp_mini_player),
                            value = miniPlayerSummary(),
                            onClick = { onOpenPage(SettingsPage.MINI_PLAYER) },
                            iconShape = MaterialShapes.Pill.toShape(),
                            explanation = stringResource(R.string.cz_info_mini_player)
                        )
                    }
                    if (scope.music) {
                        SettingsHubRow(
                            icon = Icons.Rounded.MusicNote,
                            title = stringResource(R.string.lyrics_look_title),
                            value = lyricsAppearanceSummary(),
                            onClick = { onOpenPage(SettingsPage.LYRICS_APPEARANCE) },
                            iconShape = MaterialShapes.Pill.toShape()
                        )
                    }
                    run {
                        var showAudioFx by remember { mutableStateOf(false) }
                        SettingsHubRow(
                            icon = Icons.Rounded.GraphicEq,
                            title = "External audio effects",
                            value = "Equalizer, reverb, bass",
                            onClick = { showAudioFx = true },
                            iconShape = MaterialShapes.Burst.toShape(),
                            explanation = "Turn on to show audio effects in the player menus"
                        )
                        if (showAudioFx) {
                            com.jodx.videomusic.ui.player.AudioFxSheet(null) { showAudioFx = false }
                        }
                    }
                    if (scope.music) {
                        SettingsHubRow(
                            icon = Icons.Rounded.Bedtime,
                            title = stringResource(R.string.standby_title),
                            value = standbySummary(),
                            onClick = { onOpenPage(SettingsPage.STANDBY) },
                            iconShape = MaterialShapes.Arch.toShape(),
                            explanation = stringResource(R.string.cz_info_standby)
                        )
                    }
                    if (scope.video) {
                        SettingsHubRow(
                            icon = Icons.Rounded.SmartDisplay,
                            title = stringResource(R.string.cz_video_player),
                            value = videoPlayerSummary(),
                            onClick = { onOpenPage(SettingsPage.VIDEO_PLAYER) },
                            iconShape = MaterialShapes.Gem.toShape(),
                            explanation = stringResource(R.string.cz_info_video_player)
                        )
                    }
                    // Always here, reading Off, rather than appearing once
                    // it is on: this row is the only way to the switch.
                    if (scope.video) {
                        SettingsHubRow(
                            icon = Icons.Rounded.AutoAwesome,
                            title = stringResource(R.string.sp_video_shaders),
                            value = videoShadersSummary(),
                            onClick = { onOpenPage(SettingsPage.VIDEO_SHADERS) },
                            iconShape = MaterialShapes.Burst.toShape(),
                            explanation = stringResource(R.string.si_video_shaders)
                        )
                    }
                }
            }
        }

        item {
            val hubContext = androidx.compose.ui.platform.LocalContext.current
            val hubHomeStyle by remember(hubContext) {
                com.jodx.videomusic.data.ThemePreferences(hubContext).homeStyle
            }.collectAsState()
            SettingsSection(title = stringResource(R.string.cz_section_layout)) {
                SettingsCard {
                    SettingsHubRow(
                        icon = Icons.Rounded.Dashboard,
                        title = stringResource(R.string.sp_home_and_navigation),
                        value = stringResource(
                            hubHomeStyle.titleRes()
                        ) + ", " + stringResource(
                            if (nonExpressiveNavigationBar) R.string.sp_nav_standard
                            else R.string.sp_nav_floating
                        ),
                        onClick = { onOpenPage(SettingsPage.HOME_NAVIGATION) },
                        tint = MaterialTheme.colorScheme.secondary,
                        iconShape = MaterialShapes.Cookie6Sided.toShape(),
                        explanation = stringResource(R.string.cz_info_home)
                    )
                    if (scope.video) {
                        SettingsHubRow(
                            icon = Icons.Rounded.VideoLibrary,
                            title = stringResource(R.string.cz_video_feed),
                            value = videoFeedSummary(),
                            onClick = { onOpenPage(SettingsPage.VIDEO_FEED) },
                            tint = MaterialTheme.colorScheme.secondary,
                            iconShape = MaterialShapes.Cookie4Sided.toShape(),
                            explanation = stringResource(R.string.cz_info_video_feed)
                        )
                    }
                    SettingsHubRow(
                        icon = Icons.Rounded.TouchApp,
                        title = stringResource(R.string.settings_gestures),
                        value = stringResource(R.string.cz_gestures_value, hapticsLabel),
                        onClick = { onOpenPage(SettingsPage.GESTURES) },
                        tint = MaterialTheme.colorScheme.secondary,
                        iconShape = MaterialShapes.SoftBurst.toShape(),
                        explanation = stringResource(R.string.cz_info_gestures)
                    )
                }
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}


/**
 * Ambient light around video: a glow in the picture's colours that fills the
 * bars around a video that does not fill the screen. A switch, how fast the
 * glow follows the picture, and how far it spreads.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AmbientLightSection() {
    val context = LocalContext.current
    val prefs = remember(context) { ThemePreferences(context.applicationContext) }
    val enabled by prefs.ambientLightEnabled.collectAsState()
    val speed by prefs.ambientLightSpeed.collectAsState()
    val spread by prefs.ambientLightSpread.collectAsState()
    val corner by prefs.ambientCorner.collectAsState()

    val cornerLabels = listOf(
        stringResource(R.string.cz_ambient_corner_off),
        stringResource(R.string.cz_ambient_corner_small),
        stringResource(R.string.cz_ambient_corner_big),
    )
    val speedLabels = listOf(
        stringResource(R.string.cz_ambient_speed_very_slow),
        stringResource(R.string.cz_ambient_speed_slow),
        stringResource(R.string.cz_ambient_speed_medium),
        stringResource(R.string.cz_ambient_speed_fast),
        stringResource(R.string.cz_ambient_speed_max),
    )
    val spreadLabels = listOf(
        stringResource(R.string.cz_ambient_spread_narrow),
        stringResource(R.string.cz_ambient_spread_medium),
        stringResource(R.string.cz_ambient_spread_wide),
    )
    var showSpeedDialog by remember { mutableStateOf(false) }
    var showSpreadDialog by remember { mutableStateOf(false) }
    var showCornerDialog by remember { mutableStateOf(false) }

    SettingsSection(title = stringResource(R.string.cz_section_ambient)) {
        SettingsCard {
            SettingsToggleRow(
                icon = Icons.Rounded.LightMode,
                title = stringResource(R.string.cz_ambient_light),
                subtitle = stringResource(R.string.cz_ambient_light_sub),
                enabled = enabled,
                onToggle = { prefs.setAmbientLightEnabled(it) },
                tint = MaterialTheme.colorScheme.tertiary
            )
            SettingsHubRow(
                icon = Icons.Rounded.RoundedCorner,
                title = stringResource(R.string.cz_ambient_corner),
                value = cornerLabels[corner.coerceIn(0, cornerLabels.lastIndex)],
                onClick = { showCornerDialog = true },
                tint = MaterialTheme.colorScheme.tertiary,
                explanation = stringResource(R.string.cz_ambient_corner_sub)
            )
            AnimatedVisibility(
                visible = enabled,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                SettingsHubRow(
                    icon = Icons.Rounded.BlurOn,
                    title = stringResource(R.string.cz_ambient_spread),
                    value = spreadLabels[spread.coerceIn(0, spreadLabels.lastIndex)],
                    onClick = { showSpreadDialog = true },
                    tint = MaterialTheme.colorScheme.tertiary,
                    explanation = stringResource(R.string.cz_ambient_spread_sub)
                )
            }
            AnimatedVisibility(
                visible = enabled,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                SettingsHubRow(
                    icon = Icons.Rounded.Speed,
                    title = stringResource(R.string.cz_ambient_speed),
                    value = speedLabels[speed.coerceIn(0, speedLabels.lastIndex)],
                    onClick = { showSpeedDialog = true },
                    tint = MaterialTheme.colorScheme.tertiary,
                    explanation = stringResource(R.string.cz_ambient_speed_sub)
                )
            }
        }
    }

    if (showCornerDialog) {
        AmbientChoiceDialog(
            title = stringResource(R.string.cz_ambient_corner),
            message = stringResource(R.string.cz_ambient_corner_sub),
            labels = cornerLabels,
            selectedIndex = corner,
            onSelect = {
                prefs.setAmbientCorner(it)
                showCornerDialog = false
            },
            onDismiss = { showCornerDialog = false }
        )
    }
    if (showSpreadDialog) {
        AmbientChoiceDialog(
            title = stringResource(R.string.cz_ambient_spread),
            message = stringResource(R.string.cz_ambient_spread_sub),
            labels = spreadLabels,
            selectedIndex = spread,
            onSelect = {
                prefs.setAmbientLightSpread(it)
                showSpreadDialog = false
            },
            onDismiss = { showSpreadDialog = false }
        )
    }
    if (showSpeedDialog) {
        AmbientChoiceDialog(
            title = stringResource(R.string.cz_ambient_speed),
            message = stringResource(R.string.cz_ambient_speed_sub),
            labels = speedLabels,
            selectedIndex = speed,
            onSelect = {
                prefs.setAmbientLightSpeed(it)
                showSpeedDialog = false
            },
            onDismiss = { showSpeedDialog = false }
        )
    }
}

/** A short list of answers in a dialog, one radio row each. */
@Composable
private fun AmbientChoiceDialog(
    title: String,
    message: String,
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { androidx.compose.material3.Text(title) },
        text = {
            androidx.compose.foundation.layout.Column {
                androidx.compose.material3.Text(
                    text = message,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.height(12.dp))
                labels.forEachIndexed { index, label ->
                    androidx.compose.foundation.layout.Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = index == selectedIndex,
                                role = androidx.compose.ui.semantics.Role.RadioButton,
                                onClick = { onSelect(index) }
                            )
                            .padding(vertical = 10.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                    ) {
                        androidx.compose.material3.RadioButton(
                            selected = index == selectedIndex,
                            onClick = null
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        androidx.compose.material3.Text(label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) {
                androidx.compose.material3.Text(stringResource(android.R.string.cancel))
            }
        }
    )
}

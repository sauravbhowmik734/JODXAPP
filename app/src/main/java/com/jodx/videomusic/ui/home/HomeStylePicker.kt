package com.jodx.videomusic.ui.home
import com.jodx.videomusic.ui.theme.liquidGlass
import androidx.compose.ui.res.stringResource
import com.jodx.videomusic.R

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.jodx.videomusic.data.HomeStyle
import com.jodx.videomusic.data.ThemePreferences
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * The Home layout choice, as a row of wireframes you swipe through rather than
 * a list of names.
 *
 * A home layout is a shape, and nobody can pick between "classic" and "dense"
 * from the labels alone. The previews are deliberately abstract - blocks, not a
 * screenshot - so they never go stale when a Home changes, the way a bitmap
 * mock would. Same reasoning as PlayerStylePreview's wireframes in the
 * player-style picker.
 *
 * It owns its own state: it reads and writes the Home style through
 * [ThemePreferences], whose flows are fanned out to every instance, so the
 * onboarding screen and the Settings page show the same choice without either
 * threading it through.
 *
 * Non-lazy on purpose: this renders inside a scrolling column (onboarding, a
 * Settings card), and a lazy container nested in a scrollable parent has
 * unbounded height. A horizontally scrolling Row has no such problem.
 */
@Composable
fun HomeStylePicker(
    modifier: Modifier = Modifier,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember(context) { ThemePreferences(context) }
    val style by prefs.homeStyle.collectAsState()
    val haptics = com.jodx.videomusic.util.rememberJODXHaptics()
    val scroll = rememberScrollState()
    val density = androidx.compose.ui.platform.LocalDensity.current

    // Open with the chosen card in view: a style several swipes along would
    // otherwise be selected somewhere the person cannot see.
    LaunchedEffect(Unit) {
        val index = HomeStyle.entries.indexOf(style)
        val cardPx = with(density) { (HOME_CARD_WIDTH + HOME_CARD_GAP).roundToPx() }
        scroll.scrollTo((index * cardPx).coerceAtLeast(0))
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(scroll)
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(HOME_CARD_GAP),
    ) {
        HomeStyle.entries.forEach { entry ->
            HomeStyleOption(
                title = stringResource(entry.titleRes()),
                description = stringResource(entry.descriptionRes()),
                selected = style == entry,
                onClick = {
                    if (style != entry) {
                        haptics.confirm()
                        prefs.setHomeStyle(entry)
                    }
                },
                modifier = Modifier.width(HOME_CARD_WIDTH),
            ) { HomeStyleWireframe(entry) }
        }
    }
}

private val HOME_CARD_WIDTH = 144.dp
private val HOME_CARD_GAP = 12.dp

internal fun HomeStyle.titleRes(): Int = when (this) {
    HomeStyle.CLASSIC -> R.string.hs_classic
    HomeStyle.SPOTLIGHT -> R.string.hs_spotlight
    HomeStyle.SPOTIFY -> R.string.hs_spotify
    HomeStyle.APPLE_MUSIC -> R.string.hs_apple_music
    HomeStyle.MOSAIC -> R.string.hs_mosaic
    HomeStyle.MINIMAL -> R.string.hs_minimal
}

private fun HomeStyle.descriptionRes(): Int = when (this) {
    HomeStyle.CLASSIC -> R.string.hs_classic_desc
    HomeStyle.SPOTLIGHT -> R.string.hs_spotlight_desc
    HomeStyle.SPOTIFY -> R.string.hs_spotify_desc
    HomeStyle.APPLE_MUSIC -> R.string.hs_apple_music_desc
    HomeStyle.MOSAIC -> R.string.hs_mosaic_desc
    HomeStyle.MINIMAL -> R.string.hs_minimal_desc
}

@Composable
private fun HomeStyleWireframe(style: HomeStyle) {
    when (style) {
        HomeStyle.CLASSIC -> ClassicHomeWireframe()
        HomeStyle.SPOTLIGHT -> SpotlightHomeWireframe()
        HomeStyle.SPOTIFY -> SpotifyHomeWireframe()
        HomeStyle.APPLE_MUSIC -> AppleMusicHomeWireframe()
        HomeStyle.MOSAIC -> MosaicHomeWireframe()
        HomeStyle.MINIMAL -> MinimalHomeWireframe()
    }
}

@Composable
private fun HomeStyleOption(
    title: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    preview: @Composable () -> Unit,
) {
    // The selection ring grows rather than appearing, so switching between the
    // two reads as one control moving instead of two independently blinking.
    val ringWidth by animateDpAsState(
        targetValue = if (selected) 2.dp else 0.dp,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy),
        label = "homeStyleRing",
    )

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        modifier = (modifier.border(
            width = ringWidth,
            color = MaterialTheme.colorScheme.primary,
            shape = RoundedCornerShape(20.dp),
        )).liquidGlass(RoundedCornerShape(20.dp), 0.8f),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(96.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(8.dp),
            ) { preview() }
            Spacer(Modifier.height(10.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = description,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Hero block, then a row of wide cards: the shape of the current Home. */
@Composable
private fun ClassicHomeWireframe() {
    val block = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
    val faint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        WireBar(color = block, height = 30.dp, fraction = 1f)
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            repeat(3) {
                Box(
                    Modifier
                        .size(width = 22.dp, height = 26.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(faint),
                )
            }
        }
        WireBar(color = faint, height = 6.dp, fraction = 0.5f)
    }
}

/** Chips, a two-column shortcut grid, then a shelf: the shape of Spotlight. */
@Composable
private fun SpotlightHomeWireframe() {
    val block = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
    val faint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        // chips
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            repeat(3) {
                Box(
                    Modifier
                        .size(width = 14.dp, height = 6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(if (it == 0) block else faint),
                )
            }
        }
        // shortcut grid, two columns
        repeat(2) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                repeat(2) {
                    Box(
                        Modifier
                            .size(width = 27.dp, height = 12.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(block.copy(alpha = 0.5f)),
                    )
                }
            }
        }
        // a shelf of artwork cards
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(3) {
                Box(
                    Modifier
                        .size(18.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(faint),
                )
            }
        }
    }
}

@Composable
private fun WireBar(color: Color, height: androidx.compose.ui.unit.Dp, fraction: Float) {
    Box(
        Modifier
            .fillMaxWidth(fraction)
            .height(height)
            .clip(RoundedCornerShape(3.dp))
            .background(color),
    )
}

/** Velune: a greeting and title, quick-pick rows, then a shelf. */
@Composable
private fun SpotifyHomeWireframe() {
    val block = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
    val faint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        WireBar(color = faint, height = 4.dp, fraction = 0.3f)
        WireBar(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f), height = 7.dp, fraction = 0.45f)
        repeat(3) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(9.dp).clip(RoundedCornerShape(2.dp)).background(block))
                WireBar(color = faint, height = 4.dp, fraction = 0.8f)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(3) { Box(Modifier.size(16.dp).clip(RoundedCornerShape(3.dp)).background(faint)) }
        }
    }
}

/** Gyawun: a search pill, chips, then a glass card of rows. */
@Composable
private fun AppleMusicHomeWireframe() {
    val block = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
    val faint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(faint))
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            repeat(3) { Box(Modifier.size(width = 16.dp, height = 7.dp).clip(RoundedCornerShape(4.dp)).background(block)) }
        }
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(faint).padding(4.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            repeat(3) { WireBar(color = block, height = 5.dp, fraction = 0.8f) }
        }
    }
}

/** Cubic: a title bar, a shelf, then tiles with a coloured edge. */
@Composable
private fun MosaicHomeWireframe() {
    val block = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
    val faint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        WireBar(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f), height = 7.dp, fraction = 0.5f)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(3) { Box(Modifier.size(20.dp).clip(RoundedCornerShape(5.dp)).background(block)) }
        }
        repeat(2) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                repeat(2) { Box(Modifier.size(width = 29.dp, height = 10.dp).clip(RoundedCornerShape(4.dp)).background(faint)) }
            }
        }
    }
}

/** SpatialFlow: a search pill, a big name, then a featured card. */
@Composable
private fun MinimalHomeWireframe() {
    val block = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
    val faint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.fillMaxWidth().height(9.dp).clip(RoundedCornerShape(5.dp)).background(faint))
        WireBar(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f), height = 10.dp, fraction = 0.55f)
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(faint).padding(4.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.size(14.dp).clip(RoundedCornerShape(3.dp)).background(block))
                WireBar(color = faint, height = 5.dp, fraction = 0.7f)
            }
            WireBar(color = block, height = 7.dp, fraction = 1f)
        }
    }
}

package com.jodx.videomusic.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.jodx.videomusic.ui.theme.LiquidUi
import com.jodx.videomusic.ui.theme.liquidUi
import com.jodx.videomusic.ui.theme.rememberGlassBackdropBase
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop

/**
 * A [Scaffold] whose top bar behaves like the Home one under Liquid UI: the
 * page passes under it and the bar bends it like a lens. With Liquid UI off
 * the bar stands on [containerColor]. The bar itself must be transparent, and
 * the page must leave the top padding inside its list, not around it.
 */
@Composable
fun GlassTopScaffold(
    topBar: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.background,
    bottomBar: @Composable () -> Unit = {},
    snackbarHost: @Composable () -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {},
    contentWindowInsets: WindowInsets = ScaffoldDefaults.contentWindowInsets,
    content: @Composable (PaddingValues) -> Unit,
) {
    val glass = LiquidUi.active
    val page = MaterialTheme.colorScheme.background
    val barColor = if (containerColor == Color.Transparent) page else containerColor
    val base by rememberUpdatedState(rememberGlassBackdropBase(barColor))
    val backdrop = rememberLayerBackdrop {
        base(this)
        drawContent()
    }
    Scaffold(
        modifier = modifier,
        containerColor = containerColor,
        bottomBar = bottomBar,
        snackbarHost = snackbarHost,
        floatingActionButton = floatingActionButton,
        contentWindowInsets = contentWindowInsets,
        topBar = {
            Box(
                Modifier
                    .fillMaxWidth()
                    .then(
                        if (glass) {
                            Modifier.liquidUi(
                                RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp),
                                backdrop
                            )
                        } else {
                            Modifier.background(barColor)
                        }
                    )
            ) { topBar() }
        },
    ) { padding ->
        if (glass) {
            Box(Modifier.fillMaxSize().layerBackdrop(backdrop)) { content(padding) }
        } else {
            content(padding)
        }
    }
}

/** The recording of a page for a bar that floats over it. */
@Composable
fun rememberPageGlass(): com.kyant.backdrop.backdrops.LayerBackdrop {
    val base by rememberUpdatedState(rememberGlassBackdropBase(MaterialTheme.colorScheme.background))
    return rememberLayerBackdrop {
        base(this)
        drawContent()
    }
}

/** Put on the page under a floating bar. Never on an ancestor of the bar. */
fun Modifier.recordPageGlass(backdrop: com.kyant.backdrop.backdrops.LayerBackdrop): Modifier =
    if (LiquidUi.active) layerBackdrop(backdrop) else this

/** The glass behind a floating bar's buttons, fading in with [alpha]. */
@Composable
fun androidx.compose.foundation.layout.BoxScope.PageGlassPlate(
    backdrop: com.kyant.backdrop.backdrops.LayerBackdrop,
    alpha: () -> Float,
) {
    Box(
        Modifier
            .matchParentSize()
            .graphicsLayer { this.alpha = alpha() }
            .liquidUi(RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp), backdrop)
    )
}

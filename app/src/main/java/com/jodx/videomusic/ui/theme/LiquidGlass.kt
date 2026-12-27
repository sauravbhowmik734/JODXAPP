package com.jodx.videomusic.ui.theme

import com.kyant.backdrop.backdrops.layerBackdrop
import android.os.Build
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.colorControls
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.LayoutDirection

/** The looping phase (0..2pi) the glass animates by. Null outside an area wearing glass. */
val LocalGlassTime = staticCompositionLocalOf<androidx.compose.runtime.State<Float>?> { null }

/** The colours the liquid pools are tinted with, taken from the scheme. */
@Composable
fun glassTints(): List<Color> {
    val cs = MaterialTheme.colorScheme
    return remember(cs.primary, cs.tertiary, cs.secondary) { listOf(cs.primary, cs.tertiary, cs.secondary) }
}

/**
 * The live content glass surfaces sample (blur + lens refraction). Provided per
 * screen by the layout that owns both the content and the chrome floating over
 * it; null means "no backdrop here" and the static finish is used instead.
 */
val LocalGlassBackdrop = staticCompositionLocalOf<Backdrop?> { null }

/** True inside an area that is currently wearing glass. */
val LocalGlassActive = compositionLocalOf { false }

/**
 * The scheme with its container ramp turned translucent, so whatever sits
 * behind a card, sheet or bar (artwork, a scrolling list, the page) shows
 * through it. The higher the container the more opaque it stays: a dialog or a
 * sheet carries text and must stay legible over a busy picture. A remap of
 * alphas only, never a new colour.
 */
fun ColorScheme.glassified(all: Boolean = false): ColorScheme {
    // onBackground, not background: under All Glass the background is transparent.
    val dark = onBackground.luminance() > 0.5f
    // Same adaptive glass grey the Convx glass uses (bright, never a near-black slab).
    val glassGrey = if (dark) Color(0xFF2A2A32) else Color(0xFFFAFAFA)
    fun lift(c: Color) = lerp(c, glassGrey, if (dark) 0.30f else 0.35f)
    val glass = copy(
        surfaceContainerLowest = lift(surfaceContainerLowest).copy(alpha = 0.70f),
        surfaceContainerLow = lift(surfaceContainerLow).copy(alpha = 0.74f),
        surfaceContainer = lift(surfaceContainer).copy(alpha = 0.78f),
        surfaceContainerHigh = lift(surfaceContainerHigh).copy(alpha = 0.90f),
        surfaceContainerHighest = lift(surfaceContainerHighest).copy(alpha = 0.94f),
    )
    if (!all) return glass
    // All Glass: the page itself is glass too. The background goes clear so the
    // glass backdrop painted at the root shows through every screen, and the
    // plain surfaces turn translucent with the containers.
    return glass.copy(
        background = Color.Transparent,
        surface = lift(surface).copy(alpha = 0.50f),
        surfaceBright = lift(surfaceBright).copy(alpha = 0.62f),
        surfaceDim = lift(surfaceDim).copy(alpha = 0.45f),
    )
}

/** True inside All Glass: pages are clear and the root paints the glass backdrop. */
val LocalGlassAmbient = compositionLocalOf { false }

/** Static, soft pools of the palette's colours: what All Glass surfaces sit on. */
internal fun DrawScope.drawGlassBase(bg: Color, tints: List<Color>) {
    drawRect(bg)
    // AMOLED black means black: no coloured pools on top of it.
    if (bg.luminance() < 0.02f) return
    val reach = maxOf(size.width, size.height) * 0.8f
    val spots = listOf(Offset(0.15f, 0.12f), Offset(0.9f, 0.45f), Offset(0.3f, 0.92f))
    for (i in 0 until minOf(3, tints.size)) {
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(tints[i].copy(alpha = 0.30f), Color.Transparent),
                center = Offset(size.width * spots[i].x, size.height * spots[i].y),
                radius = reach * (0.8f + 0.1f * i)
            )
        )
    }
}

/**
 * What the glass bars blur behind the page: the page colour, plus the glass
 * pools under All Glass. [fallback] is the page colour used otherwise.
 */
@Composable
fun rememberGlassBackdropBase(fallback: Color): DrawScope.() -> Unit {
    val all = LocalGlassAmbient.current
    val solid = LocalAppColorScheme.current
    return remember(all, solid, fallback) {
        val block: DrawScope.() -> Unit = if (all && solid != null) {
            val bg = solid.background
            val tints = listOf(solid.primary, solid.tertiary, solid.secondary)
            val paintAll: DrawScope.() -> Unit = { drawGlassBase(bg, tints) }
            paintAll
        } else {
            val paintFlat: DrawScope.() -> Unit = { drawRect(fallback) }
            paintFlat
        }
        block
    }
}

/**
 * Paints the liquid inside a glass surface, clipped to [outline]:
 *  - three soft pools of the palette's colours that drift slowly around, so the
 *    glass looks like it has something flowing inside it,
 *  - a bright specular band that sweeps across the face and comes back,
 *  - a pool of light where the glass swells at the upper left,
 *  - a thick, faint lens edge plus a sharp rim that is bright where light
 *    enters and catches again on the far side.
 *
 * [time] is a phase in 0..2pi that loops seamlessly (every motion below uses
 * whole multiples of it), read here in the draw phase so nothing recomposes
 * while it runs.
 */
internal fun DrawScope.drawLiquidGlass(
    outline: Outline,
    dark: Boolean,
    strength: Float = 1f,
    originX: Float = 0f,
    originY: Float = 0f,
    width: Float = size.width,
    height: Float = size.height,
    time: Float = 0f,
    tints: List<Color> = emptyList(),
) {
    // Convx-style finish, static: a soft pool of light where the glass swells
    // (upper left), a faint wide lens edge, and one thin specular rim lit from
    // the top-left at a fixed 45 degrees. [time] and [tints] are accepted for
    // call-site compatibility and ignored: nothing here animates.
    val s = strength.coerceIn(0f, 1.5f)
    val white = Color.White
    val reach = maxOf(minOf(width, height), width * 0.35f).coerceAtLeast(1f)
    val fullSize = androidx.compose.ui.geometry.Size(width, height)
    val top = Offset(originX, originY)
    clipPath(androidx.compose.ui.graphics.Path().apply { addOutline(outline) }) {
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(white.copy(alpha = (if (dark) 0.04f else 0.05f) * s), Color.Transparent),
                center = Offset(originX + reach * 0.35f, originY + reach * 0.25f),
                radius = reach * 0.9f
            ),
            topLeft = top,
            size = fullSize
        )
        drawOutline(
            outline = outline,
            brush = Brush.linearGradient(
                colors = listOf(white.copy(alpha = 0.05f * s), Color.Transparent, white.copy(alpha = 0.03f * s)),
                start = Offset(originX, originY),
                end = Offset(originX + width, originY + height)
            ),
            style = Stroke(width = 5f * density)
        )
    }
    if (!dark) {
        // White glass on a white page has nothing to show: give it a soft cool
        // edge and a faint shade at the bottom so it reads as a surface.
        val ink = Color(0xFF3B4A44)
        drawOutline(
            outline = outline,
            brush = Brush.verticalGradient(
                colors = listOf(ink.copy(alpha = 0.06f * s), ink.copy(alpha = 0.20f * s)),
                startY = originY,
                endY = originY + height
            ),
            style = Stroke(width = 1.1f * density)
        )
    }
    drawOutline(
        outline = outline,
        brush = Brush.linearGradient(
            colors = listOf(
                white.copy(alpha = (if (dark) 0.28f else 0.75f) * s),
                white.copy(alpha = 0.05f * s),
                Color.Transparent,
                white.copy(alpha = (if (dark) 0.14f else 0.55f) * s),
            ),
            start = Offset(originX, originY),
            end = Offset(originX + width, originY + height)
        ),
        style = Stroke(width = 0.8f * density)
    )
}

/**
 * The same static finish as [drawLiquidGlass], but its path, brushes and strokes
 * are built once per size by drawWithCache instead of on every draw, so a card
 * entering a scrolling list costs one cheap replay instead of a pile of allocations.
 */
internal class GlassFinish(
    private val outline: Outline,
    private val dark: Boolean,
    strength: Float,
    private val width: Float,
    private val height: Float,
    density: Float,
) {
    private val s = strength.coerceIn(0f, 1.5f)
    private val white = Color.White
    private val ink = Color(0xFF3B4A44)
    private val path = androidx.compose.ui.graphics.Path().apply { addOutline(outline) }
    private val fullSize = androidx.compose.ui.geometry.Size(width, height)
    private val reach = maxOf(minOf(width, height), width * 0.35f).coerceAtLeast(1f)
    private val pool = Brush.radialGradient(
        colors = listOf(white.copy(alpha = (if (dark) 0.04f else 0.05f) * s), Color.Transparent),
        center = Offset(reach * 0.35f, reach * 0.25f),
        radius = reach * 0.9f
    )
    private val edge = Brush.linearGradient(
        colors = listOf(white.copy(alpha = 0.05f * s), Color.Transparent, white.copy(alpha = 0.03f * s)),
        start = Offset.Zero,
        end = Offset(width, height)
    )
    private val shade = Brush.verticalGradient(
        colors = listOf(ink.copy(alpha = 0.06f * s), ink.copy(alpha = 0.20f * s)),
        startY = 0f,
        endY = height
    )
    private val rim = Brush.linearGradient(
        colors = listOf(
            white.copy(alpha = (if (dark) 0.28f else 0.75f) * s),
            white.copy(alpha = 0.05f * s),
            Color.Transparent,
            white.copy(alpha = (if (dark) 0.14f else 0.55f) * s),
        ),
        start = Offset.Zero,
        end = Offset(width, height)
    )
    private val edgeStroke = Stroke(width = 5f * density)
    private val shadeStroke = Stroke(width = 1.1f * density)
    private val rimStroke = Stroke(width = 0.8f * density)

    fun draw(scope: DrawScope) = with(scope) {
        clipPath(path) {
            drawRect(brush = pool, topLeft = Offset.Zero, size = fullSize)
            drawOutline(outline = outline, brush = edge, style = edgeStroke)
        }
        if (!dark) drawOutline(outline = outline, brush = shade, style = shadeStroke)
        drawOutline(outline = outline, brush = rim, style = rimStroke)
    }
}

private fun androidx.compose.ui.graphics.Path.addOutline(outline: Outline) {
    when (outline) {
        is Outline.Rectangle -> addRect(outline.rect)
        is Outline.Rounded -> addRoundRect(outline.roundRect)
        is Outline.Generic -> addPath(outline.path)
    }
}

/**
 * Glass finish for a surface that already has its own (translucent) fill.
 * Does nothing outside an area wearing glass, so it can stay on a component
 * permanently.
 */
@Composable
fun Modifier.liquidGlass(
    shape: Shape,
    strength: Float = 1f,
    // For a surface that slides inside its own bounds (the floating nav bar
    // hiding on scroll): the glass is drawn from this modifier's fixed box, so
    // without this it stays behind as an empty shell while the bar leaves.
    offsetY: (() -> Float)? = null,
    // The content behind this surface. With one (Android 13+) the surface is
    // real glass: the page behind is blurred and refracted at the edges, like
    // the Convx glass. Without one it keeps the static finish.
    backdrop: Backdrop? = null,
    // Draw the glass even when the app-wide glass switch is off: a surface
    // whose own setting asks for glass (the mini player's background).
    force: Boolean = false,
    // See-through tinted glass: the page stays sharp behind it, bent at the
    // edges, under a light theme-coloured tint. No frosting.
    clear: Boolean = false,
    // Whose sliders shape this glass.
    look: GlassLook = LiquidUi.app,
): Modifier {
    if (!force) return this
    val base = this
    val dark = MaterialTheme.colorScheme.onBackground.luminance() > 0.5f
    if (backdrop != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val baseTint = if (dark) Color(0xFF1C1C22) else Color(0xFFFAFAFA)
        val tint = if (clear) lerp(baseTint, MaterialTheme.colorScheme.primary, 0.25f) else baseTint
        val withLens = shape is CornerBasedShape
        // Thin bars stay clear with a deep lens; large panels get more blur and tint.
        fun depth(minPx: Float, density: Float) = ((minPx / density - 56f) / 144f).coerceIn(0f, 1f)
        // Driven by the same Liquid UI sliders (Blur, Smoothness, Opacity,
        // Colour, Brightness, Shine, Shadow) as the top bar and Home button,
        // so a component that forces glass on (the mini players' own "Glass"
        // style) is just as controllable, and the live preview shown under
        // those sliders matches what actually gets drawn here.
        val glass = base.drawBackdrop(
            backdrop = backdrop,
            shape = { shape },
            effects = {
                val d = depth(size.minDimension, density)
                colorControls(
                    brightness = (look.brightness - 0.5f) * 0.4f,
                    saturation = 1f + look.saturation
                )
                if (!clear) blur((3.5f + 6.5f * d + look.blur * 16f).dp.toPx())
                if (withLens && d < 0.5f) {
                    val s = look.smoothness
                    val height = (size.minDimension / density * 0.42f)
                        .coerceAtMost(14f + 16f * s + 8f * d)
                    lens(
                        refractionHeight = height.dp.toPx(),
                        refractionAmount = (height * (2.2f - 0.5f * d - 0.5f * s)).dp.toPx(),
                        depthEffect = true,
                        chromaticAberration = false,
                    )
                }
            },
            highlight = { Highlight(width = 0.75f.dp, alpha = look.shine) },
            shadow = { Shadow(radius = 8.dp, color = Color.Black.copy(alpha = look.shadow * 0.5f)) },
            onDrawSurface = {
                val alpha = if (clear) 0.24f else
                    (0.42f + 0.18f * depth(size.minDimension, density)) * (0.4f + look.opacity)
                drawRect(tint.copy(alpha = alpha.coerceIn(0f, 1f)))
            },
        )
        if (dark) return glass
        // Light page: a bright pane on a bright page is invisible, so give it a
        // thin cool edge that fades toward the bottom.
        return glass.drawWithCache {
            val outline = shape.createOutline(size, LayoutDirection.Ltr, this)
            onDrawWithContent {
                drawContent()
                drawOutline(
                    outline = outline,
                    brush = Brush.verticalGradient(
                        listOf(Color(0xFF3B4A44).copy(alpha = 0.06f), Color(0xFF3B4A44).copy(alpha = 0.20f))
                    ),
                    style = Stroke(width = 1.1f * density)
                )
            }
        }
    }
    return base.drawWithCache {
        val outline = shape.createOutline(size, LayoutDirection.Ltr, this)
        val finish = GlassFinish(outline, dark, strength, size.width, size.height, density)
        onDrawWithContent {
            drawContent()
            val dy = offsetY?.invoke() ?: 0f
            if (dy == 0f) {
                finish.draw(this)
            } else {
                translate(top = dy) { finish.draw(this) }
            }
        }
    }
}


/**
 * Frosted blur of the page behind a surface, with none of the lens or rim of
 * [liquidGlass]. Android 13+ with a [backdrop]; otherwise unchanged (the caller
 * paints a translucent container instead).
 */
@Composable
fun Modifier.frostedBlur(shape: Shape, backdrop: Backdrop?): Modifier {
    if (backdrop == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return this
    val dark = MaterialTheme.colorScheme.onBackground.luminance() > 0.5f
    val tint = if (dark) Color(0xFF1C1C22) else Color(0xFFF4F4F6)
    return this.drawBackdrop(
        backdrop = backdrop,
        shape = { shape },
        effects = {
            colorControls(brightness = -0.03f, saturation = 1.6f)
            blur(10f.dp.toPx())
        },
        onDrawSurface = { drawRect(tint.copy(alpha = 0.42f)) },
    )
}

/**
 * Blur on the glass inside a page that slides over another. False keeps the
 * opaque backing (nothing shows through) and the flat glass finish.
 */
const val GLASS_PAGE_BLUR = false

/**
 * Wraps a page that opens over another one (a route, a child page). Under
 * glass a page is transparent, so whatever sits beneath it - the hub, the list
 * it was opened from - showed through its cards while it slid in. This paints
 * the page's own backdrop first, so it covers what is below, and hands the
 * glass inside it that backdrop to blur and refract.
 */
@Composable
fun GlassPageBacking(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val base = rememberGlassBackdropBase(MaterialTheme.colorScheme.background)
    val backdrop = com.kyant.backdrop.backdrops.rememberLayerBackdrop()
    androidx.compose.foundation.layout.Box(modifier.fillMaxSize()) {
        androidx.compose.foundation.layout.Box(
            Modifier
                .matchParentSize()
                .layerBackdrop(backdrop)
                .drawBehind { base(this) }
        )
        CompositionLocalProvider(
            LocalGlassBackdrop provides if (GLASS_PAGE_BLUR) backdrop else null
        ) {
            content()
        }
    }
}

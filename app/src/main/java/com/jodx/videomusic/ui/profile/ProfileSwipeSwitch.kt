package com.jodx.videomusic.ui.profile

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.jodx.videomusic.data.AccountSwitcher
import com.jodx.videomusic.util.rememberJODXHaptics
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Swipe the profile picture up or down to move to the next or the previous
 * profile, the way the Gmail app's avatar does. Up goes to the next profile in
 * the list, down to the previous one, and the list wraps around. One swipe
 * switches once, however far the finger travels.
 *
 * It sits beside a tap (opens the profile) and a long-press (opens the
 * switcher): a drag only starts once the finger has moved past touch slop
 * vertically, so neither of those is disturbed. With a single profile there is
 * nothing to move to and the picture does not react at all.
 *
 * The picture follows the finger a little and springs back, so the swipe is
 * felt even though the switch itself is instant.
 *
 * Apply it BEFORE the click modifier. The gesture reads the finger on the
 * stationary outer layer; only the picture inside is nudged.
 */
@Composable
fun Modifier.profileSwipeSwitch(): Modifier {
    val context = LocalContext.current
    val switcher = remember(context) { AccountSwitcher(context) }
    val profiles by switcher.profiles.collectAsState()
    val latestProfiles by rememberUpdatedState(profiles)
    val haptics = rememberJODXHaptics()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val thresholdPx = with(density) { 28.dp.toPx() }
    val nudgeMaxPx = with(density) { 12.dp.toPx() }
    val nudge = remember { Animatable(0f) }

    return this
        .pointerInput(switcher) {
            var total = 0f
            var switched = false
            detectVerticalDragGestures(
                onDragStart = {
                    total = 0f
                    switched = false
                },
                onDragEnd = { scope.launch { nudge.animateTo(0f) } },
                onDragCancel = { scope.launch { nudge.animateTo(0f) } },
                onVerticalDrag = { change, dragAmount ->
                    val list = latestProfiles
                    if (list.size < 2) return@detectVerticalDragGestures
                    change.consume()
                    total += dragAmount
                    scope.launch {
                        nudge.snapTo((total * 0.4f).coerceIn(-nudgeMaxPx, nudgeMaxPx))
                    }
                    if (!switched && abs(total) >= thresholdPx) {
                        switched = true
                        val activeId = switcher.active().id
                        val at = list.indexOfFirst { it.id == activeId }.coerceAtLeast(0)
                        // Up (negative) = next, down = previous.
                        val step = if (total < 0f) 1 else -1
                        val target = list[(at + step + list.size) % list.size]
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        switcher.switchTo(target.id)
                    }
                }
            )
        }
        .graphicsLayer { translationY = nudge.value }
}

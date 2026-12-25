package com.jodx.videomusic.listentogether

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

/** A heads-up banner for a new chat message. Swipe any way to dismiss; it also hides after 5 seconds. */
@Composable
internal fun ChatBanner(message: ChatMessage, onOpen: () -> Unit, onDismiss: () -> Unit) {
    val top = with(LocalDensity.current) { WindowInsets.statusBars.getTop(this) + 8.dp.roundToPx() }
    var dx by remember(message.id) { mutableFloatStateOf(0f) }
    var dy by remember(message.id) { mutableFloatStateOf(0f) }
    var shown by remember(message.id) { mutableStateOf(false) }
    LaunchedEffect(message.id) {
        shown = true
        delay(5_000)
        shown = false
        delay(250)
        onDismiss()
    }
    val preview = when {
        message.text.isNotEmpty() -> message.text
        message.voice != null -> "Voice message"
        message.images.isNotEmpty() -> if (message.images.size == 1) "Photo" else "${message.images.size} photos"
        message.song != null -> "Suggested ${message.song.title}"
        else -> "New message"
    }
    Popup(
        alignment = Alignment.TopCenter,
        offset = IntOffset(0, top),
        properties = PopupProperties(focusable = false),
    ) {
        AnimatedVisibility(shown, enter = slideInVertically { -it } + fadeIn(), exit = slideOutVertically { -it } + fadeOut()) {
            Surface(
                Modifier.padding(horizontal = 12.dp).fillMaxWidth()
                    .offset { IntOffset(dx.roundToInt(), dy.roundToInt()) }
                    .pointerInput(message.id) {
                        detectDragGestures(
                            onDragEnd = {
                                if (abs(dx) > 160f || dy < -60f) onDismiss() else { dx = 0f; dy = 0f }
                            },
                            onDragCancel = { dx = 0f; dy = 0f },
                        ) { change, drag ->
                            change.consume()
                            dx += drag.x
                            dy = (dy + drag.y).coerceAtMost(0f)
                        }
                    }
                    .clickable(onClick = onOpen),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                shadowElevation = 8.dp,
            ) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(message.name, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text(preview, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

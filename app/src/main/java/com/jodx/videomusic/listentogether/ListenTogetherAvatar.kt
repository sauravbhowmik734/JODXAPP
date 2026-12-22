package com.jodx.videomusic.listentogether

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ThumbnailUtils
import android.net.Uri
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val MAX_AVATAR_CHARS = 8_000
private const val EMOJI = "emoji:"
private const val PHOTO = "data:"

/** The picture this person chose for Listen Together: an emoji, a tiny photo, or "" for none. */
internal object MyAvatar {
    private val _state = MutableStateFlow("")
    val state = _state.asStateFlow()

    private fun prefs(context: Context) = context.getSharedPreferences("lt_chat_look", Context.MODE_PRIVATE)

    fun load(context: Context) {
        _state.value = prefs(context).getString("avatar", "").orEmpty()
    }

    fun set(context: Context, value: String) {
        prefs(context).edit().putString("avatar", value).apply()
        _state.value = value
        ListenTogetherChat.shareAvatar()
    }
}

/** Draws a chosen emoji or photo over the initial; anything else draws nothing. */
@Composable
internal fun ChosenAvatar(picture: String, size: Int) {
    if (picture.length > MAX_AVATAR_CHARS) return
    val shape = Modifier.size(size.dp).clip(CircleShape)
    if (picture.startsWith(EMOJI)) {
        Box(shape.background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
            Text(picture.removePrefix(EMOJI).take(8), fontSize = (size / 1.8).sp)
        }
    } else if (picture.startsWith(PHOTO)) {
        val image = remember(picture) {
            runCatching {
                val bytes = Base64.decode(picture.removePrefix(PHOTO), Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }.getOrNull()
        }
        image?.let { Image(it, "Profile photo", shape, contentScale = ContentScale.Crop) }
    }
}

/** A square 96 px copy of the photo, small enough to travel with every message. */
private suspend fun smallPhoto(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
    runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val options = BitmapFactory.Options().apply {
            inSampleSize = max(1, minOf(bounds.outWidth, bounds.outHeight) / 192)
        }
        val source = context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, options)!! }
        val square = ThumbnailUtils.extractThumbnail(source, 96, 96)
        val out = ByteArrayOutputStream().also { square.compress(Bitmap.CompressFormat.JPEG, 70, it) }
        (PHOTO + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)).takeIf { it.length <= MAX_AVATAR_CHARS }
    }.getOrNull()
}

private val Faces = listOf("😀", "😎", "🥳", "😇", "🤠", "👻", "🐼", "🦊", "🐯", "🐸", "🦁", "🐵", "🎧", "🎸", "🔥", "⭐")

@Composable
internal fun AvatarPicker(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val photo = smallPhoto(context, uri)
            if (photo != null) MyAvatar.set(context, photo)
            else Toast.makeText(context, "Could not use this photo", Toast.LENGTH_SHORT).show()
            onDismiss()
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Profile photo") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                Faces.chunked(4).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        row.forEach { face ->
                            Text(face, Modifier.clickable { MyAvatar.set(context, EMOJI + face); onDismiss() }.padding(8.dp), fontSize = 32.sp)
                        }
                    }
                }
                OutlinedButton(
                    { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    Modifier.fillMaxWidth(),
                ) { Text("Choose from gallery") }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Close") } },
        dismissButton = { TextButton({ MyAvatar.set(context, ""); onDismiss() }) { Text("Remove") } },
    )
}

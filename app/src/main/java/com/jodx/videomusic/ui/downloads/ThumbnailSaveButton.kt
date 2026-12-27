package com.jodx.videomusic.ui.downloads

import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.jodx.videomusic.data.DeviceSave
import com.jodx.videomusic.data.SaveCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** Saves just the picture, trying [urls] from the sharpest down. */
@Composable
internal fun ThumbnailSaveButton(urls: List<String>, title: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    Button(
        enabled = !busy,
        modifier = Modifier.fillMaxWidth().height(56.dp),
        onClick = {
            busy = true
            scope.launch {
                val saved = withContext(Dispatchers.IO) {
                    val client = OkHttpClient()
                    val bytes = urls.firstNotNullOfOrNull { url ->
                        runCatching {
                            client.newCall(Request.Builder().url(url).build()).execute().use {
                                if (it.isSuccessful) it.body?.bytes() else null
                            }
                        }.getOrNull()
                    }
                    val name = title.replace(Regex("""[\\/:*?"<>|]"""), "").take(80).trim() + " thumbnail.jpg"
                    bytes != null &&
                        DeviceSave.saveImage(context, SaveCategory.THUMBNAIL, name, bytes, "JODX/Thumbnails")
                }
                Toast.makeText(
                    context,
                    if (saved) "Thumbnail saved" else "Could not save the thumbnail",
                    Toast.LENGTH_SHORT
                ).show()
                busy = false
            }
        }
    ) {
        Text(if (busy) "Saving..." else "Save thumbnail")
    }
}

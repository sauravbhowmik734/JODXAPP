package com.jodx.videomusic.ui.settings

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.jodx.videomusic.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

private val downloadClient = OkHttpClient.Builder()
    .connectTimeout(20, TimeUnit.SECONDS)
    .readTimeout(60, TimeUnit.SECONDS)
    .build()

/** Downloads into the cache; the file is only returned once it is complete and valid. */
private suspend fun downloadApk(context: Context, url: String, onProgress: (Float) -> Unit): File =
    withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val part = File(dir, "JODX.apk.part")
        val apk = File(dir, "JODX.apk")
        apk.delete()
        val request = Request.Builder().url(url).header("User-Agent", "JODX-Android").build()
        downloadClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Server error ${response.code}")
            val body = response.body ?: throw IOException("Empty download")
            val total = body.contentLength()
            var done = 0L
            body.byteStream().use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        if (total > 0) onProgress(done.toFloat() / total)
                    }
                }
            }
            if (total > 0 && done != total) throw IOException("Download was cut off")
        }
        if (!part.renameTo(apk)) throw IOException("Could not save the file")
        val info = context.packageManager.getPackageArchiveInfo(apk.path, 0)
            ?: throw IOException("The file is not a valid APK")
        if (info.packageName != context.packageName) throw IOException("This APK is a different app")
        @Suppress("DEPRECATION")
        if (info.versionCode < BuildConfig.VERSION_CODE) throw IOException("This APK is older than the installed app")
        // Android refuses an update signed with another key; say so here
        // instead of leaving the installer's bare "App not installed".
        val mine = signers(context, context.packageName, null)
        val theirs = signers(context, null, apk.path)
        if (mine.isNotEmpty() && theirs.isNotEmpty() && mine != theirs) {
            throw IOException(
                "This APK is signed with a different key, so Android cannot install it over this app. " +
                    "Build it with keystore/jodx.keystore. If this installed app has the wrong key, " +
                    "back up, uninstall it once and install the new APK."
            )
        }
        apk
    }

/** Signing certificates of the installed app or of an APK file; empty if unreadable. */
@Suppress("DEPRECATION")
private fun signers(context: Context, installed: String?, path: String?): Set<String> = runCatching {
    val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        PackageManager.GET_SIGNING_CERTIFICATES
    } else {
        PackageManager.GET_SIGNATURES
    }
    val pm = context.packageManager
    val info = if (installed != null) pm.getPackageInfo(installed, flags) else pm.getPackageArchiveInfo(path!!, flags)
    val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        info?.signingInfo?.apkContentsSigners
    } else {
        info?.signatures
    }
    signatures?.map { it.toCharsString() }?.toSet().orEmpty()
}.getOrDefault(emptySet())

/** Opens Android's installer, or first the "allow installs" switch. */
private fun install(context: Context, apk: File): String? = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        "Turn on \"Allow from this source\", come back and tap Install."
    } else {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        null
    }
}.getOrElse { "Could not open the installer: ${it.message}" }

/** In-app download with progress, then install. */
@Composable
internal fun ApkUpdateDialog(url: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var attempt by remember { mutableIntStateOf(0) }
    var progress by remember { mutableFloatStateOf(0f) }
    var file by remember { mutableStateOf<File?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(url, attempt) {
        error = null
        file = null
        progress = 0f
        try {
            val apk = downloadApk(context, url) { progress = it }
            file = apk
            note = install(context, apk)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "Download failed"
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text(if (error != null) "Update failed" else if (file != null) "Ready to install" else "Downloading update") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when {
                    error != null -> Text(error!!)
                    file != null -> Text(
                        note ?: "If Android says \"App not installed\", the APK was signed with a different key."
                    )
                    else -> {
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                        Text("${(progress * 100).toInt()}%")
                    }
                }
            }
        },
        confirmButton = {
            val apk = file
            if (error != null) {
                TextButton(onClick = { attempt++ }) { Text("Retry") }
            } else if (apk != null) {
                TextButton(onClick = { note = install(context, apk) }) { Text("Install") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(if (file == null) "Cancel" else "Close") } },
    )
}

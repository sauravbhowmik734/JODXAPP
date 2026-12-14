package com.jodx.videomusic.ui.upload

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.FlipCameraAndroid
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.jodx.videomusic.ui.theme.liquidGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/*
 * The camera half of Create: the Short recorder, the Live setup screen and the
 * preview a fresh recording lands on.
 *
 * What is real here and what is not, so nobody has to rediscover it:
 *  - Recording is CameraX VideoCapture into cache/create/, handed on as a
 *    FileProvider content URI (StudioUploader needs a content URI to read the
 *    size). One continuous clip per Short; there is no multi-segment undo yet.
 *  - Live does NOT stream from JODX. Streaming needs an RTMP(S) encoder and
 *    the Live Streaming API's OAuth, neither of which this app has. Next hands
 *    over to YouTube's own Mobile Live screen through the documented
 *    CREATE_LIVE_STREAM intent.
 *  - Add sound, speed, effects, filters, text and stickers are not here: they
 *    need a Transformer pipeline to burn into the file, and a control that
 *    does nothing is worse than a missing one.
 */

private val CameraScrim = Color(0x66000000)
private const val AUTHORITY_SUFFIX = ".fileprovider"
private const val MIN_CLIP_MS = 1_000L

/** One permission question and its answer, so the camera and Live screens share the plumbing. */
private class PermissionGate(val granted: Boolean, val request: () -> Unit)

@Composable
private fun rememberPermissionGate(permissions: Array<String>, required: String): PermissionGate {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, required) == PackageManager.PERMISSION_GRANTED)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = ContextCompat.checkSelfPermission(context, required) == PackageManager.PERMISSION_GRANTED
    }
    return PermissionGate(granted) { launcher.launch(permissions) }
}

private fun hasAnyCamera(context: Context) =
    context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

/**
 * Hands over to YouTube's own live setup. Returns false when the YouTube app
 * is not there, so the caller can say so instead of doing nothing.
 */
internal fun launchYouTubeLive(context: Context): Boolean {
    val intent = Intent("com.google.android.youtube.intent.action.CREATE_LIVE_STREAM")
        .setPackage("com.google.android.youtube")
        .putExtra(Intent.EXTRA_REFERRER, Uri.parse("android-app://" + context.packageName))
    if (intent.resolveActivity(context.packageManager) == null) return false
    return try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}

/** Live camera feed bound to the lifecycle; [videoCapture] is null when only a preview is wanted. */
@Composable
private fun CameraPreview(
    lens: Int,
    videoCapture: VideoCapture<Recorder>?,
    modifier: Modifier = Modifier,
    onReady: (camera: Camera?, canFlip: Boolean) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    DisposableEffect(lens, videoCapture, lifecycleOwner) {
        var disposed = false
        var provider: ProcessCameraProvider? = null
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            // The effect can be gone before CameraX answers; binding then would leak the camera.
            if (disposed) return@addListener
            try {
                val p = future.get()
                provider = p
                val back = CameraSelector.Builder().requireLensFacing(CameraSelector.LENS_FACING_BACK).build()
                val front = CameraSelector.Builder().requireLensFacing(CameraSelector.LENS_FACING_FRONT).build()
                val canFlip = p.hasCamera(back) && p.hasCamera(front)
                val selector = if (lens == CameraSelector.LENS_FACING_FRONT) front else back
                val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                p.unbindAll()
                val camera = if (videoCapture != null) {
                    p.bindToLifecycle(lifecycleOwner, selector, preview, videoCapture)
                } else {
                    p.bindToLifecycle(lifecycleOwner, selector, preview)
                }
                onReady(camera, canFlip)
            } catch (_: Exception) {
                onReady(null, false)
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose {
            disposed = true
            provider?.unbindAll()
        }
    }
    AndroidView(factory = { previewView }, modifier = modifier)
}

@Composable
private fun PermissionPrompt(text: String, onAllow: () -> Unit) {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text, color = Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(16.dp))
        Button(onClick = onAllow) { Text("Allow access") }
        // After two refusals Android stops showing the dialog; Settings is the only way back.
        TextButton(onClick = {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            )
        }) { Text("Open app settings") }
    }
}

@Composable
private fun RailButton(icon: ImageVector, description: String, label: String? = null, active: Boolean = false, onClick: () -> Unit) {
    Column(
        Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = description, tint = if (active) Color(0xFFFFD54F) else Color.White, modifier = Modifier.size(28.dp))
        if (label != null) Text(label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun CameraRail(modifier: Modifier, content: @Composable () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(28.dp)).background(CameraScrim).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) { content() }
}

@Composable
private fun CloseButton(modifier: Modifier, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = modifier.clip(CircleShape).background(CameraScrim)) {
        Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White)
    }
}

/** A short-lived message over the camera, for the things that went wrong or just finished. */
@Composable
private fun Notice(text: String?, modifier: Modifier = Modifier, onGone: () -> Unit) {
    if (text == null) return
    LaunchedEffect(text) {
        delay(2500)
        onGone()
    }
    Text(
        text,
        color = Color.White,
        style = MaterialTheme.typography.bodyMedium,
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0xCC202020))
            .padding(horizontal = 16.dp, vertical = 10.dp),
    )
}

@Composable
private fun RecordButton(recording: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(84.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .border(5.dp, Color.White, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(if (recording) 30.dp else 62.dp)
                .clip(if (recording) RoundedCornerShape(8.dp) else CircleShape)
                .background(if (recording) Color(0xFFFF3B30) else Color.White)
        )
    }
}

/**
 * The Short recorder: tap the button to start and again to stop, like YouTube's.
 * Reports the finished clip through [onRecorded] as a content URI plus its length.
 */
@SuppressLint("MissingPermission")
@Composable
internal fun ShortCameraScreen(
    onClose: () -> Unit,
    onOpenGallery: () -> Unit,
    onRecordingChange: (Boolean) -> Unit,
    onRecorded: (uri: Uri, durationMs: Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val gate = rememberPermissionGate(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO), Manifest.permission.CAMERA)
    LaunchedEffect(Unit) { if (!gate.granted) gate.request() }

    var lens by remember { mutableIntStateOf(CameraSelector.LENS_FACING_BACK) }
    var canFlip by remember { mutableStateOf(false) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var torchOn by remember { mutableStateOf(false) }
    var timerSec by remember { mutableIntStateOf(0) }
    var maxMs by remember { mutableLongStateOf(60_000L) }
    var countdown by remember { mutableIntStateOf(0) }
    var isRecording by remember { mutableStateOf(false) }
    var elapsedMs by remember { mutableLongStateOf(0L) }
    var notice by remember { mutableStateOf<String?>(null) }
    var activeRecording by remember { mutableStateOf<Recording?>(null) }
    var discarded by remember { mutableStateOf(false) }

    val recorder = remember {
        Recorder.Builder()
            .setQualitySelector(
                QualitySelector.from(Quality.FHD, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD))
            )
            .build()
    }
    val videoCapture = remember { VideoCapture.withOutput(recorder) }

    LaunchedEffect(isRecording) { onRecordingChange(isRecording) }
    DisposableEffect(Unit) {
        onDispose {
            // Leaving the screen mid-take drops the take; its Finalize must not navigate anywhere.
            discarded = true
            activeRecording?.stop()
        }
    }
    LaunchedEffect(camera, torchOn) { camera?.cameraControl?.enableTorch(torchOn) }

    fun startRecording() {
        val dir = File(context.cacheDir, "create").apply { mkdirs() }
        val file = File(dir, "short_${System.currentTimeMillis()}.mp4")
        val options = FileOutputOptions.Builder(file).setDurationLimitMillis(maxMs).build()
        var pending = recorder.prepareRecording(context, options)
        val micAllowed = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micAllowed) pending = pending.withAudioEnabled()
        elapsedMs = 0L
        isRecording = true
        activeRecording = pending.start(ContextCompat.getMainExecutor(context)) { event ->
            when (event) {
                is VideoRecordEvent.Status ->
                    elapsedMs = event.recordingStats.recordedDurationNanos / 1_000_000L

                is VideoRecordEvent.Finalize -> {
                    isRecording = false
                    activeRecording = null
                    val lengthMs = event.recordingStats.recordedDurationNanos / 1_000_000L
                    // Hitting the length limit is how a full-length take ends, and the file is good.
                    val usable = !event.hasError() ||
                        event.error == VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED ||
                        event.error == VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED
                    when {
                        discarded -> file.delete()
                        !usable || !file.exists() || file.length() == 0L -> {
                            file.delete()
                            notice = "Couldn't save the recording"
                        }
                        lengthMs < MIN_CLIP_MS -> {
                            file.delete()
                            notice = "Hold on a little longer: the clip was too short"
                        }
                        else -> {
                            val uri = FileProvider.getUriForFile(context, context.packageName + AUTHORITY_SUFFIX, file)
                            onRecorded(uri, lengthMs)
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(countdown) {
        if (countdown > 0) {
            delay(1000)
            countdown -= 1
            if (countdown == 0) startRecording()
        }
    }

    Box(modifier.clip(RoundedCornerShape(28.dp)).background(Color.Black)) {
        when {
            !hasAnyCamera(context) -> Text(
                "This device has no camera.",
                color = Color.White,
                modifier = Modifier.align(Alignment.Center).padding(32.dp),
            )

            !gate.granted -> PermissionPrompt("Allow camera access to record a Short.", gate.request)

            else -> {
                CameraPreview(lens, videoCapture, Modifier.fillMaxSize()) { cam, flip ->
                    camera = cam
                    canFlip = flip
                    if (cam == null) notice = "The camera isn't available right now"
                }

                // Progress of the take against the chosen length.
                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(CircleShape)
                        .background(Color(0x55FFFFFF))
                ) {
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .fillMaxWidth((elapsedMs.toFloat() / maxMs).coerceIn(0f, 1f))
                            .background(Color(0xFFFF3B30))
                    )
                }

                if (!isRecording) {
                    CloseButton(Modifier.align(Alignment.TopStart).padding(start = 16.dp, top = 34.dp), onClose)

                    CameraRail(Modifier.align(Alignment.CenterEnd).padding(end = 16.dp)) {
                        if (canFlip) RailButton(Icons.Rounded.FlipCameraAndroid, "Flip camera") {
                            torchOn = false
                            lens = if (lens == CameraSelector.LENS_FACING_BACK) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
                        }
                        RailButton(Icons.Rounded.Timer, "Timer", if (timerSec == 0) null else "${timerSec}s", active = timerSec > 0) {
                            timerSec = when (timerSec) { 0 -> 3; 3 -> 10; else -> 0 }
                        }
                        Text(
                            when (maxMs) { 15_000L -> "15s"; 60_000L -> "60s"; else -> "3m" },
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable { maxMs = when (maxMs) { 15_000L -> 60_000L; 60_000L -> 180_000L; else -> 15_000L } }
                                .padding(horizontal = 10.dp, vertical = 12.dp)
                        )
                        if (camera?.cameraInfo?.hasFlashUnit() == true) {
                            RailButton(
                                if (torchOn) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff,
                                "Flash", active = torchOn,
                            ) { torchOn = !torchOn }
                        }
                    }

                    // Gallery: the Short picker, same as the "Add" tile on YouTube's camera.
                    Column(
                        Modifier.align(Alignment.BottomStart).padding(start = 20.dp, bottom = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier
                                .size(60.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .border(2.dp, Color.White, RoundedCornerShape(14.dp))
                                .background(CameraScrim)
                                .clickable(onClick = onOpenGallery),
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Rounded.PhotoLibrary, contentDescription = "Add from gallery", tint = Color.White) }
                        Text("Add", color = Color.White, style = MaterialTheme.typography.labelLarge)
                    }
                }

                if (countdown > 0) Text(
                    countdown.toString(),
                    color = Color.White,
                    fontSize = 120.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.Center),
                )

                Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp)) {
                    RecordButton(recording = isRecording) {
                        when {
                            isRecording -> activeRecording?.stop()
                            countdown > 0 -> countdown = 0
                            timerSec > 0 -> countdown = timerSec
                            else -> startRecording()
                        }
                    }
                }
            }
        }
        Notice(notice, Modifier.align(Alignment.TopCenter).padding(top = 90.dp)) { notice = null }
    }
}

/**
 * The Live tab. The camera is real (front camera, flip), but going live is
 * YouTube's: see the file comment for why.
 */
@Composable
internal fun LiveScreen(
    channelName: String,
    avatarUrl: String?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val gate = rememberPermissionGate(arrayOf(Manifest.permission.CAMERA), Manifest.permission.CAMERA)
    LaunchedEffect(Unit) { if (!gate.granted) gate.request() }

    var lens by remember { mutableIntStateOf(CameraSelector.LENS_FACING_FRONT) }
    var canFlip by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }

    Box(modifier.clip(RoundedCornerShape(28.dp)).background(Color.Black)) {
        when {
            !hasAnyCamera(context) -> Text(
                "This device has no camera.",
                color = Color.White,
                modifier = Modifier.align(Alignment.Center).padding(32.dp),
            )

            !gate.granted -> PermissionPrompt("Allow camera access to set up a live stream.", gate.request)

            else -> {
                CameraPreview(lens, null, Modifier.fillMaxSize()) { cam, flip ->
                    canFlip = flip
                    if (cam == null) notice = "The camera isn't available right now"
                }
                CloseButton(Modifier.align(Alignment.TopStart).padding(start = 16.dp, top = 16.dp), onClose)
                if (canFlip) CameraRail(Modifier.align(Alignment.CenterEnd).padding(end = 16.dp)) {
                    RailButton(Icons.Rounded.FlipCameraAndroid, "Flip camera", "Flip") {
                        lens = if (lens == CameraSelector.LENS_FACING_FRONT) CameraSelector.LENS_FACING_BACK else CameraSelector.LENS_FACING_FRONT
                    }
                }
                Column(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Color(0x44000000))
                        .padding(16.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(
                            model = avatarUrl, contentDescription = null,
                            modifier = Modifier.size(52.dp).clip(CircleShape).background(Color(0x55FFFFFF)),
                        )
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(
                                "${channelName.ifBlank { "Your channel" }} is going live",
                                color = Color.White, style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                "Title, audience and schedule are set in YouTube",
                                color = Color(0xFFDDDDDD), style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Button(
                        onClick = {
                            if (!launchYouTubeLive(context)) notice = "Install the YouTube app to go live"
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF2F2F2), contentColor = Color.Black),
                        modifier = Modifier.fillMaxWidth().height(56.dp),
                    ) { Text("Next", style = MaterialTheme.typography.titleMedium) }
                }
            }
        }
        Notice(notice, Modifier.align(Alignment.TopCenter).padding(top = 90.dp)) { notice = null }
    }
}

/**
 * Plays a fresh recording on loop before it goes to Add details, with the two
 * things that work on it today: mute the preview and save a copy to the device.
 */
@Composable
internal fun ClipPreviewPage(uri: Uri, onBack: () -> Unit, onNext: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var muted by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }

    val player = remember(uri) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(uri))
            repeatMode = Player.REPEAT_MODE_ONE
            prepare()
            playWhenReady = true
        }
    }
    LaunchedEffect(muted) { player.volume = if (muted) 0f else 1f }
    DisposableEffect(player, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> player.pause()
                Lifecycle.Event.ON_RESUME -> player.play()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            player.release()
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx -> PlayerView(ctx).also { view -> view.player = player; view.useController = false } },
            modifier = Modifier.fillMaxSize().statusBarsPadding().padding(bottom = 96.dp),
        )
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.clip(CircleShape).background(CameraScrim)) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = Color.White)
            }
            Spacer(Modifier.weight(1f))
            IconButton(
                onClick = {
                    scope.launch {
                        val saved = withContext(Dispatchers.IO) { saveClipToGallery(context, uri) }
                        notice = if (saved) "Saved to your gallery" else "Couldn't save to the device"
                    }
                },
                modifier = Modifier.clip(CircleShape).background(CameraScrim),
            ) { Icon(Icons.Rounded.Download, "Save to device", tint = Color.White) }
            Spacer(Modifier.width(10.dp))
            IconButton(onClick = { muted = !muted }, modifier = Modifier.clip(CircleShape).background(CameraScrim)) {
                Icon(if (muted) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp, if (muted) "Unmute" else "Mute", tint = Color.White)
            }
        }
        Button(
            onClick = onNext,
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF2F2F2), contentColor = Color.Black),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(16.dp)
                .height(56.dp)
                .liquidGlass(RoundedCornerShape(50), 0.8f),
        ) {
            Text("Next", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.width(8.dp))
            Icon(Icons.Rounded.ArrowForward, contentDescription = null)
        }
        Notice(notice, Modifier.align(Alignment.BottomCenter).padding(bottom = 110.dp)) { notice = null }
    }
}

/** Copies a clip into Movies/JODX so it shows up in the gallery. Blocking: call off the main thread. */
private fun saveClipToGallery(context: Context, source: Uri): Boolean = try {
    val resolver = context.contentResolver
    val name = "JODX_${System.currentTimeMillis()}.mp4"
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/JODX")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val dest = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
        if (dest == null) {
            false
        } else {
            val copied = resolver.openInputStream(source)?.use { input ->
                resolver.openOutputStream(dest)?.use { out -> input.copyTo(out) } != null
            } ?: false
            if (copied) {
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(dest, values, null, null)
            } else {
                resolver.delete(dest, null, null)
            }
            copied
        }
    } else {
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "JODX").apply { mkdirs() }
        val out = File(dir, name)
        val copied = resolver.openInputStream(source)?.use { input ->
            out.outputStream().use { input.copyTo(it) }
            true
        } ?: false
        if (copied) MediaScannerConnection.scanFile(context, arrayOf(out.path), arrayOf("video/mp4"), null)
        copied
    }
} catch (_: Exception) {
    false
}

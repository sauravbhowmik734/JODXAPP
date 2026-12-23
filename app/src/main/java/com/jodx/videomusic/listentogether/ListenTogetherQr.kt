package com.jodx.videomusic.listentogether

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.runtime.rememberCoroutineScope
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import java.util.concurrent.Executors

private val Invite = Regex("jodx://lt/([A-Za-z0-9]{8})")

/** Black on white whatever the theme, so every camera can read it. */
private fun qrBitmap(text: String): Bitmap {
    val size = 512
    val bits = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 2))
    val pixels = IntArray(size * size) {
        if (bits.get(it % size, it / size)) android.graphics.Color.BLACK else android.graphics.Color.WHITE
    }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}

@Composable
internal fun QrShowButton(code: String) {
    var open by remember { mutableStateOf(false) }
    IconButton({ open = true }) { Icon(Icons.Rounded.QrCode2, "Show QR code") }
    if (!open) return
    val image = remember(code) { qrBitmap("jodx://lt/$code").asImageBitmap() }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("Scan to join") },
        text = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Image(image, "Room QR code", Modifier.fillMaxWidth().aspectRatio(1f), filterQuality = FilterQuality.None)
                Spacer(Modifier.height(8.dp))
                Text("Room code: $code")
            }
        },
        confirmButton = { TextButton({ open = false }) { Text("Close") } },
    )
}

/** Opens the camera, reads a room QR code and joins that room. */
@Composable
internal fun QrScanButton(currentRoom: String?, cfg: LtSettings, wide: Boolean = false) {
    val context = LocalContext.current
    var scanning by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<String?>(null) }
    var camera by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // Without the camera the dialog still opens, for reading a QR code from a photo.
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        camera = ok
        scanning = true
    }
    fun open() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            camera = true
            scanning = true
        } else permission.launch(Manifest.permission.CAMERA)
    }
    fun join(code: String) = ListenTogether.join(cfg.server, code, cfg.username)

    if (wide) OutlinedButton({ open() }, Modifier.fillMaxWidth().height(52.dp), enabled = cfg.enabled) {
        Icon(Icons.Rounded.PhotoCamera, null)
        Spacer(Modifier.width(8.dp))
        Text("Scan QR code")
    } else IconButton({ open() }) { Icon(Icons.Rounded.PhotoCamera, "Scan QR code") }

    fun handle(code: String) {
        scanning = false
        if (currentRoom == null) join(code) else if (currentRoom != code) found = code
        else Toast.makeText(context, "You are already in this room", Toast.LENGTH_SHORT).show()
    }
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val code = readQrPhoto(context, uri)
            if (code != null) handle(code)
            else Toast.makeText(context, "No room QR code in this photo", Toast.LENGTH_SHORT).show()
        }
    }

    if (scanning) AlertDialog(
        onDismissRequest = { scanning = false },
        title = { Text("Scan the room's QR code") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                if (camera) QrCamera { handle(it) }
                else Text("Camera is off. You can still upload a photo of the QR code.")
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    { photo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    Modifier.fillMaxWidth(),
                ) { Text("Upload photo") }
            }
        },
        confirmButton = { TextButton({ scanning = false }) { Text("Cancel") } },
    )
    found?.let { code ->
        AlertDialog(
            onDismissRequest = { found = null },
            title = { Text("Join room $code?") },
            text = { Text("You will leave your current room.") },
            confirmButton = { TextButton({ found = null; ListenTogether.leave(); join(code) }) { Text("Join") } },
            dismissButton = { TextButton({ found = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun QrCamera(onCode: (String) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val result by rememberUpdatedState(onCode)
    val view = remember { PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    DisposableEffect(owner) {
        val executor = Executors.newSingleThreadExecutor()
        val main = ContextCompat.getMainExecutor(context)
        val future = ProcessCameraProvider.getInstance(context)
        val preview = Preview.Builder().build()
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
        var done = false
        var closed = false
        analysis.setAnalyzer(executor) { frame ->
            val code = readQr(frame)?.let { Invite.find(it)?.groupValues?.get(1)?.uppercase() }
            if (code != null) main.execute {
                if (!done && !closed) { done = true; result(code) }
            }
        }
        future.addListener({
            if (!closed) runCatching {
                preview.setSurfaceProvider(view.surfaceProvider)
                future.get().bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            }.onFailure { Toast.makeText(context, "Could not open the camera", Toast.LENGTH_SHORT).show() }
        }, main)
        onDispose {
            closed = true
            analysis.clearAnalyzer()
            runCatching { future.get().unbind(preview, analysis) }
            executor.shutdown()
        }
    }
    AndroidView({ view }, Modifier.fillMaxWidth().aspectRatio(1f))
}

/** The brightness plane of a camera frame is all a QR code needs. */
private fun readQr(frame: ImageProxy): String? = frame.use {
    val plane = it.planes[0]
    val data = ByteArray(plane.buffer.remaining()).also { bytes -> plane.buffer.get(bytes) }
    val source = PlanarYUVLuminanceSource(data, plane.rowStride, it.height, 0, 0, it.width, it.height, false)
    runCatching { MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(source))).text }.getOrNull()
}

/** Reads the room code from a saved picture or screenshot of the QR code. */
private suspend fun readQrPhoto(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
    runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val options = BitmapFactory.Options().apply {
            inSampleSize = max(1, max(bounds.outWidth, bounds.outHeight) / 1200)
        }
        val image = context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, options)!! }
        val pixels = IntArray(image.width * image.height)
        image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
        val source = RGBLuminanceSource(image.width, image.height, pixels)
        val text = MultiFormatReader()
            .decode(BinaryBitmap(HybridBinarizer(source)), mapOf(DecodeHintType.TRY_HARDER to true)).text
        Invite.find(text)?.groupValues?.get(1)?.uppercase()
    }.getOrNull()
}

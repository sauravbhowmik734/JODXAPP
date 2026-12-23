package com.jodx.videomusic.cast

import android.content.Context
import android.net.wifi.WifiManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.net.URL
import javax.xml.parsers.DocumentBuilderFactory

/** A DLNA / UPnP renderer found on the Wi-Fi: smart TVs, Roku, Xbox, Windows / VLC players, speakers. */
data class DlnaDevice(
    val id: String,
    val name: String,
    val controlUrl: String,
    val serviceType: String,
)

/**
 * DLNA / UPnP casting with no Google services: finds media renderers with SSDP
 * and drives them with AVTransport SOAP calls. This reaches the TVs Google Cast
 * does not (Samsung, LG, Sony, Philips, Panasonic, Roku, Fire TV with a DLNA
 * app, Xbox) and computers running a DLNA renderer.
 */
object DlnaManager {
    var devices by mutableStateOf<List<DlnaDevice>>(emptyList())
        private set
    var connected by mutableStateOf<DlnaDevice?>(null)
        private set
    var playing by mutableStateOf(false)
        private set
    var scanning by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)

    /** Called when casting ends, with the position the device had reached. */
    var onEnded: ((Long) -> Unit)? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var scanJob: Job? = null
    private val found = LinkedHashMap<String, DlnaDevice>()
    private val seenLocations = HashSet<String>()

    // ---- Discovery --------------------------------------------------------

    fun startScan(context: Context) {
        scanJob?.cancel()
        seenLocations.clear()
        scanning = true
        val app = context.applicationContext
        scanJob = scope.launch {
            val wifi = app.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val lock = try {
                wifi?.createMulticastLock("jodx-dlna")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            } catch (e: Exception) { null }
            var socket: DatagramSocket? = null
            try {
                val sock = DatagramSocket(null as java.net.SocketAddress?).apply {
                    reuseAddress = true
                    soTimeout = 700
                    bind(InetSocketAddress(0))
                }
                socket = sock
                val group = InetAddress.getByName("239.255.255.250")
                val targets = listOf(
                    "urn:schemas-upnp-org:device:MediaRenderer:1",
                    "urn:schemas-upnp-org:service:AVTransport:1",
                )
                val buffer = ByteArray(4096)
                repeat(3) {
                    for (st in targets) {
                        val msg = "M-SEARCH * HTTP/1.1\r\n" +
                            "HOST: 239.255.255.250:1900\r\n" +
                            "MAN: \"ssdp:discover\"\r\n" +
                            "MX: 2\r\n" +
                            "ST: $st\r\n\r\n"
                        val bytes = msg.toByteArray()
                        try {
                            sock.send(DatagramPacket(bytes, bytes.size, group, 1900))
                        } catch (e: Exception) {}
                    }
                    val end = System.currentTimeMillis() + 2600L
                    while (isActive && System.currentTimeMillis() < end) {
                        try {
                            val packet = DatagramPacket(buffer, buffer.size)
                            sock.receive(packet)
                            val text = String(packet.data, 0, packet.length)
                            val location = text.lineSequence()
                                .firstOrNull { it.startsWith("LOCATION:", ignoreCase = true) }
                                ?.substringAfter(":")?.trim()
                            if (location != null && seenLocations.add(location)) {
                                launch { describe(location) }
                            }
                        } catch (e: SocketTimeoutException) {
                        } catch (e: Exception) {
                            break
                        }
                    }
                }
                delay(1500L)
            } catch (e: Exception) {
            } finally {
                try { socket?.close() } catch (e: Exception) {}
                try { lock?.release() } catch (e: Exception) {}
                scanning = false
            }
        }
    }

    fun stopScan() {
        scanJob?.cancel()
        scanning = false
    }

    private fun describe(location: String) {
        try {
            val c = URL(location).openConnection() as HttpURLConnection
            c.connectTimeout = 3000
            c.readTimeout = 4000
            val xml = try { c.inputStream.use { it.readBytes() } } finally { c.disconnect() }
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(xml.inputStream())
            val name = doc.getElementsByTagName("friendlyName").item(0)?.textContent?.trim()
                ?: return
            val services = doc.getElementsByTagName("service")
            for (i in 0 until services.length) {
                val el = services.item(i) as? org.w3c.dom.Element ?: continue
                val type = el.getElementsByTagName("serviceType").item(0)?.textContent?.trim() ?: continue
                if (!type.contains("AVTransport", ignoreCase = true)) continue
                val control = el.getElementsByTagName("controlURL").item(0)?.textContent?.trim() ?: continue
                val absolute = URL(URL(location), control).toString()
                val device = DlnaDevice(id = absolute, name = name, controlUrl = absolute, serviceType = type)
                synchronized(found) {
                    found[device.id] = device
                    devices = found.values.toList()
                }
                return
            }
        } catch (e: Exception) {
        }
    }

    // ---- Control ----------------------------------------------------------

    fun connect(device: DlnaDevice) {
        message = null
        connected = device
    }

    private fun esc(s: String) = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun soap(device: DlnaDevice, action: String, args: String): String? {
        return try {
            val body = "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
                "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
                "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>" +
                "<u:$action xmlns:u=\"${device.serviceType}\"><InstanceID>0</InstanceID>$args</u:$action>" +
                "</s:Body></s:Envelope>"
            val c = URL(device.controlUrl).openConnection() as HttpURLConnection
            c.requestMethod = "POST"
            c.doOutput = true
            c.connectTimeout = 4000
            c.readTimeout = 8000
            c.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
            c.setRequestProperty("SOAPACTION", "\"${device.serviceType}#$action\"")
            c.outputStream.use { it.write(body.toByteArray()) }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)
                ?.bufferedReader()?.use { it.readText() }
            c.disconnect()
            if (code in 200..299) (text ?: "") else null
        } catch (e: Exception) {
            null
        }
    }

    private fun clock(ms: Long): String {
        val s = (ms / 1000L).coerceAtLeast(0L)
        return "%02d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60)
    }

    private fun parseClock(text: String): Long {
        val parts = text.trim().split(":")
        if (parts.size != 3) return 0L
        val h = parts[0].toLongOrNull() ?: return 0L
        val m = parts[1].toLongOrNull() ?: return 0L
        val s = parts[2].substringBefore(".").toLongOrNull() ?: return 0L
        return (h * 3600 + m * 60 + s) * 1000L
    }

    private fun positionOf(device: DlnaDevice): Long {
        val xml = soap(device, "GetPositionInfo", "") ?: return 0L
        val rel = Regex("<RelTime>([^<]*)</RelTime>").find(xml)?.groupValues?.get(1) ?: return 0L
        return parseClock(rel)
    }

    /** Sends [url] to the connected device and starts it at [positionMs]. */
    fun load(url: String, mime: String, title: String, positionMs: Long) {
        val device = connected ?: return
        scope.launch {
            val didl = "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" " +
                "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" " +
                "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">" +
                "<item id=\"0\" parentID=\"-1\" restricted=\"1\"><dc:title>${esc(title)}</dc:title>" +
                "<upnp:class>object.item.videoItem</upnp:class>" +
                "<res protocolInfo=\"http-get:*:$mime:*\">${esc(url)}</res></item></DIDL-Lite>"
            val set = soap(
                device, "SetAVTransportURI",
                "<CurrentURI>${esc(url)}</CurrentURI><CurrentURIMetaData>${esc(didl)}</CurrentURIMetaData>"
            )
            if (set == null) {
                message = "${device.name} did not accept this video."
                return@launch
            }
            val play = soap(device, "Play", "<Speed>1</Speed>")
            if (play == null) {
                message = "${device.name} could not start playing."
                return@launch
            }
            playing = true
            message = null
            if (positionMs > 2000L) {
                delay(1500L)
                soap(device, "Seek", "<Unit>REL_TIME</Unit><Target>${clock(positionMs)}</Target>")
            }
        }
    }

    fun togglePlay() {
        val device = connected ?: return
        scope.launch {
            if (playing) {
                if (soap(device, "Pause", "") != null) playing = false
            } else {
                if (soap(device, "Play", "<Speed>1</Speed>") != null) playing = true
            }
        }
    }

    fun seekBy(deltaMs: Long) {
        val device = connected ?: return
        scope.launch {
            val target = (positionOf(device) + deltaMs).coerceAtLeast(0L)
            soap(device, "Seek", "<Unit>REL_TIME</Unit><Target>${clock(target)}</Target>")
        }
    }

    fun disconnect() {
        val device = connected ?: return
        scope.launch {
            val position = positionOf(device)
            soap(device, "Stop", "")
            connected = null
            playing = false
            withContext(Dispatchers.Main) { onEnded?.invoke(position) }
        }
    }
}

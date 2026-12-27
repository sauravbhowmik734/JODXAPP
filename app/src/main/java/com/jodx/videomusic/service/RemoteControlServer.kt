package com.jodx.videomusic.service

import android.content.Context
import androidx.media3.common.Player
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/** Small opt-in HTTP remote for the local network. Every command needs the 4-digit password. */
class RemoteControlServer(private val context: Context, private val player: () -> Player) {
    private var socket: ServerSocket? = null

    fun apply() {
        if (!prefs(context).getBoolean("enabled", false)) return stop()
        if (socket != null) return
        val server = runCatching { ServerSocket(PORT) }.getOrNull() ?: return
        socket = server
        thread(isDaemon = true) {
            val pool = Executors.newFixedThreadPool(6)
            while (!server.isClosed) {
                val client = runCatching { server.accept() }.getOrNull() ?: continue
                pool.execute { runCatching { client.use(::handle) } }
            }
            pool.shutdown()
        }
    }

    fun stop() {
        runCatching { socket?.close() }
        socket = null
        fails.clear()
        totalFails = 0
    }

    private val fails = java.util.concurrent.ConcurrentHashMap<String, Pair<Int, Long>>()
    @Volatile private var totalFails = 0

    private fun handle(client: Socket) {
        client.soTimeout = 5_000
        val input = client.getInputStream()
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n") && head.length < 8192) {
            val c = input.read()
            if (c < 0) return
            head.append(c.toChar())
        }
        val lines = head.toString().split("\r\n")
        val parts = lines[0].split(" ")
        if (parts.size < 2) return
        val (method, path) = parts
        if (method == "GET" && path == "/") return reply(client, 200, "text/html", PAGE)
        // 4 digits are easy to guess, so wrong tries are limited
        val ip = client.inetAddress.hostAddress.orEmpty()
        val (count, until) = fails[ip] ?: (0 to 0L)
        if (totalFails >= 100 || System.currentTimeMillis() < until)
            return reply(client, 429, "text/plain", "Locked")
        if (lines.none { it.equals("Authorization: Bearer ${pin(context)}", ignoreCase = true) }) {
            totalFails++
            fails[ip] = if (count >= 4) 0 to System.currentTimeMillis() + 60_000 else count + 1 to 0L
            return reply(client, 401, "text/plain", "Wrong password")
        }
        fails.remove(ip)
        if (path == "/art") return sendArt(client)
        val body = runBlocking(Dispatchers.Main) {
            val p = player()
            if (method == "POST") when {
                path == "/toggle" -> if (p.isPlaying) p.pause() else p.play()
                path == "/next" -> p.seekToNext()
                path == "/previous" -> p.seekToPrevious()
                path == "/shuffle" -> p.shuffleModeEnabled = !p.shuffleModeEnabled
                path == "/repeat" -> p.repeatMode = (p.repeatMode + 1) % 3
                path.startsWith("/seek/") -> path.substringAfterLast('/').toLongOrNull()?.let { p.seekTo(it) }
            }
            val m = p.mediaMetadata
            val uri = m.artworkUri
            val art = if (uri?.scheme?.startsWith("http") == true)
                uri.toString().replace(Regex("=w\\d+-h\\d+"), "=w1080-h1080")
            else if (uri != null || m.artworkData != null) "local:" + p.currentMediaItem?.mediaId else ""
            JSONObject().put("title", m.title?.toString().orEmpty())
                .put("artist", m.artist?.toString().orEmpty())
                .put("playing", p.isPlaying).put("art", art)
                .put("pos", p.currentPosition).put("dur", p.duration.coerceAtLeast(0))
                .put("shuffle", p.shuffleModeEnabled).put("repeat", p.repeatMode).toString()
        }
        reply(client, 200, "application/json", body)
    }

    private fun sendArt(client: Socket) {
        val (data, uri) = runBlocking(Dispatchers.Main) {
            player().mediaMetadata.let { it.artworkData to it.artworkUri }
        }
        val bytes = data ?: uri?.let { u -> context.contentResolver.openInputStream(u)?.use { it.readBytes() } }
        if (bytes == null) reply(client, 404, "text/plain", "No art") else send(client, 200, "image/jpeg", bytes)
    }

    private fun reply(client: Socket, code: Int, type: String, body: String) =
        send(client, code, "$type; charset=utf-8", body.toByteArray())

    private fun send(client: Socket, code: Int, type: String, bytes: ByteArray) {
        client.getOutputStream().apply {
            write(("HTTP/1.1 $code OK\r\nContent-Type: $type\r\nCache-Control: no-store\r\n" +
                "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray())
            write(bytes)
            flush()
        }
    }

    companion object {
        const val PORT = 8765
        fun prefs(context: Context) = context.applicationContext.getSharedPreferences("remote_api", Context.MODE_PRIVATE)

        fun newPin(): String = "%04d".format(SecureRandom().nextInt(10000))

        fun pin(context: Context): String = prefs(context).getString("pin", null)
            ?: newPin().also { prefs(context).edit().putString("pin", it).apply() }

        /** Wi-Fi and hotspot addresses of this phone; mobile data and VPN are skipped. */
        fun addresses(): List<String> = runCatching {
            java.net.NetworkInterface.getNetworkInterfaces().toList()
                .filter { n -> n.isUp && !n.isLoopback && listOf("rmnet", "ccmni", "tun").none { n.name.startsWith(it) } }
                .flatMap { it.inetAddresses.toList() }
                .filter { it is java.net.Inet4Address && it.isSiteLocalAddress }
                .mapNotNull { it.hostAddress }
        }.getOrDefault(emptyList())

        private val PAGE = """<!doctype html><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1,viewport-fit=cover"><title>JODX Remote</title>
<style>
*{box-sizing:border-box;margin:0;-webkit-tap-highlight-color:transparent}
body{background:#080706;color:#fff;font-family:system-ui,sans-serif;height:100dvh;overflow:hidden}
[hidden]{display:none!important}
#login{height:100%;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:20px}
#pin{width:200px;font-size:36px;letter-spacing:14px;text-align:center;padding:12px;border-radius:18px;border:0;background:#1c1c1c;color:#fff}
#app{height:100%;max-width:520px;margin:auto;display:flex;flex-direction:column;justify-content:flex-end;position:relative;padding:0 24px calc(28px + env(safe-area-inset-bottom))}
.bg{position:absolute;left:0;top:0;width:100%;height:72%;object-fit:cover;opacity:0;transition:opacity .6s;-webkit-mask-image:linear-gradient(#000 65%,transparent);mask-image:linear-gradient(#000 65%,transparent)}
.ui{position:relative}
h1{font-size:28px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
#artist{color:#bbb;margin:6px 0 18px}
input[type=range]{width:100%;accent-color:#fff;height:28px}
.time{display:flex;justify-content:space-between;color:#aaa;font-size:13px}
.bar{display:flex;justify-content:space-between;align-items:center;margin-top:20px;background:#000a;padding:10px 14px;border-radius:60px}
button{width:56px;height:56px;border:0;border-radius:50%;background:#ffffff14;color:#fff;display:grid;place-items:center;transition:transform .12s}
button:active{transform:scale(.9)}
button svg{width:26px;height:26px;fill:currentColor}
#play{width:76px;height:76px;background:#ccc;color:#000}
button.on{background:#4dd9d0;color:#003}
</style>
<div id=login><h2>JODX Remote</h2><input id=pin inputmode=numeric maxlength=4 placeholder="••••" autocomplete=off><p id=msg>Enter the 4-digit password</p></div>
<div id=app hidden><img class=bg id=bg alt="">
<div class=ui><h1 id=title></h1><p id=artist></p><input id=seek type=range min=0 value=0 aria-label=Seek>
<div class=time><span id=now></span><span id=end></span></div>
<div class=bar>
<button id=shuffle aria-label=Shuffle><svg viewBox="0 0 24 24"><path d="M10.6 9.2 5.4 4 4 5.4l5.2 5.2zM14.5 4l2 2L4 18.6 5.4 20 18 7.500l2 2V4zm.3 9.400-1.400 1.400 3.100 3.100-2 2.100H20v-5.500l-2 2z"/></svg></button>
<button id=previous aria-label=Previous><svg viewBox="0 0 24 24"><path d="M6 6h2v12H6zm3.500 6 8.500 6V6z"/></svg></button>
<button id=play aria-label="Play or pause"><svg viewBox="0 0 24 24"><path id=icon /></svg></button>
<button id=next aria-label=Next><svg viewBox="0 0 24 24"><path d="m6 18 8.500-6L6 6zM16 6v12h2V6z"/></svg></button>
<button id=repeat aria-label=Repeat><svg viewBox="0 0 24 24"><path d="M7 7h10v3l4-4-4-4v3H5v6h2zm10 10H7v-3l-4 4 4 4v-3h12v-6h-2z"/></svg></button>
</div></div></div>
<script>
let key='',art=null,drag=false,timer,run=0;
const el=id=>document.getElementById(id);
const time=ms=>{let s=Math.floor(ms/1000);return Math.floor(s/60)+':'+String(s%60).padStart(2,'0')};
const get=(path,method)=>fetch(path,{method:method||'GET',headers:{Authorization:'Bearer '+key}});
function lock(t){key='';run++;clearTimeout(timer);el('app').hidden=true;el('login').hidden=false;el('pin').value='';el('msg').textContent=t}
async function sync(path,method){
 clearTimeout(timer);const id=++run;
 try{
  const r=await get(path||'/state',method);
  if(id!==run)return;
  if(r.status===401)return lock('Wrong or changed password');
  if(r.status===429)return lock('Too many tries. Wait a minute');
  show(await r.json());
 }catch(e){el('artist').textContent='Phone not reachable'}
 if(key&&id===run)timer=setTimeout(sync,1000);
}
function show(j){
 el('login').hidden=true;el('app').hidden=false;
 el('title').textContent=j.title||'Nothing playing';el('artist').textContent=j.artist;
 el('seek').max=j.dur;if(!drag){el('seek').value=j.pos;el('now').textContent=time(j.pos)}
 el('end').textContent=time(j.dur);
 el('icon').setAttribute('d',j.playing?'M6 5h4v14H6zm8 0h4v14h-4z':'M8 5v14l11-7z');
 el('shuffle').classList.toggle('on',j.shuffle);
 el('repeat').classList.toggle('on',j.repeat>0);el('repeat').style.outline=j.repeat===1?'2px solid #fff':'';
 if(j.art!==art){art=j.art;cover(j.art)}
}
async function cover(a){
 const img=el('bg');img.style.opacity=0;
 let src=a;
 if(a.startsWith('local:')){const r=await get('/art');src=r.ok?URL.createObjectURL(await r.blob()):''}
 if(a!==art||!src)return;
 img.onload=()=>img.style.opacity=1;img.src=src;
}
el('pin').oninput=e=>{if(e.target.value.length===4){key=e.target.value;art=null;sync()}};
el('play').onclick=()=>sync('/toggle','POST');
['shuffle','previous','next','repeat'].forEach(c=>el(c).onclick=()=>sync('/'+c,'POST'));
el('seek').oninput=e=>{drag=true;el('now').textContent=time(e.target.value)};
el('seek').onchange=e=>{drag=false;sync('/seek/'+e.target.value,'POST')};
</script>"""
    }
}

package com.family.mantel

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Executors

/**
 * A small web page that phones on the same Wi-Fi use to send photos.
 * It runs only while the "Add from a phone" screen is open, and every
 * request must carry the random code that is inside the QR link.
 */
class UploadServer(
    private val folder: File,
    private val isPhoto: (File) -> Boolean,
    private val onAdded: () -> Unit,
) : Closeable {
    val code: String = ByteArray(6).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    private val socket = runCatching { ServerSocket(8080) }.getOrElse { ServerSocket(0) }
    val port get() = socket.localPort
    private val pool = Executors.newFixedThreadPool(4)

    init {
        folder.listFiles { f -> f.name.endsWith(".part") }?.forEach { it.delete() } // half-sent leftovers
        Thread {
            while (!socket.isClosed) {
                val s = runCatching { socket.accept() }.getOrNull() ?: break
                runCatching { pool.execute { s.use { runCatching { handle(it) } } } }.onFailure { s.close() }
            }
        }.apply { isDaemon = true }.start()
    }

    override fun close() { runCatching { socket.close() }; pool.shutdownNow() }

    private fun handle(s: Socket) {
        s.soTimeout = 20_000
        val input = BufferedInputStream(s.getInputStream())
        val out = s.getOutputStream()
        val request = readLine(input).split(' ')
        if (request.size < 2) return
        var length = -1L
        for (i in 0 until 100) {
            val h = readLine(input)
            if (h.isEmpty()) break
            if (h.startsWith("content-length:", true)) length = h.substringAfter(':').trim().toLongOrNull() ?: -1
        }
        val path = request[1].substringBefore('?')
        val given = request[1].substringAfter("?t=", "").substringBefore('&')
        val allowed = MessageDigest.isEqual(given.toByteArray(), code.toByteArray())

        when {
            !allowed -> { if (request[0] == "POST") drain(input, length); reply(out, "403 Forbidden", "This link has expired. Scan the code on the tablet again.") }
            request[0] == "GET" && path == "/" -> reply(out, "200 OK", PAGE, "text/html")
            request[0] == "POST" && path == "/upload" -> receive(input, length, safeName(request[1].substringAfter("&name=", "")), out)
            else -> reply(out, "404 Not Found", "Not found")
        }
    }

    private fun receive(input: InputStream, length: Long, original: String, out: OutputStream) {
        if (length <= 0 || length > MAX_BYTES) return reply(out, "413 Payload Too Large", "That photo is too large.")
        val part = File.createTempFile("upload", ".part", folder)
        try {
            part.outputStream().use { o ->
                val buf = ByteArray(1 shl 16)
                var left = length
                while (left > 0) {
                    val n = input.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
                    if (n < 0) return // the phone went away: drop the half-sent photo
                    o.write(buf, 0, n); left -= n
                }
            }
            if (!isPhoto(part)) return reply(out, "415 Unsupported Media Type", "The tablet can't open this kind of file.")
            // A unique name made here, then the photo's own after "_" so the slideshow can show it.
            val name = "%013d-%s_%s".format(System.currentTimeMillis(), part.name.removePrefix("upload").removeSuffix(".part"), original)
            check(part.renameTo(File(folder, name)))
            onAdded()
            reply(out, "200 OK", "ok")
        } finally { part.delete() }
    }

    private fun drain(input: InputStream, length: Long) {
        val buf = ByteArray(1 shl 16)
        var left = minOf(length, MAX_BYTES)
        while (left > 0) { val n = input.read(buf); if (n < 0) return; left -= n }
    }

    private fun readLine(input: InputStream): String {
        val sb = StringBuilder()
        while (sb.length < 8192) {
            val b = input.read()
            if (b < 0 || b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
        }
        return sb.toString()
    }

    private fun reply(out: OutputStream, status: String, body: String, type: String = "text/plain") {
        val b = body.toByteArray()
        out.write("HTTP/1.1 $status\r\nContent-Type: $type; charset=utf-8\r\nContent-Length: ${b.size}\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n\r\n".toByteArray())
        out.write(b); out.flush()
    }

    companion object {
        private const val MAX_BYTES = 60_000_000L

        /** Keeps letters, digits and plain punctuation: nothing that could point to another folder. */
        internal fun safeName(encoded: String): String =
            runCatching { URLDecoder.decode(encoded, "UTF-8") }.getOrDefault("")
                .replace(Regex("[^\\p{L}\\p{N} ._()-]"), "").takeLast(50)

        fun wifiAddress(): String? = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && !it.isPointToPoint }
                .sortedBy { if (it.name.startsWith("wlan") || it.name.startsWith("eth")) 0 else 1 }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
        }.getOrNull()

        // Photos are shrunk to 3000 px on the phone, which makes sending fast
        // and removes the location. If the browser can't open one, it goes as is.
        private val PAGE = """
<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Send photos to the frame</title>
<style>
:root{color-scheme:dark}
body{margin:0;min-height:100vh;min-height:100svh;background:#0e1719;color:#eef2ec;font:17px/1.5 system-ui,sans-serif;display:grid;place-items:center}
main{width:min(26rem,100vw - 3rem);padding:2rem 0}
h1{font-size:1.9rem;line-height:1.15;margin:0 0 .6rem;font-weight:600}
p{margin:0 0 1.6rem;color:#a9bab8}
label{display:block;background:#f0b94d;color:#1b1405;text-align:center;font-weight:600;padding:1.05rem;border-radius:14px;cursor:pointer}
input{position:absolute;opacity:0;width:1px;height:1px}
input:focus-visible+label{outline:3px solid #eef2ec;outline-offset:3px}
input:disabled+label{background:#24373b;color:#a9bab8}
progress{width:100%;height:8px;margin:1.6rem 0 .5rem;accent-color:#7fb7a8}
#s{min-height:3em;margin-top:.4rem;color:#eef2ec}
</style>
<main><h1>Send photos to the frame</h1><p>They go straight to the tablet over your Wi-Fi.</p>
<input id="f" type="file" accept="image/*" multiple><label for="f">Choose photos</label>
<progress id="p" value="0" max="1" hidden></progress><div id="s" role="status"></div></main>
<script>
const f=document.getElementById('f'),p=document.getElementById('p'),s=document.getElementById('s');
function shrink(file){return new Promise(done=>{
  const u=URL.createObjectURL(file),i=new Image();
  i.onerror=()=>{URL.revokeObjectURL(u);done(file)};
  i.onload=()=>{const k=Math.min(1,3000/Math.max(i.naturalWidth,i.naturalHeight)),c=document.createElement('canvas');
    c.width=Math.round(i.naturalWidth*k);c.height=Math.round(i.naturalHeight*k);
    c.getContext('2d').drawImage(i,0,0,c.width,c.height);URL.revokeObjectURL(u);
    c.toBlob(b=>done(b||file),'image/jpeg',.9)};
  i.src=u})}
f.onchange=async()=>{
  const all=[...f.files];if(!all.length)return;
  let ok=0,why='';f.disabled=true;p.hidden=false;p.max=all.length;p.value=0;
  for(const [n,x] of all.entries()){
    s.textContent='Sending '+(n+1)+' of '+all.length;
    try{const r=await fetch('/upload'+location.search+'&name='+encodeURIComponent(x.name),{method:'POST',body:await shrink(x)});
      if(r.ok)ok++;else why=await r.text()}
    catch(e){why='Lost the connection. Keep the sending screen open on the tablet.'}
    p.value=n+1}
  const bad=all.length-ok;
  s.textContent=(ok?ok+(ok==1?' photo is':' photos are')+' on the frame. ':'')+(bad?bad+(bad==1?' photo':' photos')+" didn't send. "+why:'');
  f.value='';f.disabled=false};
</script></html>
""".trim()
    }
}

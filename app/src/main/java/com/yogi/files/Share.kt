package com.yogi.files

import java.io.BufferedOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import kotlin.random.Random

/**
 * Send files to and from a computer on the same Wi-Fi: a tiny web server inside the app.
 * Open the address in any browser to browse, download and upload. A 4-digit key in the address keeps
 * other people on the network out, and it only runs while the PC screen is open.
 */
object WifiShare {
    const val PORT = 8080
    @Volatile private var server: ServerSocket? = null
    @Volatile var key = ""
        private set
    @Volatile var log: ((String) -> Unit)? = null

    val running: Boolean get() = server != null

    fun ip(): String? = try {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .sortedBy { if (it.name.startsWith("wlan")) 0 else if (it.name.startsWith("ap") || it.name.startsWith("swlan")) 1 else 2 }
            .flatMap { it.inetAddresses.toList() }.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
    } catch (_: Exception) { null }

    fun address(): String = "http://${ip() ?: "?"}:$PORT/?k=$key"

    fun start(): Boolean {
        if (server != null) return true
        key = Random.nextInt(1000, 9999).toString()
        return try {
            val s = ServerSocket(PORT)
            server = s
            Thread {
                while (!s.isClosed) {
                    val c = try { s.accept() } catch (_: Exception) { break }
                    Thread { handle(c) }.start()
                }
            }.start()
            true
        } catch (_: Exception) {
            server = null
            false
        }
    }

    fun stop() {
        try { server?.close() } catch (_: Exception) {}
        server = null
    }

    private fun readLine(i: InputStream): String {
        val sb = StringBuilder()
        while (true) {
            val b = i.read()
            if (b < 0 || b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
        }
        return sb.toString()
    }

    private fun params(q: String): Map<String, String> = q.split('&').filter { it.contains('=') }.associate {
        URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8")
    }

    /** Only paths inside the phone storage. */
    private fun safe(p: String): File? {
        val f = File(Fs.root, p).canonicalFile
        return if (f.path.startsWith(Fs.root.canonicalPath)) f else null
    }

    private fun handle(sock: Socket) {
        sock.use { s ->
            try {
                s.soTimeout = 30000
                val inp = s.getInputStream().buffered()
                val out = BufferedOutputStream(s.getOutputStream())
                val req = readLine(inp).split(' ')
                if (req.size < 2) return
                val method = req[0]
                val path = req[1].substringBefore('?')
                val q = params(req[1].substringAfter('?', ""))
                var len = 0L
                while (true) {
                    val h = readLine(inp)
                    if (h.isEmpty()) break
                    if (h.lowercase().startsWith("content-length:")) len = h.substringAfter(':').trim().toLongOrNull() ?: 0L
                }
                if (q["k"] != key) {
                    send(out, 403, "text/html", page("🔒 Wrong key", "<p>Open the exact address shown in Yogi Files.</p>"))
                    return
                }
                when {
                    method == "GET" && path == "/" -> listing(out, q["p"] ?: "")
                    method == "GET" && path == "/f" -> file(out, q["p"] ?: "")
                    method == "PUT" && path == "/up" -> upload(out, inp, q["p"] ?: "", q["n"] ?: "upload", len)
                    else -> send(out, 404, "text/plain", "Not found".toByteArray())
                }
                out.flush()
            } catch (_: Exception) {
            }
        }
    }

    private fun send(o: OutputStream, code: Int, type: String, body: ByteArray) {
        o.write(("HTTP/1.1 $code OK\r\nContent-Type: $type; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n").toByteArray())
        o.write(body)
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun page(title: String, body: String): ByteArray = """<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>Yogi Files</title>
<style>body{font-family:system-ui,sans-serif;background:#0b1220;color:#f2f6ff;margin:0;padding:20px;max-width:900px;margin:auto}
a{color:#4fa3ff;text-decoration:none}.row{display:flex;justify-content:space-between;padding:10px 12px;border-radius:12px;background:#151f31;margin:6px 0}
.sub{color:#8c9ab3;font-size:13px}.box{background:#1f2b42;border-radius:16px;padding:16px;margin:12px 0}button{background:#4fa3ff;border:0;border-radius:12px;padding:10px 16px;font-weight:bold}</style>
</head><body><h2>$title</h2>$body</body></html>""".toByteArray()

    private fun listing(o: OutputStream, p: String) {
        val dir = safe(p) ?: Fs.root
        if (!dir.isDirectory) { send(o, 404, "text/plain", "Not a folder".toByteArray()); return }
        val rel = Fs.nice(dir)
        val sb = StringBuilder()
        if (dir.canonicalPath != Fs.root.canonicalPath) {
            val up = Fs.nice(dir.parentFile ?: Fs.root)
            sb.append("<div class=row><a href=\"/?k=$key&p=${enc(up)}\">⬆️ Up</a></div>")
        }
        sb.append("""<div class=box>⬆️ Upload to this folder: <input type=file id=f multiple> <button onclick="up()">Upload</button> <span id=s class=sub></span></div>
<script>async function up(){const fs=document.getElementById('f').files;const s=document.getElementById('s');for(let i=0;i<fs.length;i++){s.textContent='Sending '+fs[i].name+'…';
await fetch('/up?k=$key&p=${enc(rel)}&n='+encodeURIComponent(fs[i].name),{method:'PUT',body:fs[i]});}s.textContent='Done ✓';setTimeout(()=>location.reload(),600);}</script>""")
        for (f in Fs.list(dir, hidden = false, sort = 0)) {
            val r = enc(Fs.nice(f))
            if (f.isDirectory) sb.append("<div class=row><a href=\"/?k=$key&p=$r\">📁 ${esc(f.name)}</a><span class=sub>${Fs.count(f)} items</span></div>")
            else sb.append("<div class=row><a href=\"/f?k=$key&p=$r\">${Fs.kind(f).emoji} ${esc(f.name)}</a><span class=sub>${size(f.length())}</span></div>")
        }
        send(o, 200, "text/html", page("📱 " + esc(rel), sb.toString()))
        log?.invoke("Opened $rel")
    }

    private fun file(o: OutputStream, p: String) {
        val f = safe(p)
        if (f == null || !f.isFile) { send(o, 404, "text/plain", "Not found".toByteArray()); return }
        o.write(("HTTP/1.1 200 OK\r\nContent-Type: ${Fs.mime(f).replace("*/*", "application/octet-stream")}\r\nContent-Length: ${f.length()}\r\n" +
            "Content-Disposition: attachment; filename=\"${f.name.replace("\"", "")}\"\r\nConnection: close\r\n\r\n").toByteArray())
        f.inputStream().use { it.copyTo(o, 1 shl 16) }
        log?.invoke("Sent ${f.name}")
    }

    private fun upload(o: OutputStream, inp: InputStream, p: String, name: String, len: Long) {
        val dir = safe(p)
        if (dir == null || !dir.isDirectory) { send(o, 404, "text/plain", "No folder".toByteArray()); return }
        val dst = Fs.unique(dir, File(name).name)
        dst.outputStream().buffered(1 shl 16).use { w ->
            val buf = ByteArray(1 shl 16)
            var left = len
            while (left > 0) {
                val n = inp.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (n <= 0) break
                w.write(buf, 0, n)
                left -= n
            }
        }
        send(o, 200, "text/plain", "ok".toByteArray())
        log?.invoke("Received ${dst.name}")
    }
}

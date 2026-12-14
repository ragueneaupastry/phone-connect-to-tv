package com.phoneconnect.tv

import android.content.Context
import android.net.Uri
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/** Tiny HTTP server that the TV (Chromecast receiver) pulls the stream / files from. */
object StreamServer {
    const val PORT = 8765

    @Volatile private var server: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()
    private lateinit var appCtx: Context

    @Volatile var mediaUri: Uri? = null
    @Volatile var mediaMime: String = "video/mp4"

    @Synchronized
    fun start(ctx: Context) {
        appCtx = ctx.applicationContext
        if (server?.isClosed == false) return
        val s = ServerSocket()
        s.reuseAddress = true
        s.bind(InetSocketAddress(PORT))
        server = s
        thread(isDaemon = true, name = "pctv-http") {
            while (!s.isClosed) {
                try {
                    val c = s.accept()
                    pool.execute { handle(c) }
                } catch (e: IOException) {
                    break
                }
            }
        }
    }

    private fun handle(sock: Socket) {
        try {
            sock.use { s ->
                s.soTimeout = 20_000
                s.tcpNoDelay = true
                val input = BufferedInputStream(s.getInputStream())
                val reqLine = readLine(input) ?: return
                val headers = HashMap<String, String>()
                while (true) {
                    val l = readLine(input) ?: break
                    if (l.isEmpty()) break
                    val idx = l.indexOf(':')
                    if (idx > 0) headers[l.substring(0, idx).trim().lowercase()] = l.substring(idx + 1).trim()
                }
                val parts = reqLine.split(" ")
                val method = parts.getOrElse(0) { "GET" }
                val path = parts.getOrElse(1) { "/" }.substringBefore('?')
                val head = method == "HEAD"
                val out = BufferedOutputStream(s.getOutputStream(), 64 * 1024)
                when {
                    method == "OPTIONS" -> send(out, 204, "text/plain", ByteArray(0))
                    path == "/live.m3u8" ->
                        send(out, 200, "application/vnd.apple.mpegurl", HlsStore.playlist().toByteArray(), head = head)
                    path.startsWith("/seg_") -> {
                        val seq = path.removePrefix("/seg_").removeSuffix(".ts").toIntOrNull()
                        val data = seq?.let { HlsStore.get(it) }
                        if (data == null) send(out, 404, "text/plain", "gone".toByteArray())
                        else send(out, 200, "video/mp2t", data, head = head)
                    }
                    path == "/media" -> serveMedia(out, headers["range"], head)
                    path == "/" || path == "/index.html" ->
                        send(out, 200, "text/html; charset=utf-8", PLAYER_HTML.toByteArray(), head = head)
                    else -> send(out, 404, "text/plain", "not found".toByteArray())
                }
                out.flush()
            }
        } catch (_: Exception) {
        }
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val c = input.read()
            if (c == -1) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(c.toChar())
            if (sb.length > 8192) return sb.toString()
        }
    }

    private fun reason(code: Int) = when (code) {
        200 -> "OK"; 204 -> "No Content"; 206 -> "Partial Content"; 404 -> "Not Found"
        416 -> "Range Not Satisfiable"; else -> "Error"
    }

    private fun writeHeaders(out: OutputStream, code: Int, type: String, length: Long, extra: List<String> = emptyList()) {
        val sb = StringBuilder()
        sb.append("HTTP/1.1 ").append(code).append(' ').append(reason(code)).append("\r\n")
        sb.append("Content-Type: ").append(type).append("\r\n")
        if (length >= 0) sb.append("Content-Length: ").append(length).append("\r\n")
        sb.append("Access-Control-Allow-Origin: *\r\n")
        sb.append("Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\n")
        sb.append("Access-Control-Allow-Headers: Range, Content-Type, *\r\n")
        sb.append("Access-Control-Expose-Headers: Content-Length, Content-Range, Accept-Ranges\r\n")
        sb.append("Cache-Control: no-cache, no-store\r\n")
        sb.append("Connection: close\r\n")
        for (e in extra) sb.append(e).append("\r\n")
        sb.append("\r\n")
        out.write(sb.toString().toByteArray())
    }

    private fun send(out: OutputStream, code: Int, type: String, body: ByteArray, head: Boolean = false) {
        writeHeaders(out, code, type, body.size.toLong())
        if (!head) out.write(body)
    }

    private fun serveMedia(out: OutputStream, range: String?, head: Boolean) {
        val uri = mediaUri ?: return send(out, 404, "text/plain", "no media".toByteArray())
        val pfd = try {
            appCtx.contentResolver.openFileDescriptor(uri, "r")
        } catch (e: Exception) { null } ?: return send(out, 404, "text/plain", "no media".toByteArray())
        pfd.use {
            val total = it.statSize
            FileInputStream(it.fileDescriptor).use { fis ->
                if (total <= 0) {
                    writeHeaders(out, 200, mediaMime, -1)
                    if (!head) fis.copyTo(out, 64 * 1024)
                    return
                }
                var start = 0L
                var end = total - 1
                var partial = false
                if (range != null && range.startsWith("bytes=")) {
                    val r = range.removePrefix("bytes=").split(",")[0].split("-")
                    val a = r.getOrNull(0)?.trim().orEmpty()
                    val b = r.getOrNull(1)?.trim().orEmpty()
                    if (a.isEmpty() && b.isNotEmpty()) {
                        start = (total - (b.toLongOrNull() ?: total)).coerceAtLeast(0)
                    } else {
                        start = a.toLongOrNull() ?: 0L
                        if (b.isNotEmpty()) end = b.toLongOrNull() ?: end
                    }
                    end = end.coerceAtMost(total - 1)
                    if (start > end) {
                        writeHeaders(out, 416, "text/plain", 0, listOf("Content-Range: bytes */$total"))
                        return
                    }
                    partial = true
                }
                val len = end - start + 1
                val extra = mutableListOf("Accept-Ranges: bytes")
                if (partial) extra += "Content-Range: bytes $start-$end/$total"
                writeHeaders(out, if (partial) 206 else 200, mediaMime, len, extra)
                if (head) return
                fis.channel.position(start)
                val buf = ByteArray(64 * 1024)
                var left = len
                while (left > 0) {
                    val n = fis.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    left -= n
                }
            }
        }
    }

    // Fallback page: any TV / device with a browser can open http://<phone-ip>:8765/
    private const val PLAYER_HTML = """<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>Phone Connect to TV</title>
<style>html,body{margin:0;height:100%;background:#000}video{width:100%;height:100%;object-fit:contain}</style>
<script src="https://cdn.jsdelivr.net/npm/hls.js@1"></script></head><body>
<video id="v" autoplay muted playsinline controls></video>
<script>
var v=document.getElementById('v'),src='/live.m3u8';
if(window.Hls&&Hls.isSupported()){var h=new Hls({liveSyncDurationCount:2});h.loadSource(src);h.attachMedia(v);}
else{v.src=src;}
</script></body></html>"""
}

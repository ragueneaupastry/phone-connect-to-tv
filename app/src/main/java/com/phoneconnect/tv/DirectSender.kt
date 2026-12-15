package com.phoneconnect.tv

import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Sends H.264 + AAC straight to the TV app over TCP.
 * Packet: [type:1][pts:8][len:4][data]. Types: 0 video config, 1 video, 4 video key, 2 audio config, 3 audio.
 *
 * Latency control: the socket buffer is kept small so any network slowdown shows up here
 * immediately (instead of silently piling up in the kernel). Every packet is time-stamped
 * when queued; its waiting time drives the adaptive bitrate, and if frames get too old they
 * are dropped up to the next key frame so the TV never falls behind and has to "catch up".
 */
class DirectSender(
    private val host: String, private val port: Int,
    private val onClosed: (String?) -> Unit,
    private val onKey: (String, Int) -> Unit = { _, _ -> },
) : MediaSink {

    private class Pkt(val type: Int, val pts: Long, val data: ByteArray, val t: Long = System.nanoTime()) {
        val isVideo get() = type == 1 || type == 4
    }

    private val queue = LinkedBlockingDeque<Pkt>()
    private val videoQueued = AtomicInteger(0)
    @Volatile private var dropping = false
    @Volatile private var closed = false
    @Volatile var congestion = 0
    @Volatile var delayMs = 0
    @Volatile var sentBytes = 0L
    @Volatile var rxVersion = 1
    var maxVideoQueue = 8
    var maxAgeMs = 150
    private var socket: Socket? = null
    private var out: DataOutputStream? = null
    private var worker: Thread? = null

    /** Blocking: call off the main thread. */
    fun connect() {
        val s = Socket()
        s.tcpNoDelay = true
        s.sendBufferSize = 64 * 1024
        s.trafficClass = 0xB8 // DSCP EF: hint for low-latency Wi‑Fi queues
        s.connect(InetSocketAddress(host, port), 4000)
        socket = s
        out = DataOutputStream(BufferedOutputStream(s.getOutputStream(), 64 * 1024))
    }

    fun start(header: String) {
        val o = out ?: return
        val s = socket ?: return
        // Newer TV apps answer with their receiver version; older ones stay silent.
        thread(name = "pctv-hello", isDaemon = true) {
            try {
                val input = s.getInputStream()
                val buf = java.io.ByteArrayOutputStream()
                while (true) {
                    val c = input.read()
                    if (c < 0) break
                    if (c == '\n'.code) {
                        val j = JSONObject(String(buf.toByteArray(), Charsets.UTF_8))
                        if (j.has("rx")) rxVersion = j.optInt("rx", 1)
                        if (j.has("k")) onKey(j.optString("k"), j.optInt("c"))
                        buf.reset()
                    } else buf.write(c)
                }
            } catch (_: Exception) { }
        }
        worker = thread(name = "pctv-send") {
            try {
                o.write((header + "\n").toByteArray())
                o.flush()
                while (!closed) {
                    val p = queue.take()
                    if (p.type < 0) break
                    val now = System.nanoTime()
                    if (p.isVideo) {
                        videoQueued.decrementAndGet()
                        val age = ((now - p.t) / 1_000_000).toInt()
                        delayMs = (delayMs * 7 + age) / 8
                        if (age > 60) congestion++
                    }
                    o.writeByte(p.type)
                    o.writeLong(p.pts)
                    o.writeInt(p.data.size)
                    o.write(p.data)
                    if (queue.isEmpty()) o.flush()
                    if ((System.nanoTime() - now) > 40_000_000L) congestion++
                    sentBytes += 13 + p.data.size
                }
            } catch (e: Exception) {
                if (!closed) {
                    closed = true
                    onClosed("La TV a fermé la connexion.")
                }
            }
        }
    }

    override fun videoConfig(b: ByteArray) { if (!closed) queue.offer(Pkt(0, 0, b)) }

    override fun video(b: ByteArray, ptsUs: Long, key: Boolean): Boolean {
        if (closed) return false
        val oldest = queue.firstOrNull { it.isVideo }
        val oldestAge = if (oldest == null) 0L else (System.nanoTime() - oldest.t) / 1_000_000
        if (videoQueued.get() >= maxVideoQueue || oldestAge > maxAgeMs) {
            if (!dropping) congestion += 3
            dropping = true
        }
        if (dropping) {
            if (!key) return true
            queue.removeIf { it.isVideo }
            videoQueued.set(queue.count { it.isVideo })
            dropping = false
        }
        videoQueued.incrementAndGet()
        queue.offer(Pkt(if (key) 4 else 1, ptsUs, b))
        return false
    }

    override fun audioConfig(b: ByteArray) { if (!closed) queue.offer(Pkt(2, 0, b)) }

    override fun audio(aac: ByteArray, ptsUs: Long) {
        if (closed || queue.size > 240) return
        queue.offer(Pkt(3, ptsUs, aac))
    }

    fun close() {
        closed = true
        queue.clear()
        queue.offer(Pkt(-1, 0, ByteArray(0)))
        try { socket?.close() } catch (_: Exception) { }
        try { worker?.join(500) } catch (_: Exception) { }
    }
}

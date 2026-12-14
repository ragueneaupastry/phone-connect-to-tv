package com.phoneconnect.tv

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
 * If the network can't keep up, queued frames are dropped up to the next key frame so delay never builds up.
 */
class DirectSender(private val host: String, private val port: Int, private val onClosed: (String?) -> Unit) : MediaSink {

    private class Pkt(val type: Int, val pts: Long, val data: ByteArray)

    private val queue = LinkedBlockingDeque<Pkt>()
    private val videoQueued = AtomicInteger(0)
    @Volatile private var dropping = false
    @Volatile private var closed = false
    @Volatile var congestion = 0
    var maxVideoQueue = 6
    private var socket: Socket? = null
    private var out: DataOutputStream? = null
    private var worker: Thread? = null

    /** Blocking: call off the main thread. */
    fun connect() {
        val s = Socket()
        s.tcpNoDelay = true
        s.sendBufferSize = 256 * 1024
        s.connect(InetSocketAddress(host, port), 4000)
        socket = s
        out = DataOutputStream(BufferedOutputStream(s.getOutputStream(), 128 * 1024))
    }

    fun start(header: String) {
        val o = out ?: return
        worker = thread(name = "pctv-send") {
            try {
                o.write((header + "\n").toByteArray())
                o.flush()
                while (!closed) {
                    val p = queue.take()
                    if (p.type < 0) break
                    if (p.type == 1 || p.type == 4) videoQueued.decrementAndGet()
                    o.writeByte(p.type)
                    o.writeLong(p.pts)
                    o.writeInt(p.data.size)
                    o.write(p.data)
                    if (queue.isEmpty()) o.flush()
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
        if (videoQueued.get() >= maxVideoQueue) {
            dropping = true
            congestion++
        }
        if (dropping) {
            if (!key) return true
            queue.removeIf { it.type == 1 || it.type == 4 }
            videoQueued.set(queue.count { it.type == 1 || it.type == 4 })
            dropping = false
        }
        videoQueued.incrementAndGet()
        queue.offer(Pkt(if (key) 4 else 1, ptsUs, b))
        return false
    }

    override fun audioConfig(b: ByteArray) { if (!closed) queue.offer(Pkt(2, 0, b)) }

    override fun audio(aac: ByteArray, ptsUs: Long) {
        if (closed || queue.size > 200) return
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

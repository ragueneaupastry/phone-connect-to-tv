package com.phoneconnect.tv

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.view.Surface
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * TV side of the direct link (receiver v2).
 *
 * Every frame carries the phone's capture time. Frames are shown on a steady clock
 * (capture time + a small, self-adjusting buffer of ~50–200 ms) instead of "as soon as they
 * arrive", which absorbs Wi‑Fi irregularities: no more stutter, no fast-forward to catch up.
 * Compressed frames are never dropped (no frozen picture); sound is scheduled on the same clock.
 */
class Receiver(
    private val ctx: Context,
    private val deviceName: String,
    private val surfaceProvider: () -> Surface?,
    private val events: Events,
    private val maxHz: Int = 60,
) {
    interface Events {
        fun onConnecting(phone: String, w: Int, h: Int)
        fun onFirstFrame()
        fun onEnded()
        fun onUpdateAvailable(url: String)
        fun onFormat(w: Int, h: Int, fps: Int) {}
    }

    companion object {
        const val PORT = 8770
        const val RX_VERSION = 4
    }

    @Volatile private var running = false
    private var server: ServerSocket? = null
    @Volatile private var current: Session? = null
    private var nsd: NsdManager? = null
    private var reg: NsdManager.RegistrationListener? = null

    private val myVersion: Long by lazy {
        try {
            @Suppress("DEPRECATION") ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionCode.toLong()
        } catch (_: Exception) { 0L }
    }

    fun start() {
        running = true
        thread(name = "pctv-rx-server", isDaemon = true) {
            try {
                val s = ServerSocket()
                s.reuseAddress = true
                s.bind(InetSocketAddress(PORT))
                server = s
                while (running) {
                    val c = s.accept()
                    current?.close()
                    val session = Session(c)
                    current = session
                    thread(name = "pctv-rx") { session.run() }
                }
            } catch (_: Exception) { }
        }
        register()
    }

    /** True while a phone that accepts remote-control keys is streaming. */
    val remoteActive: Boolean get() = current?.remote == true

    /** Forwards a TV remote key to the phone (non-blocking). */
    fun sendKey(down: Boolean, code: Int) { current?.sendKey(down, code) }

    /** Ends the current stream from the TV (long press on Back). */
    fun disconnect() { current?.close() }

    fun stop() {
        running = false
        current?.close()
        try { server?.close() } catch (_: Exception) { }
        val r = reg
        if (r != null) try { nsd?.unregisterService(r) } catch (_: Exception) { }
        reg = null
    }

    private fun register() {
        val m = ctx.getSystemService(NsdManager::class.java) ?: return
        nsd = m
        val info = NsdServiceInfo().apply {
            serviceName = deviceName
            serviceType = TvAppDiscovery.SERVICE_TYPE
            port = PORT
            // Announce what this TV can decode/display, so the phone can pick 4K / HEVC / 120 i/s by itself.
            try {
                setAttribute("rx", RX_VERSION.toString())
                setAttribute("hevc", Caps.decodeCaps(Caps.hevcMime))
                setAttribute("avc", Caps.decodeCaps(Caps.avcMime))
                setAttribute("hz", maxHz.toString())
            } catch (_: Exception) { }
        }
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {}
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {}
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
        }
        reg = l
        try { m.registerService(info, NsdManager.PROTOCOL_DNS_SD, l) } catch (_: Exception) { reg = null }
    }

    private inner class Session(private val sock: Socket) {
        @Volatile private var alive = true
        @Volatile var remote = false
        @Volatile private var avOffsetNs = 0L
        private val keyOut = java.util.concurrent.Executors.newSingleThreadExecutor()

        fun sendKey(down: Boolean, code: Int) {
            if (!remote || !alive) return
            try { keyOut.execute {
                try {
                    val o = sock.getOutputStream()
                    o.write("{\"k\":\"${if (down) "down" else "up"}\",\"c\":$code}\n".toByteArray())
                    o.flush()
                } catch (_: Exception) { }
            } } catch (_: Exception) { }
        }
        private var video: MediaCodec? = null
        private var audioDec: MediaCodec? = null
        private var track: AudioTrack? = null
        private val audioIn = LinkedBlockingQueue<Pair<Long, ByteArray>>(600)

        // Presentation clock: showAt(ns) = capturePts(ns) + offset. Shared by picture and sound.
        @Volatile private var offset = Long.MIN_VALUE
        @Volatile private var target = 70_000_000L
        private var lastLate = 0L
        private var lastShrink = 0L
        private var firstFrame = false

        fun close() {
            alive = false
            keyOut.shutdown()
            try { sock.close() } catch (_: Exception) { }
        }

        fun run() {
            try {
                sock.tcpNoDelay = true
                sock.receiveBufferSize = 1024 * 1024
                val input = DataInputStream(BufferedInputStream(sock.getInputStream(), 256 * 1024))
                val header = JSONObject(readLine(input))
                // Tell the phone this TV has the smooth receiver.
                try {
                    sock.getOutputStream().write("{\"rx\":$RX_VERSION}\n".toByteArray())
                    sock.getOutputStream().flush()
                } catch (_: Exception) { }

                val w = header.optInt("w", 1920)
                val h = header.optInt("h", 1080)
                val fps = header.optInt("fps", 60)
                remote = header.optBoolean("remote", false)
                avOffsetNs = header.optLong("av", 0) * 1_000_000L
                val mime = if (header.optString("codec", "avc") == "hevc") Caps.hevcMime else Caps.avcMime
                val apk = header.optString("apk", "")
                if (apk.isNotEmpty() && header.optLong("vc", 0) > myVersion) events.onUpdateAvailable(apk)
                events.onConnecting(header.optString("name", "Téléphone"), w, h)
                events.onFormat(w, h, fps)

                var surface: Surface? = null
                val deadline = System.currentTimeMillis() + 3000
                while (alive && surface == null && System.currentTimeMillis() < deadline) {
                    surface = surfaceProvider()?.takeIf { it.isValid }
                    if (surface == null) Thread.sleep(20)
                }
                if (surface == null) throw IllegalStateException("no surface")
                val dec = createVideoDecoder(mime, w, h, fps, surface)
                video = dec
                thread(name = "pctv-rx-video") { videoOut(dec) }

                var waitKey = true
                while (alive) {
                    val type = input.readByte().toInt()
                    val pts = input.readLong()
                    val len = input.readInt()
                    if (len < 0 || len > 16 * 1024 * 1024) throw IllegalStateException("bad packet")
                    val data = ByteArray(len)
                    input.readFully(data)
                    when (type) {
                        0 -> queueBlocking(dec, data, 0, MediaCodec.BUFFER_FLAG_CODEC_CONFIG)
                        1, 4 -> {
                            val key = type == 4
                            if (waitKey && !key) continue
                            waitKey = false
                            queueBlocking(dec, data, pts, if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                        }
                        2 -> setupAudio(data)
                        3 -> if (!audioIn.offer(pts to data)) { audioIn.poll(); audioIn.offer(pts to data) }
                    }
                }
            } catch (_: Exception) {
            } finally {
                alive = false
                try { sock.close() } catch (_: Exception) { }
                Thread.sleep(30)
                try { video?.stop() } catch (_: Exception) { }
                try { video?.release() } catch (_: Exception) { }
                try { audioDec?.stop() } catch (_: Exception) { }
                try { audioDec?.release() } catch (_: Exception) { }
                try { track?.stop() } catch (_: Exception) { }
                try { track?.release() } catch (_: Exception) { }
                if (current === this) events.onEnded()
            }
        }

        private fun createVideoDecoder(mime: String, w: Int, h: Int, fps: Int, surface: Surface): MediaCodec {
            for (attempt in 0..1) {
                val c = MediaCodec.createDecoderByType(mime)
                try {
                    val f = MediaFormat.createVideoFormat(mime, w, h)
                    f.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                    if (attempt == 0) {
                        if (Build.VERSION.SDK_INT >= 30) f.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                        f.setInteger(MediaFormat.KEY_PRIORITY, 0)
                        f.setInteger(MediaFormat.KEY_OPERATING_RATE, Short.MAX_VALUE.toInt())
                    }
                    c.configure(f, surface, null, 0)
                    c.start()
                    return c
                } catch (e: Exception) {
                    try { c.release() } catch (_: Exception) { }
                    if (attempt == 1) throw e
                }
            }
            throw IllegalStateException("decoder")
        }

        /** Never drops compressed data (dropping would freeze the picture until the next key frame). */
        private fun queueBlocking(c: MediaCodec, data: ByteArray, pts: Long, flags: Int) {
            while (alive) {
                val idx = try { c.dequeueInputBuffer(20_000) } catch (e: Exception) { return }
                if (idx < 0) continue
                val b = c.getInputBuffer(idx) ?: return
                b.clear()
                if (data.size > b.capacity()) { c.queueInputBuffer(idx, 0, 0, pts, 0); return }
                b.put(data)
                c.queueInputBuffer(idx, 0, data.size, pts, flags)
                return
            }
        }

        /** Shows each decoded frame at its scheduled time, adapting the small safety buffer. */
        private fun videoOut(c: MediaCodec) {
            val info = MediaCodec.BufferInfo()
            val held = ArrayDeque<Pair<Int, Long>>()
            while (alive) {
                val idx = try { c.dequeueOutputBuffer(info, if (held.isEmpty()) 10_000 else 2_000) } catch (e: Exception) { break }
                if (idx >= 0) {
                    val now = System.nanoTime()
                    val ptsNs = info.presentationTimeUs * 1000
                    if (offset == Long.MIN_VALUE) offset = now + target - ptsNs
                    var at = ptsNs + offset
                    val lag = now - at
                    when {
                        // Far off (long Wi‑Fi cut or clock jump): re-anchor once instead of fast-forwarding.
                        lag > 250_000_000L || at - now > 1_000_000_000L -> {
                            offset = now + target - ptsNs; at = ptsNs + offset
                        }
                        // Slightly late: give the buffer a bit more room.
                        lag > 0 -> {
                            if (target < 200_000_000L) { target += 6_000_000L; offset += 6_000_000L }
                            lastLate = now
                            at = now
                        }
                        // Long stable stretch: shrink the buffer gently to reduce delay.
                        now - lastLate > 8_000_000_000L && now - lastShrink > 1_000_000_000L && target > 45_000_000L -> {
                            target -= 2_000_000L; offset -= 2_000_000L; lastShrink = now
                        }
                    }
                    held.addLast(idx to at)
                }
                val now = System.nanoTime()
                while (held.isNotEmpty() && (held.first().second - now <= 25_000_000L || held.size > 5)) {
                    val (i, at) = held.removeFirst()
                    try { c.releaseOutputBuffer(i, at) } catch (e: Exception) { return }
                    if (!firstFrame) { firstFrame = true; events.onFirstFrame() }
                }
            }
        }

        private fun setupAudio(csd: ByteArray) {
            if (audioDec != null) return
            try {
                val f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 48_000, 2)
                f.setByteBuffer("csd-0", ByteBuffer.wrap(csd))
                val d = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
                d.configure(f, null, null, 0)
                d.start()
                val min = AudioTrack.getMinBufferSize(48_000, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
                val t = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(48_000).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
                    )
                    .setBufferSizeInBytes(maxOf(min * 2, 48_000 * 4 / 4))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                t.play()
                audioDec = d
                track = t
                thread(name = "pctv-rx-audio") { audioLoop(d, t) }
            } catch (_: Exception) { }
        }

        /** Plays sound on the same clock as the picture, so lips and sound stay together. */
        private fun audioLoop(d: MediaCodec, t: AudioTrack) {
            val info = MediaCodec.BufferInfo()
            val pcm = ArrayDeque<Pair<Long, ByteArray>>()
            var written = 0L
            val outputLatency = 40_000_000L
            val ats = android.media.AudioTimestamp()
            while (alive) {
                val pkt = try { audioIn.poll(4, TimeUnit.MILLISECONDS) } catch (e: Exception) { null }
                try {
                    if (pkt != null) {
                        val idx = d.dequeueInputBuffer(5_000)
                        if (idx >= 0) {
                            val b = d.getInputBuffer(idx)
                            if (b != null && pkt.second.size <= b.capacity()) {
                                b.clear(); b.put(pkt.second)
                                d.queueInputBuffer(idx, 0, pkt.second.size, pkt.first, 0)
                            } else d.queueInputBuffer(idx, 0, 0, pkt.first, 0)
                        }
                    }
                    while (true) {
                        val o = d.dequeueOutputBuffer(info, 0)
                        if (o < 0) break
                        val ob = d.getOutputBuffer(o)
                        if (ob != null && info.size > 0) {
                            val a = ByteArray(info.size)
                            ob.position(info.offset); ob.limit(info.offset + info.size); ob.get(a)
                            pcm.addLast(info.presentationTimeUs * 1000 to a)
                        }
                        d.releaseOutputBuffer(o, false)
                    }
                } catch (e: Exception) { break }

                val off = offset
                if (off == Long.MIN_VALUE) {
                    while (pcm.size > 30) pcm.removeFirst()
                    continue
                }
                while (pcm.isNotEmpty()) {
                    val (pts, a) = pcm.first()
                    // When would a sample written now actually come out of the TV's speakers?
                    // The audio timestamp includes the real output delay (HDMI, TV processing, soundbar).
                    val heardAt = if (written > 0 && t.getTimestamp(ats) && ats.framePosition > 0) {
                        ats.nanoTime + (written - ats.framePosition) * 1_000_000_000L / 48_000
                    } else {
                        val head = t.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                        System.nanoTime() + (written - head).coerceAtLeast(0) * 1_000_000_000L / 48_000 + outputLatency
                    }
                    val at = pts + off + avOffsetNs
                    if (at < heardAt - 80_000_000L) { pcm.removeFirst(); continue } // too late: skip
                    if (at > heardAt + 15_000_000L) break                          // early: wait
                    val n = t.write(a, 0, a.size, AudioTrack.WRITE_NON_BLOCKING)
                    if (n > 0) written += n / 4
                    pcm.removeFirst()
                }
            }
        }

        private fun readLine(input: InputStream): String {
            val buf = java.io.ByteArrayOutputStream()
            while (true) {
                val c = input.read()
                if (c < 0 || c == '\n'.code) break
                buf.write(c)
                if (buf.size() > 4096) break
            }
            return String(buf.toByteArray(), Charsets.UTF_8)
        }
    }
}

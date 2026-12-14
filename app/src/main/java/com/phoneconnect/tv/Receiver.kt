package com.phoneconnect.tv

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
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
import kotlin.concurrent.thread

/**
 * TV side of the direct link: advertises itself on the network, accepts the phone's stream
 * and decodes it with the TV's hardware decoder, rendering each frame as soon as it arrives.
 */
class Receiver(
    private val ctx: Context,
    private val deviceName: String,
    private val surfaceProvider: () -> Surface?,
    private val events: Events,
) {
    interface Events {
        fun onConnecting(phone: String, w: Int, h: Int)
        fun onFirstFrame()
        fun onEnded()
    }

    companion object { const val PORT = 8770 }

    @Volatile private var running = false
    private var server: ServerSocket? = null
    private var current: Session? = null
    private var nsd: NsdManager? = null
    private var reg: NsdManager.RegistrationListener? = null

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
        private var video: MediaCodec? = null
        private var audioDec: MediaCodec? = null
        private var track: AudioTrack? = null
        private var written = 0L
        private var firstFrame = false

        fun close() {
            alive = false
            try { sock.close() } catch (_: Exception) { }
        }

        fun run() {
            try {
                sock.tcpNoDelay = true
                sock.receiveBufferSize = 512 * 1024
                val input = DataInputStream(BufferedInputStream(sock.getInputStream(), 256 * 1024))
                val header = JSONObject(readLine(input))
                val w = header.optInt("w", 1920)
                val h = header.optInt("h", 1080)
                events.onConnecting(header.optString("name", "Téléphone"), w, h)

                var surface: Surface? = null
                val deadline = System.currentTimeMillis() + 3000
                while (alive && surface == null && System.currentTimeMillis() < deadline) {
                    surface = surfaceProvider()?.takeIf { it.isValid }
                    if (surface == null) Thread.sleep(20)
                }
                if (surface == null) throw IllegalStateException("no surface")
                val dec = createVideoDecoder(w, h, surface)
                video = dec
                thread(name = "pctv-rx-out") { renderLoop(dec) }

                var waitKey = true
                while (alive) {
                    val type = input.readByte().toInt()
                    val pts = input.readLong()
                    val len = input.readInt()
                    if (len < 0 || len > 16 * 1024 * 1024) throw IllegalStateException("bad packet")
                    val data = ByteArray(len)
                    input.readFully(data)
                    when (type) {
                        0 -> queue(dec, data, 0, MediaCodec.BUFFER_FLAG_CODEC_CONFIG, 100_000)
                        1, 4 -> {
                            val key = type == 4
                            if (waitKey && !key) continue
                            val ok = queue(dec, data, pts, if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0, if (key) 100_000 else 8_000)
                            waitKey = !ok
                        }
                        2 -> setupAudio(data)
                        3 -> playAudio(data, pts)
                    }
                }
            } catch (_: Exception) {
            } finally {
                alive = false
                try { sock.close() } catch (_: Exception) { }
                try { video?.stop() } catch (_: Exception) { }
                try { video?.release() } catch (_: Exception) { }
                try { audioDec?.stop() } catch (_: Exception) { }
                try { audioDec?.release() } catch (_: Exception) { }
                try { track?.stop() } catch (_: Exception) { }
                try { track?.release() } catch (_: Exception) { }
                if (current === this) events.onEnded()
            }
        }

        private fun createVideoDecoder(w: Int, h: Int, surface: Surface): MediaCodec {
            val mime = MediaFormat.MIMETYPE_VIDEO_AVC
            for (attempt in 0..1) {
                val c = MediaCodec.createDecoderByType(mime)
                try {
                    val f = MediaFormat.createVideoFormat(mime, w, h)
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

        private fun queue(c: MediaCodec, data: ByteArray, pts: Long, flags: Int, timeoutUs: Long): Boolean {
            val idx = try { c.dequeueInputBuffer(timeoutUs) } catch (e: Exception) { -1 }
            if (idx < 0) return false
            val b = c.getInputBuffer(idx) ?: return false
            b.clear()
            if (data.size > b.capacity()) { c.queueInputBuffer(idx, 0, 0, pts, 0); return false }
            b.put(data)
            c.queueInputBuffer(idx, 0, data.size, pts, flags)
            return true
        }

        /** Render every decoded frame immediately: no buffering, lowest possible delay. */
        private fun renderLoop(c: MediaCodec) {
            val info = MediaCodec.BufferInfo()
            while (alive) {
                val idx = try { c.dequeueOutputBuffer(info, 10_000) } catch (e: Exception) { break }
                if (idx >= 0) {
                    try { c.releaseOutputBuffer(idx, true) } catch (e: Exception) { break }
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
                    .setBufferSizeInBytes(maxOf(min * 2, 48_000 * 4 / 8))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .setSessionId(AudioManager.AUDIO_SESSION_ID_GENERATE)
                    .build()
                t.play()
                audioDec = d
                track = t
            } catch (_: Exception) { }
        }

        private fun playAudio(data: ByteArray, pts: Long) {
            val d = audioDec ?: return
            val t = track ?: return
            queue(d, data, pts, 0, 5_000)
            val info = MediaCodec.BufferInfo()
            while (true) {
                val o = try { d.dequeueOutputBuffer(info, 0) } catch (e: Exception) { -1 }
                if (o < 0) break
                val ob = d.getOutputBuffer(o)
                if (ob != null && info.size > 0) {
                    val pcm = ByteArray(info.size)
                    ob.position(info.offset); ob.limit(info.offset + info.size); ob.get(pcm)
                    val head = t.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                    val pending = written - head
                    // Keep at most ~120 ms queued so the sound stays in sync with the picture.
                    if (pending < 48_000 * 12 / 100) {
                        val n = t.write(pcm, 0, pcm.size, AudioTrack.WRITE_NON_BLOCKING)
                        if (n > 0) written += n / 4
                    }
                }
                d.releaseOutputBuffer(o, false)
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

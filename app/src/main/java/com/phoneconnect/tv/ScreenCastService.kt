package com.phoneconnect.tv

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display
import android.view.Surface
import org.json.JSONObject
import kotlin.concurrent.thread

/**
 * Captures the phone screen (+ sound), composes a 16:9 picture and sends it either
 * straight to the TV app (direct, ~0.1 s) or as an HLS stream for Google Cast.
 */
class ScreenCastService : Service() {

    companion object {
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        const val EXTRA_HOST = "host"
        const val EXTRA_PORT = "port"
        const val EXTRA_ID = "id"
        const val EXTRA_NAME = "name"
        const val EXTRA_RX = "rx"
        const val EXTRA_HEVC = "hevc"
        const val EXTRA_AVC = "avc"
        const val EXTRA_HZ = "hz"
        const val ACTION_STOP = "com.phoneconnect.tv.STOP"
        private const val CHANNEL = "cast"
        @Volatile var isRunning = false
            private set
    }

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var codec: MediaCodec? = null
    private var encoderSurface: Surface? = null
    private var renderer: GlRenderer? = null
    private var audio: Any? = null
    private var sender: DirectSender? = null
    private var drainThread: Thread? = null
    private var displayListener: DisplayManager.DisplayListener? = null
    private var dpi = 320
    private var curSrc = 0 to 0
    @Volatile private var running = false
    private val main = Handler(Looper.getMainLooper())

    // adaptive bitrate (direct mode)
    private var targetBitrate = 0
    private var currentBitrate = 0
    private var quietSeconds = 0
    private var tvRx = 0
    private var muter: PhoneMuter? = null
    private var tvHevc = ""
    private var tvAvc = ""
    private var tvHz = 60

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            CastManager.stopCasting()
            stopSelf()
            return START_NOT_STICKY
        }
        startInForeground()
        if (running || projection != null) return START_NOT_STICKY

        val code = intent?.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val data: Intent? = intent?.getParcelableExtra(EXTRA_DATA)
        if (code != Activity.RESULT_OK || data == null) {
            stopSelf(); return START_NOT_STICKY
        }
        val host = intent.getStringExtra(EXTRA_HOST)
        val port = intent.getIntExtra(EXTRA_PORT, 0)
        val id = intent.getStringExtra(EXTRA_ID) ?: ""
        val name = intent.getStringExtra(EXTRA_NAME) ?: "TV"
        tvRx = intent.getIntExtra(EXTRA_RX, 0)
        tvHevc = intent.getStringExtra(EXTRA_HEVC) ?: ""
        tvAvc = intent.getStringExtra(EXTRA_AVC) ?: ""
        tvHz = intent.getIntExtra(EXTRA_HZ, 60)
        try {
            Prefs.load(this)
            val mpm = getSystemService(MediaProjectionManager::class.java)
            val mp = mpm.getMediaProjection(code, data) ?: throw IllegalStateException("projection")
            projection = mp
            mp.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { main.post { stopSelf() } }
            }, main)

            if (host != null && port > 0) {
                // Direct link: open the socket first (off the main thread), then start capturing.
                val s = DirectSender(host, port,
                    onClosed = { msg -> main.post { CastManager.directEnded(msg); stopSelf() } },
                    onKey = { action, code -> RemoteInput.handle(this, action, code) })
                sender = s
                thread(name = "pctv-connect") {
                    try {
                        s.connect()
                        try { ColorCalibrator.prepare(this) } catch (_: Exception) { }
                        main.post {
                            if (!isRunning) { s.close(); return@post }
                            try {
                                startCapture(mp, direct = true, deviceName = name)
                                CastManager.directStarted(id, name)
                            } catch (e: Exception) {
                                CastManager.directEnded("Capture impossible : ${e.message}"); stopSelf()
                            }
                        }
                    } catch (e: Exception) {
                        main.post {
                            CastManager.directEnded("Impossible de joindre $name. Vérifiez que l'app est ouverte sur la TV.")
                            stopSelf()
                        }
                    }
                }
            } else {
                StreamServer.start(this)
                thread(name = "pctv-prepare") {
                    try { ColorCalibrator.prepare(this) } catch (_: Exception) { }
                    main.post {
                        if (!isRunning) return@post
                        try { startCapture(mp, direct = false, deviceName = name) } catch (e: Exception) {
                            CastManager.reportError("Capture impossible : ${e.message}"); stopSelf()
                        }
                    }
                }
            }
            isRunning = true
        } catch (e: Exception) {
            CastManager.reportError("Capture d'écran impossible : ${e.message}")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Diffusion vers la TV", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ScreenCastService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_tile)
            .setContentTitle("Diffusion en cours")
            .setContentText("Votre écran est affiché sur la TV")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_tile), "Arrêter", stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(42, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(42, n)
        }
    }

    private fun sourceSize(): Pair<Int, Int> {
        val dm = getSystemService(DisplayManager::class.java)
        val m = DisplayMetrics()
        @Suppress("DEPRECATION")
        dm.getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(m)
        dpi = m.densityDpi
        var w = m.widthPixels
        var h = m.heightPixels
        val long = maxOf(w, h)
        if (long > 3840) {
            val s = 3840.0 / long
            w = (w * s).toInt(); h = (h * s).toInt()
        }
        return (w / 2 * 2) to (h / 2 * 2)
    }

    private fun startCapture(mp: MediaProjection, direct: Boolean, deviceName: String) {
        val preset = Prefs.preset(direct)
        val iFrame = if (direct) 2f else 1f
        val enc = if (direct && tvRx >= 3) negotiate()
            ?: EncoderFactory.create(preset.resIndex, preset.fps, (preset.bitrate * 0.7).toInt(), iFrame, lowLatency = true)
        else if (direct) EncoderFactory.create(preset.resIndex, preset.fps, (preset.bitrate * 0.7).toInt(), iFrame, lowLatency = true)
        else EncoderFactory.create(preset.resIndex, preset.fps, preset.bitrate, iFrame)
        codec = enc.codec
        val surface = enc.codec.createInputSurface()
        encoderSurface = surface
        enc.codec.start()
        targetBitrate = if (direct) maxOf(enc.bitrate, (enc.bitrate / 0.7).toInt()) else enc.bitrate
        currentBitrate = enc.bitrate

        val src = sourceSize()
        curSrc = src
        val r = GlRenderer(surface, enc.width, enc.height, enc.fps, Prefs.portrait, Prefs.landscape == 0, Prefs.colorMode)
        r.setColorCorrection(ColorCalibrator.cached(this, enc.encoderName, enc.mime, enc.colorTags))
        r.start(src.first, src.second)
        renderer = r
        virtualDisplay = mp.createVirtualDisplay(
            "PhoneConnectToTV", src.first, src.second, dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.inputSurface, null, null
        )

        var ac: Any? = null
        if (Prefs.audio && Build.VERSION.SDK_INT >= 29 &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        ) {
            ac = AudioCapture.create(mp)
        }

        val sink: MediaSink = if (direct) {
            val s = sender!!
            s.maxVideoQueue = maxOf(6, enc.fps / 6)
            val vc = try {
                @Suppress("DEPRECATION") packageManager.getPackageInfo(packageName, 0).versionCode.toLong()
            } catch (_: Exception) { 0L }
            val ip = NetUtils.localIp()
            try { StreamServer.start(this) } catch (_: Exception) { }
            val header = JSONObject()
                .put("v", 4).put("remote", true).put("av", Prefs.avOffset).put("w", enc.width).put("h", enc.height).put("fps", enc.fps)
                .put("codec", if (enc.mime == EncoderFactory.HEVC) "hevc" else "avc")
                .put("audio", ac != null).put("name", Build.MODEL ?: "Téléphone")
                .put("vc", vc).put("apk", if (ip != null) "http://$ip:${StreamServer.PORT}/tv.apk" else "")
                .toString()
            s.start(header)
            s
        } else {
            HlsStore.configure(2, 0.0)
            HlsSink(1_000_000L, ac != null)
        }
        if (ac != null && Build.VERSION.SDK_INT >= 29) (ac as AudioCapture).start(sink)
        audio = ac
        // Sound only on the TV: mute the phone (self-checked, restored at the end).
        if (ac != null && Prefs.mutePhone && Build.VERSION.SDK_INT >= 29) {
            muter = PhoneMuter(this) { (audio as? AudioCapture)?.level ?: 0f }.also { it.start() }
        }

        LiveStats.width = enc.width
        LiveStats.height = enc.height
        LiveStats.fps = enc.fps
        LiveStats.audio = ac != null
        LiveStats.kbps = enc.bitrate / 1000
        LiveStats.direct = direct
        LiveStats.codec = enc.codecName

        running = true
        drainThread = thread(name = "pctv-encoder") { drain(enc.codec, sink) }
        if (direct) main.postDelayed(abrTick, 500)

        val dm = getSystemService(DisplayManager::class.java)
        val l = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) {}
            override fun onDisplayRemoved(displayId: Int) {}
            override fun onDisplayChanged(displayId: Int) {
                if (displayId != Display.DEFAULT_DISPLAY || !running) return
                val s = sourceSize()
                if (s != curSrc) {
                    curSrc = s
                    renderer?.setSourceSize(s.first, s.second)
                    try { virtualDisplay?.resize(s.first, s.second, dpi) } catch (_: Exception) { }
                }
            }
        }
        dm.registerDisplayListener(l, main)
        displayListener = l
    }

    /** Max refresh rate of the phone screen (no point capturing 120 i/s on a 60 Hz phone). */
    private fun phoneMaxHz(): Int = try {
        getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
            .supportedModes.maxOf { it.refreshRate }.toInt()
    } catch (e: Exception) { 60 }

    /**
     * Picks the best format that the phone can encode AND the TV can decode and display:
     * HEVC first (better quality per bit), resolution from the setting, 120 i/s only if the
     * phone screen, the encoder, the TV decoder and the TV display all handle it.
     */
    private fun negotiate(): EncoderFactory.Result? {
        val heights = listOf(720, 1080, 1440, 2160)
        val want = Prefs.quality.coerceIn(0, 3)
        val wantFps = if (Prefs.fps120 && phoneMaxHz() >= 100 && tvHz >= 100) 120 else 60
        val codecs = buildList {
            if (tvHevc.isNotEmpty() && EncoderFactory.hasEncoder(EncoderFactory.HEVC)) add(EncoderFactory.HEVC to Caps.parse(tvHevc))
            add(EncoderFactory.AVC to (Caps.parse(tvAvc).ifEmpty { mapOf(720 to 60, 1080 to 60, 1440 to 60) }))
        }
        // When 120 i/s is asked, smoothness wins over resolution; otherwise resolution wins.
        val fpsPasses = if (wantFps == 120) listOf(120, 60) else listOf(60)
        for (fps in fpsPasses) {
            for ((mime, tv) in codecs) {
                for (i in want downTo 0) {
                    val h = heights[i]
                    if (mime == EncoderFactory.AVC && h > 1440) continue // 4K only with HEVC (keeps the Wi‑Fi load sane)
                    val tvFps = tv[h] ?: continue
                    if (tvFps < fps) continue
                    val w = EncoderFactory.SIZES[i].first
                    val br = EncoderFactory.autoBitrate(mime, w, h, fps)
                    EncoderFactory.tryCreate(mime, w, h, fps, (br * 0.7).toInt(), 2f, lowLatency = true)?.let { return it }
                }
            }
        }
        return null
    }

    /**
     * Delay-based adaptive bitrate, every 500 ms: as soon as frames wait too long before leaving
     * the phone, the bitrate drops; it climbs back gently once the network is clear again.
     */
    private var lastSent = 0L
    private val abrTick = object : Runnable {
        override fun run() {
            val s = sender ?: return
            val c = codec ?: return
            if (!running) return
            val congested = s.congestion > 0
            s.congestion = 0
            var nb = currentBitrate
            if (congested) {
                nb = maxOf(2_500_000, (currentBitrate * 0.8).toInt()); quietSeconds = 0
            } else if (s.delayMs < 20) {
                quietSeconds++
                if (quietSeconds >= 6 && currentBitrate < targetBitrate) {
                    nb = minOf(targetBitrate, (currentBitrate * 1.08).toInt()); quietSeconds = 4
                }
            }
            if (nb != currentBitrate) {
                currentBitrate = nb
                try { c.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, nb) }) } catch (_: Exception) { }
            }
            val sent = s.sentBytes
            LiveStats.kbps = ((sent - lastSent) * 8 * 2 / 1000).toInt()
            lastSent = sent
            LiveStats.delayMs = s.delayMs
            LiveStats.rxVersion = s.rxVersion
            renderer?.let { if (it.renderedFps > 0) LiveStats.fps = it.renderedFps }
            main.postDelayed(this, 500)
        }
    }

    private fun drain(c: MediaCodec, sink: MediaSink) {
        val info = MediaCodec.BufferInfo()
        var lastSyncRequest = 0L
        while (running) {
            val idx = try { c.dequeueOutputBuffer(info, 20_000) } catch (e: Exception) { break }
            if (idx >= 0) {
                try {
                    val buf = c.getOutputBuffer(idx)
                    if (buf != null && info.size > 0) {
                        val bytes = ByteArray(info.size)
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        buf.get(bytes)
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                            sink.videoConfig(bytes)
                        } else {
                            val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                            val wantKey = sink.video(bytes, info.presentationTimeUs, key)
                            val now = System.currentTimeMillis()
                            if (wantKey && now - lastSyncRequest > 300) {
                                lastSyncRequest = now
                                c.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
                            }
                        }
                    }
                    c.releaseOutputBuffer(idx, false)
                } catch (e: Exception) {
                    break
                }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            } else if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                try {
                    val f = c.outputFormat
                    val sps = f.getByteBuffer("csd-0")
                    val pps = f.getByteBuffer("csd-1")
                    if (sps != null) {
                        val a = ByteArray(sps.remaining()); sps.get(a)
                        val b = if (pps != null) ByteArray(pps.remaining()).also { pps.get(it) } else ByteArray(0)
                        sink.videoConfig(a + b)
                    }
                } catch (_: Exception) { }
            }
        }
    }

    override fun onDestroy() {
        isRunning = false
        muter?.stop()
        RemoteControlService.instance?.hideCursor()
        main.removeCallbacks(abrTick)
        displayListener?.let { getSystemService(DisplayManager::class.java).unregisterDisplayListener(it) }
        if (Build.VERSION.SDK_INT >= 29) (audio as? AudioCapture)?.stop()
        try { virtualDisplay?.release() } catch (_: Exception) { }
        renderer?.stop()
        running = false
        sender?.close()
        try { drainThread?.join(600) } catch (_: Exception) { }
        try { codec?.stop() } catch (_: Exception) { }
        try { codec?.release() } catch (_: Exception) { }
        try { encoderSurface?.release() } catch (_: Exception) { }
        try { projection?.stop() } catch (_: Exception) { }
        HlsStore.reset()
        CastManager.onScreenCaptureStopped()
        super.onDestroy()
    }
}

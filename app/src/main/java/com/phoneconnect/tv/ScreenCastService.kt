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
import kotlin.concurrent.thread

/** Captures the phone screen (+ sound), composes a 16:9 TV picture and feeds the live stream. */
class ScreenCastService : Service() {

    companion object {
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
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
    private var drainThread: Thread? = null
    private var displayListener: DisplayManager.DisplayListener? = null
    private var dpi = 320
    private var curSrc = 0 to 0
    @Volatile private var running = false
    private val main = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            CastManager.stopCasting()
            stopSelf()
            return START_NOT_STICKY
        }
        startInForeground()
        if (running) return START_NOT_STICKY

        val code = intent?.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val data: Intent? = intent?.getParcelableExtra(EXTRA_DATA)
        if (code != Activity.RESULT_OK || data == null) {
            stopSelf(); return START_NOT_STICKY
        }
        try {
            Prefs.load(this)
            StreamServer.start(this)
            val mpm = getSystemService(MediaProjectionManager::class.java)
            val mp = mpm.getMediaProjection(code, data) ?: throw IllegalStateException("projection null")
            projection = mp
            mp.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { main.post { stopSelf() } }
            }, main)
            startCapture(mp)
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
            .setContentTitle("En direct sur la TV")
            .setContentText("Votre écran est diffusé · touchez Arrêter pour couper")
            .setContentIntent(open)
            .setOngoing(true)
            .setColor(0xFF4F8BFF.toInt())
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_tile), "Arrêter", stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(42, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(42, n)
        }
    }

    /** Current phone screen size (follows rotation), capped for the GPU. */
    private fun sourceSize(): Pair<Int, Int> {
        val dm = getSystemService(DisplayManager::class.java)
        val m = DisplayMetrics()
        @Suppress("DEPRECATION")
        dm.getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(m)
        dpi = m.densityDpi
        var w = m.widthPixels
        var h = m.heightPixels
        val long = maxOf(w, h)
        if (long > 2560) {
            val s = 2560.0 / long
            w = (w * s).toInt(); h = (h * s).toInt()
        }
        return (w / 2 * 2) to (h / 2 * 2)
    }

    private fun startCapture(mp: MediaProjection) {
        val segUs = Prefs.segmentUs()
        val enc = EncoderFactory.create(Prefs.resolution, Prefs.fpsValue(), Prefs.fixedBitrate(), segUs / 1_000_000f)
        codec = enc.codec
        val surface = enc.codec.createInputSurface()
        encoderSurface = surface
        enc.codec.start()

        val src = sourceSize()
        curSrc = src
        val r = GlRenderer(surface, enc.width, enc.height, enc.fps, Prefs.portrait)
        r.start(src.first, src.second)
        renderer = r
        virtualDisplay = mp.createVirtualDisplay(
            "PhoneConnectToTV", src.first, src.second, dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.inputSurface, null, null
        )

        // Sound on the TV (Android 10+)
        var ac: Any? = null
        if (Prefs.audio && Build.VERSION.SDK_INT >= 29 &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        ) {
            ac = AudioCapture.create(mp)
        }
        val segmenter = HlsSegmenter(segUs, ac != null)
        HlsStore.configure(Prefs.targetDuration(), Prefs.holdBackSec())
        if (ac != null && Build.VERSION.SDK_INT >= 29) (ac as AudioCapture).start(segmenter)
        audio = ac

        LiveStats.width = enc.width
        LiveStats.height = enc.height
        LiveStats.fps = enc.fps
        LiveStats.audio = ac != null
        LiveStats.profile = enc.profile
        LiveStats.kbps = enc.bitrate / 1000

        running = true
        drainThread = thread(name = "pctv-encoder") { drain(enc.codec, segmenter) }

        // Follow phone rotation: landscape fills the TV, portrait gets the blurred background.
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

    private fun drain(c: MediaCodec, segmenter: HlsSegmenter) {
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
                            segmenter.setConfig(bytes)
                        } else {
                            val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                            val wantKey = segmenter.addVideo(bytes, info.presentationTimeUs, key)
                            val now = System.currentTimeMillis()
                            if (wantKey && now - lastSyncRequest > 250) {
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
                    if (sps != null && pps != null) {
                        val a = ByteArray(sps.remaining()); sps.get(a)
                        val b = ByteArray(pps.remaining()); pps.get(b)
                        segmenter.setConfig(a + b)
                    }
                } catch (_: Exception) { }
            }
        }
    }

    override fun onDestroy() {
        isRunning = false
        displayListener?.let { getSystemService(DisplayManager::class.java).unregisterDisplayListener(it) }
        if (Build.VERSION.SDK_INT >= 29) (audio as? AudioCapture)?.stop()
        try { virtualDisplay?.release() } catch (_: Exception) { }
        renderer?.stop()
        running = false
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

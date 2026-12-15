package com.phoneconnect.tv

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

/**
 * Lets the TV remote drive the phone: a pointer appears on the phone screen (and so on the TV),
 * arrows move it, OK taps, long OK = long press, Back = back, CH+/CH− = scroll.
 * Uses Android's accessibility gestures — the only official way for an app to tap the screen.
 */
class RemoteControlService : AccessibilityService() {

    companion object {
        @Volatile var instance: RemoteControlService? = null
            private set

        fun isEnabled(ctx: Context): Boolean {
            val enabled = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            val me = ComponentName(ctx, RemoteControlService::class.java).flattenToString()
            return enabled.split(':').any { it.equals(me, ignoreCase = true) }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var cursorView: View? = null
    private var params: WindowManager.LayoutParams? = null
    private var x = -1f
    private var y = -1f
    private var dirX = 0
    private var dirY = 0
    private var moveStart = 0L
    private var lastFrame = 0L
    private var okDownAt = 0L
    private var longDone = false
    private var lastEdgeScroll = 0L

    override fun onServiceConnected() { instance = this }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onDestroy() { hideCursor(); instance = null; super.onDestroy() }

    private fun dp(v: Float) = v * resources.displayMetrics.density

    private fun screen(): Pair<Int, Int> {
        val wm = getSystemService(WindowManager::class.java)
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.currentWindowMetrics.bounds; b.width() to b.height()
        } else {
            val m = DisplayMetrics()
            @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(m); m.widthPixels to m.heightPixels
        }
    }

    /** Called on the main thread for each key forwarded by the TV. */
    fun onKey(code: Int, down: Boolean) {
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                showCursor()
                val dx = when (code) { KeyEvent.KEYCODE_DPAD_LEFT -> -1; KeyEvent.KEYCODE_DPAD_RIGHT -> 1; else -> 0 }
                val dy = when (code) { KeyEvent.KEYCODE_DPAD_UP -> -1; KeyEvent.KEYCODE_DPAD_DOWN -> 1; else -> 0 }
                if (down) {
                    if (dx != 0) dirX = dx
                    if (dy != 0) dirY = dy
                    if (moveStart == 0L) { moveStart = System.nanoTime(); lastFrame = moveStart; main.post(mover) }
                } else {
                    if (dx != 0 && dirX == dx) dirX = 0
                    if (dy != 0 && dirY == dy) dirY = 0
                }
                main.removeCallbacks(safetyStop); main.postDelayed(safetyStop, 2500)
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                showCursor()
                if (down) {
                    if (okDownAt == 0L) {
                        okDownAt = System.currentTimeMillis(); longDone = false
                        main.postDelayed(longPress, 550)
                    }
                } else {
                    main.removeCallbacks(longPress)
                    if (!longDone) tap(x, y, 40)
                    okDownAt = 0L
                }
            }
            KeyEvent.KEYCODE_BACK -> if (!down) performGlobalAction(GLOBAL_ACTION_BACK)
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_HOME -> if (!down) performGlobalAction(GLOBAL_ACTION_HOME)
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> if (down) scroll(-1)
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> if (down) scroll(1)
        }
    }

    private val safetyStop = Runnable { dirX = 0; dirY = 0 }

    private val longPress = Runnable {
        longDone = true
        tap(x, y, 700)
    }

    /** Smooth movement at display rate, accelerating the longer the arrow is held. */
    private val mover = object : Runnable {
        override fun run() {
            if (dirX == 0 && dirY == 0) { moveStart = 0L; return }
            val now = System.nanoTime()
            val dt = (now - lastFrame) / 1e9f
            lastFrame = now
            val held = (now - moveStart) / 1e9f
            val speed = dp(280f + minOf(held, 1.2f) * 900f) // px/s
            val (w, h) = screen()
            val nx = (x + dirX * speed * dt).coerceIn(0f, w - 1f)
            val ny = (y + dirY * speed * dt).coerceIn(0f, h - 1f)
            // Pushing against the top/bottom edge scrolls the page.
            if (dirY != 0 && (ny <= 0f || ny >= h - 1f) && System.currentTimeMillis() - lastEdgeScroll > 450) {
                lastEdgeScroll = System.currentTimeMillis(); scroll(dirY)
            }
            x = nx; y = ny
            updateCursor()
            main.postDelayed(this, 16)
        }
    }

    private fun tap(px: Float, py: Float, durationMs: Long) {
        val path = Path().apply { moveTo(px, py) }
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, durationMs)).build()
        try { dispatchGesture(g, null, null) } catch (_: Exception) { }
    }

    private fun scroll(direction: Int) {
        val (w, h) = screen()
        val cx = if (x >= 0) x else w / 2f
        val from = h * 0.6f
        val to = h * 0.6f - direction * h * 0.35f
        val path = Path().apply { moveTo(cx, from); lineTo(cx, to) }
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 220)).build()
        try { dispatchGesture(g, null, null) } catch (_: Exception) { }
    }

    private fun showCursor() {
        main.removeCallbacks(hideLater)
        main.postDelayed(hideLater, 5000)
        if (cursorView != null) return
        val (w, h) = screen()
        if (x < 0) { x = w / 2f; y = h / 2f }
        val size = dp(30f).toInt()
        val v = object : View(this) {
            private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
            private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF111111.toInt(); style = Paint.Style.STROKE; strokeWidth = dp(1.6f); strokeJoin = Paint.Join.ROUND
            }
            override fun onDraw(c: Canvas) {
                val s = width.toFloat()
                val p = Path().apply {
                    moveTo(s * 0.08f, s * 0.05f); lineTo(s * 0.08f, s * 0.82f); lineTo(s * 0.3f, s * 0.62f)
                    lineTo(s * 0.46f, s * 0.95f); lineTo(s * 0.6f, s * 0.88f); lineTo(s * 0.45f, s * 0.57f)
                    lineTo(s * 0.74f, s * 0.57f); close()
                }
                c.drawPath(p, fill); c.drawPath(p, edge)
            }
        }
        val lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        val startX = x.toInt(); val startY = y.toInt()
        lp.gravity = Gravity.TOP or Gravity.START
        lp.x = startX; lp.y = startY
        try {
            getSystemService(WindowManager::class.java).addView(v, lp)
            cursorView = v; params = lp
        } catch (_: Exception) { }
    }

    private fun updateCursor() {
        val v = cursorView ?: return
        val lp = params ?: return
        lp.x = x.toInt(); lp.y = y.toInt()
        try { getSystemService(WindowManager::class.java).updateViewLayout(v, lp) } catch (_: Exception) { }
        main.removeCallbacks(hideLater)
        main.postDelayed(hideLater, 5000)
    }

    private val hideLater = Runnable { hideCursor() }

    fun hideCursor() {
        val v = cursorView ?: return
        try { getSystemService(WindowManager::class.java).removeView(v) } catch (_: Exception) { }
        cursorView = null
    }
}

/** Routes keys received from the TV. Media keys work even without the accessibility permission. */
object RemoteInput {
    private val main = Handler(Looper.getMainLooper())

    fun handle(ctx: Context, action: String, code: Int) {
        val down = action == "down"
        when (code) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE,
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS,
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_STOP -> {
                val am = ctx.getSystemService(android.media.AudioManager::class.java)
                main.post {
                    try { am.dispatchMediaKeyEvent(KeyEvent(if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP, code)) } catch (_: Exception) { }
                }
            }
            else -> main.post { RemoteControlService.instance?.onKey(code, down) }
        }
    }
}

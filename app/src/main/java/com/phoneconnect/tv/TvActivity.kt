package com.phoneconnect.tv

import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView

/** TV side: waits for the phone and shows its screen full-screen with minimal delay. */
class TvActivity : ComponentActivity() {

    private var phase by mutableIntStateOf(0) // 0 waiting, 1 connecting, 2 streaming
    private var phone by mutableStateOf("")
    private var updateUrl by mutableStateOf<String?>(null)
    private var updateState by mutableStateOf("")
    @Volatile private var surface: Surface? = null
    private var receiver: Receiver? = null

    private var surfaceView: SurfaceView? = null

    @Suppress("DEPRECATION")
    private fun currentDisplay(): android.view.Display? =
        if (Build.VERSION.SDK_INT >= 30) display else windowManager.defaultDisplay

    /** Highest refresh rate available at the TV's current resolution. */
    private fun maxHz(): Int = try {
        val d = currentDisplay()!!
        val cur = d.mode
        d.supportedModes.filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
            .maxOf { it.refreshRate }.toInt()
    } catch (e: Exception) { 60 }

    /**
     * Matches the TV's refresh rate to the stream (e.g. a TV left at 50 Hz shows a 60 i/s stream
     * with judder; 120 i/s needs a 120 Hz mode). Only switches when needed (it can blink once).
     */
    private fun applyFrameRate(fps: Int) {
        try {
            val d = currentDisplay() ?: return
            val cur = d.mode
            val same = d.supportedModes.filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
            fun fits(rate: Float) = kotlin.math.abs(rate - fps) < 1f || kotlin.math.abs(rate - fps * 2) < 1f
            if (fits(cur.refreshRate)) return
            val best = same.filter { kotlin.math.abs(it.refreshRate - fps) < 1f }.firstOrNull()
                ?: same.filter { kotlin.math.abs(it.refreshRate - fps * 2) < 1f }.firstOrNull() ?: return
            window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId }
            if (Build.VERSION.SDK_INT >= 30) {
                surfaceView?.holder?.surface?.let { if (it.isValid) it.setFrameRate(fps.toFloat(), Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE) }
            }
        } catch (_: Exception) { }
    }

    private fun restoreFrameRate() {
        try {
            if (window.attributes.preferredDisplayModeId != 0) {
                window.attributes = window.attributes.apply { preferredDisplayModeId = 0 }
            }
        } catch (_: Exception) { }
    }

    private val tvName: String by lazy {
        (try { Settings.Global.getString(contentResolver, Settings.Global.DEVICE_NAME) } catch (_: Exception) { null })
            ?.takeIf { it.isNotBlank() } ?: Build.MODEL ?: "TV"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            BrandTheme {
                Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black)) {
                    AndroidView(
                        factory = { ctx ->
                            SurfaceView(ctx).also { surfaceView = it }.apply {
                                holder.addCallback(object : SurfaceHolder.Callback {
                                    override fun surfaceCreated(h: SurfaceHolder) { surface = h.surface }
                                    override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) { surface = h.surface }
                                    override fun surfaceDestroyed(h: SurfaceHolder) { surface = null }
                                })
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                    AnimatedVisibility(phase != 2, enter = fadeIn(tween(250)), exit = fadeOut(tween(250))) {
                        TvIdle(tvName, NetUtils.localIp(), phase, phone, updateUrl, updateState) {
                            val u = updateUrl ?: return@TvIdle
                            updateState = "Téléchargement…"
                            SelfUpdate.install(this@TvActivity, u) { msg -> runOnUiThread { updateState = msg } }
                        }
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val r = Receiver(this, tvName, { surface }, object : Receiver.Events {
            override fun onConnecting(phone: String, w: Int, h: Int) = runOnUiThread { this@TvActivity.phone = phone; phase = 1 }
            override fun onFirstFrame() = runOnUiThread { phase = 2 }
            override fun onEnded() = runOnUiThread { phase = 0; restoreFrameRate() }
            override fun onFormat(w: Int, h: Int, fps: Int) = runOnUiThread { applyFrameRate(fps) }
            override fun onUpdateAvailable(url: String) = runOnUiThread { updateUrl = url; updateState = "" }
        }, maxHz())
        r.start()
        receiver = r
    }

    private var backDownAt = 0L

    /**
     * While streaming, the TV remote drives the phone: arrows, OK, Back, Menu, CH+/CH−, media keys.
     * Volume/Home/Power keep their normal TV behaviour. Hold Back 2 s to end the stream from the TV.
     */
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        val r = receiver
        if (phase == 2 && r != null && r.remoteActive) {
            val code = event.keyCode
            val forwarded = when (code) {
                android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN,
                android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_DPAD_RIGHT,
                android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER,
                android.view.KeyEvent.KEYCODE_NUMPAD_ENTER, android.view.KeyEvent.KEYCODE_MENU,
                android.view.KeyEvent.KEYCODE_CHANNEL_UP, android.view.KeyEvent.KEYCODE_CHANNEL_DOWN,
                android.view.KeyEvent.KEYCODE_PAGE_UP, android.view.KeyEvent.KEYCODE_PAGE_DOWN,
                android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, android.view.KeyEvent.KEYCODE_MEDIA_PLAY,
                android.view.KeyEvent.KEYCODE_MEDIA_PAUSE, android.view.KeyEvent.KEYCODE_MEDIA_NEXT,
                android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS, android.view.KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
                android.view.KeyEvent.KEYCODE_MEDIA_REWIND, android.view.KeyEvent.KEYCODE_MEDIA_STOP -> true
                else -> false
            }
            if (forwarded) {
                if (event.repeatCount == 0) r.sendKey(event.action == android.view.KeyEvent.ACTION_DOWN, code)
                return true
            }
            if (code == android.view.KeyEvent.KEYCODE_BACK) {
                if (event.action == android.view.KeyEvent.ACTION_DOWN) {
                    if (event.repeatCount == 0) backDownAt = System.currentTimeMillis()
                    else if (System.currentTimeMillis() - backDownAt > 2000 && backDownAt != 0L) {
                        backDownAt = 0L; r.disconnect()
                    }
                } else if (event.action == android.view.KeyEvent.ACTION_UP && backDownAt != 0L) {
                    backDownAt = 0L
                    r.sendKey(true, code); r.sendKey(false, code)
                }
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onStop() {
        restoreFrameRate()
        receiver?.stop()
        receiver = null
        phase = 0
        super.onStop()
    }
}

@Composable
private fun TvIdle(name: String, ip: String?, phase: Int, phone: String, updateUrl: String?, updateState: String, onUpdate: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Brand.Bg).padding(horizontal = 64.dp, vertical = 48.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.align(Alignment.TopStart)) {
            AppBadge(36.dp)
            Spacer(Modifier.width(12.dp))
            Text("Phone Connect", style = Type.Title.copy(fontSize = 18.sp))
        }
        Column(Modifier.align(Alignment.CenterStart).fillMaxWidth(0.62f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (phase == 1) {
                    CircularProgressIndicator(Modifier.size(12.dp), color = Brand.Ink2, strokeWidth = 1.5.dp)
                } else {
                    val t = rememberInfiniteTransition(label = "wait")
                    val a by t.animateFloat(0.35f, 1f, infiniteRepeatable(tween(1100), RepeatMode.Reverse), label = "a")
                    Box(Modifier.size(8.dp).clip(CircleShape).background(Brand.Ok.copy(alpha = a)))
                }
                Spacer(Modifier.width(10.dp))
                Text(if (phase == 1) "CONNEXION" else "EN ATTENTE", style = Type.Overline.copy(fontSize = 12.sp))
            }
            Spacer(Modifier.height(14.dp))
            Text(
                if (phase == 1) "Connexion de $phone…" else "Prêt à recevoir",
                style = Type.Display.copy(fontSize = 44.sp, lineHeight = 52.sp)
            )
            Spacer(Modifier.height(10.dp))
            Text(name, style = Type.Body.copy(fontSize = 20.sp, lineHeight = 28.sp))
        }
        Column(Modifier.align(Alignment.CenterEnd).width(300.dp)) {
            TvStep(1, "Ouvrez Phone Connect sur votre téléphone")
            Spacer(Modifier.height(12.dp))
            TvStep(2, "Choisissez « $name »")
            Spacer(Modifier.height(12.dp))
            TvStep(3, "Touchez Connecter")
        }
        if (updateUrl != null && phase == 0) {
            val focus = remember { FocusRequester() }
            LaunchedEffect(updateUrl) { try { focus.requestFocus() } catch (_: Exception) { } }
            var focused by remember { mutableStateOf(false) }
            Row(
                Modifier.align(Alignment.BottomEnd).clip(RoundedCornerShape(12.dp))
                    .background(if (focused) Brand.Ink else Brand.Surface)
                    .border(1.dp, Brand.Line, RoundedCornerShape(12.dp))
                    .focusRequester(focus)
                    .onFocusChanged { focused = it.isFocused }
                    .clickable { onUpdate() }
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(Brand.Signal))
                Spacer(Modifier.width(10.dp))
                Text(
                    updateState.ifEmpty { "Nouvelle version disponible · OK pour mettre à jour" },
                    style = Type.Meta.copy(fontSize = 14.sp, color = if (focused) Brand.Bg else Brand.Ink)
                )
            }
        }
        Text(
            "Liaison directe" + (if (ip != null) "  ·  $ip" else "") + "  ·  Laissez cette application ouverte",
            style = Type.Meta.copy(fontSize = 13.sp), modifier = Modifier.align(Alignment.BottomStart)
        )
    }
}

@Composable
private fun TvStep(n: Int, text: String) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Brand.Surface)
            .border(1.dp, Brand.Line, RoundedCornerShape(12.dp)).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(26.dp).clip(CircleShape).border(1.dp, Brand.Line, CircleShape), contentAlignment = Alignment.Center) {
            Text("$n", style = Type.Meta.copy(color = Brand.Ink))
        }
        Spacer(Modifier.width(14.dp))
        Text(text, style = Type.Body.copy(color = Brand.Ink, fontSize = 15.sp))
    }
}

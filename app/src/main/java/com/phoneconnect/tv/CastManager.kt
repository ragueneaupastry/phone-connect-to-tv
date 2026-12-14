package com.phoneconnect.tv

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.CastStatusCodes
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener

enum class CastState { IDLE, CONNECTING, CASTING, ERROR }

data class TvDevice(val id: String, val name: String, val description: String)

/** Discovers Google Cast devices (Google TV, Chromecast, TV with Chromecast built-in) and drives the session. */
object CastManager {
    val devices = mutableStateListOf<TvDevice>()
    var state by mutableStateOf(CastState.IDLE)
    var message by mutableStateOf("")
    var connectedId by mutableStateOf<String?>(null)
    var connectedName by mutableStateOf<String?>(null)
    var castAvailable by mutableStateOf(true)
    var lastDeviceId by mutableStateOf<String?>(null)
    var screenMode by mutableStateOf(false)
    var castStartMs by mutableStateOf(0L)

    private data class Pending(val url: String, val mime: String, val title: String, val live: Boolean)

    private lateinit var appCtx: Context
    private var router: MediaRouter? = null
    private var castContext: CastContext? = null
    private val selector: MediaRouteSelector = MediaRouteSelector.Builder()
        .addControlCategory(
            CastMediaControlIntent.categoryForCast(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID)
        ).build()
    private val main = Handler(Looper.getMainLooper())
    private var pending: Pending? = null
    private var pendingDeviceId: String? = null
    private var waitTries = 0

    fun init(ctx: Context) {
        if (::appCtx.isInitialized) return
        appCtx = ctx.applicationContext
        lastDeviceId = appCtx.getSharedPreferences("pctv", Context.MODE_PRIVATE).getString("last", null)
        router = MediaRouter.getInstance(appCtx)
        castContext = try {
            @Suppress("DEPRECATION")
            CastContext.getSharedInstance(appCtx)
        } catch (e: Exception) {
            castAvailable = false
            message = "Les services Google Play (Cast) ne sont pas disponibles sur ce téléphone."
            null
        }
        castContext?.sessionManager?.addSessionManagerListener(sessionListener, CastSession::class.java)
        val current = castContext?.sessionManager?.currentCastSession
        if (current != null && current.isConnected) {
            connectedName = current.castDevice?.friendlyName
            state = CastState.CASTING
        }
    }

    private val routerCallback = object : MediaRouter.Callback() {
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
        override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
    }

    fun startDiscovery() {
        val r = router ?: return
        r.addCallback(
            selector, routerCallback,
            MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN or MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY
        )
        refresh()
    }

    fun stopDiscovery() {
        router?.removeCallback(routerCallback)
    }

    fun restartDiscovery() {
        stopDiscovery()
        devices.clear()
        startDiscovery()
    }

    fun refresh() {
        val r = router ?: return
        val list = r.routes
            .filter { !it.isDefault && !it.isBluetooth && it.isEnabled && it.matchesSelector(selector) }
            .map { TvDevice(it.id, it.name, it.description ?: "Google Cast") }
            .sortedByDescending { it.id == lastDeviceId }
        devices.clear()
        devices.addAll(list)
        r.routes.firstOrNull { it.isSelected && it.matchesSelector(selector) }?.let {
            connectedId = it.id
        }
    }

    fun rememberDevice(id: String) {
        if (!::appCtx.isInitialized) return
        lastDeviceId = id
        appCtx.getSharedPreferences("pctv", Context.MODE_PRIVATE).edit().putString("last", id).apply()
    }

    fun reportError(msg: String) {
        main.post {
            state = CastState.ERROR
            message = msg
        }
    }

    /** Connects to the TV (one click) and plays the given URL on it. */
    fun castTo(deviceId: String, url: String, mime: String, title: String, live: Boolean) {
        val r = router ?: return reportError("Cast indisponible")
        val route = r.routes.firstOrNull { it.id == deviceId }
            ?: return reportError("La TV n'est plus visible. Touchez « Actualiser ».")
        rememberDevice(deviceId)
        screenMode = live
        pending = Pending(url, mime, title, live)
        pendingDeviceId = deviceId
        waitTries = 0
        state = CastState.CONNECTING
        message = "Connexion à ${route.name}…"
        connectedName = route.name

        val session = castContext?.sessionManager?.currentCastSession
        if (session != null && session.isConnected && route.isSelected) {
            loadPending(session)
        } else {
            route.select()
        }
        main.removeCallbacks(timeout)
        main.postDelayed(timeout, 30_000)
    }

    private val timeout = Runnable {
        if (state == CastState.CONNECTING) {
            state = CastState.ERROR
            message = "La TV ne répond pas. Vérifiez que le téléphone et la TV sont sur la même box " +
                "(pas de Wi‑Fi invité, VPN coupé), puis réessayez."
        }
    }

    private fun loadPending(session: CastSession) {
        val p = pending ?: return
        if (p.live && !HlsStore.isReady()) {
            if (waitTries++ < 40) {
                message = "Préparation de l'image…"
                main.postDelayed({ loadPending(session) }, 250)
                return
            }
        }
        val type = when {
            p.mime.startsWith("image") -> MediaMetadata.MEDIA_TYPE_PHOTO
            p.mime.startsWith("audio") -> MediaMetadata.MEDIA_TYPE_MUSIC_TRACK
            else -> MediaMetadata.MEDIA_TYPE_MOVIE
        }
        val builder = MediaInfo.Builder(p.url)
            .setContentType(p.mime)
            .setStreamType(if (p.live) MediaInfo.STREAM_TYPE_LIVE else MediaInfo.STREAM_TYPE_BUFFERED)
        // "Cinema" mode: no title / metadata so the TV shows only the picture.
        if (!p.live) {
            builder.setMetadata(MediaMetadata(type).apply { putString(MediaMetadata.KEY_TITLE, p.title) })
        }
        val info = builder.build()
        val req = MediaLoadRequestData.Builder().setMediaInfo(info).setAutoplay(true).build()
        val client = session.remoteMediaClient ?: return reportError("Session Cast invalide, réessayez.")
        message = "Lancement sur la TV…"
        client.load(req).setResultCallback { result ->
            main.removeCallbacks(timeout)
            if (result.status.isSuccess) {
                state = CastState.CASTING
                castStartMs = System.currentTimeMillis()
                message = if (p.live) "Votre écran est affiché sur la TV" else "Lecture sur la TV : ${p.title}"
            } else {
                state = CastState.ERROR
                message = "La TV a refusé le flux (${CastStatusCodes.getStatusCodeString(result.status.statusCode)}). " +
                    "Vérifiez que le téléphone et la TV sont sur le même réseau."
            }
        }
        pending = null
    }

    private val sessionListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarting(session: CastSession) {}
        override fun onSessionStarted(session: CastSession, sessionId: String) {
            connectedName = session.castDevice?.friendlyName ?: connectedName
            connectedId = pendingDeviceId
            loadPending(session)
        }
        override fun onSessionStartFailed(session: CastSession, error: Int) {
            main.removeCallbacks(timeout)
            state = CastState.ERROR
            message = "Connexion impossible (${CastStatusCodes.getStatusCodeString(error)}). " +
                "Allumez la TV, vérifiez qu'elle est sur la même box que le téléphone et réessayez."
            stopScreenService()
        }
        override fun onSessionEnding(session: CastSession) {}
        override fun onSessionEnded(session: CastSession, error: Int) {
            main.removeCallbacks(timeout)
            if (state != CastState.ERROR) {
                state = CastState.IDLE
                message = ""
            }
            connectedId = null
            stopScreenService()
        }
        override fun onSessionResuming(session: CastSession, sessionId: String) {}
        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) {
            connectedName = session.castDevice?.friendlyName
            if (pending != null) loadPending(session) else {
                state = CastState.CASTING
                if (castStartMs == 0L) castStartMs = System.currentTimeMillis()
            }
        }
        override fun onSessionResumeFailed(session: CastSession, error: Int) {
            state = CastState.IDLE
        }
        override fun onSessionSuspended(session: CastSession, reason: Int) {}
    }

    private fun stopScreenService() {
        if (ScreenCastService.isRunning) {
            appCtx.stopService(Intent(appCtx, ScreenCastService::class.java))
        }
    }

    /** Called by the service when the screen capture ends (user stopped it from the notification / system). */
    fun onScreenCaptureStopped() {
        main.post {
            if (screenMode && (state == CastState.CASTING || state == CastState.CONNECTING)) stopCasting()
        }
    }

    /** Direct link to the TV app. */
    fun directConnecting(id: String, name: String) {
        rememberDevice(id)
        screenMode = true
        connectedName = name
        state = CastState.CONNECTING
        message = "Connexion à $name…"
    }

    fun directStarted(id: String, name: String) {
        state = CastState.CASTING
        connectedId = id
        connectedName = name
        castStartMs = System.currentTimeMillis()
        message = ""
    }

    fun directEnded(err: String?) {
        if (state == CastState.IDLE) return
        state = if (err != null) CastState.ERROR else CastState.IDLE
        message = err ?: ""
        connectedId = null
    }

    fun stopCasting() {
        main.post {
            pending = null
            main.removeCallbacks(timeout)
            try {
                castContext?.sessionManager?.currentCastSession?.remoteMediaClient?.stop()
            } catch (_: Exception) { }
            castContext?.sessionManager?.endCurrentSession(true)
            router?.let { it.selectRoute(it.defaultRoute) }
            stopScreenService()
            state = CastState.IDLE
            message = ""
            connectedId = null
        }
    }
}

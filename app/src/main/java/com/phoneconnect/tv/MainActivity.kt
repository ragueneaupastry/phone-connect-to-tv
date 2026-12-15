package com.phoneconnect.tv

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen

class MainActivity : ComponentActivity() {

    companion object { const val EXTRA_AUTO = "auto" }

    private var pending: ScreenItem? = null
    private var autoRequested by mutableStateOf(false)
    private var autoDone = false

    private val projectionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
            onProjectionResult(res.resultCode, res.data)
        }

    private val permsLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { launchProjection() }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        // Opened on a TV (e.g. right after installing from Downloader): show the receiver.
        if (packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)) {
            startActivity(Intent(this, TvActivity::class.java))
            finish()
            return
        }
        Prefs.load(this)
        CastManager.init(this)
        if (!ScreenCastService.isRunning) PhoneMuter.restoreIfNeeded(this)
        autoRequested = intent?.getBooleanExtra(EXTRA_AUTO, false) == true

        val actions = UiActions(
            connect = ::connect,
            stop = { CastManager.stopCasting() },
            refresh = { CastManager.restartDiscovery(); TvAppDiscovery.restart(this) },
            wifiOk = { NetUtils.isOnWifi(this) },
            vpnOn = { NetUtils.usesVpn(this) },
            apkUrl = {
                val ip = NetUtils.localIp()
                if (ip == null) null else try {
                    StreamServer.start(this); "http://$ip:${StreamServer.PORT}"
                } catch (e: Exception) { null }
            },
            openUrl = { url -> try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Exception) { } },
            version = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "" } catch (_: Exception) { "" },
            openAccessibility = {
                try { startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (_: Exception) { }
            },
            openAppInfo = {
                try {
                    startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                } catch (_: Exception) { }
            },
            remoteEnabled = { RemoteControlService.isEnabled(this) },
        )
        setContent {
            val live = CastManager.state == CastState.CASTING
            DisposableEffect(live, Prefs.keepScreenOn) {
                if (live && Prefs.keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                onDispose { }
            }
            val screens = currentScreens()
            LaunchedEffect(screens.size, autoRequested) {
                val last = CastManager.lastDeviceId
                val target = screens.firstOrNull { it.id == last }
                if (!autoDone && (autoRequested || Prefs.autoConnect) && target != null &&
                    CastManager.state != CastState.CASTING && CastManager.state != CastState.CONNECTING
                ) {
                    autoDone = true
                    connect(target)
                }
            }
            AppRoot(actions)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_AUTO, false)) {
            autoDone = false
            autoRequested = !autoRequested
        }
    }

    override fun onStart() {
        super.onStart()
        if (isFinishing) return
        CastManager.startDiscovery()
        TvAppDiscovery.start(this)
        // Lets the TV app download its updates from this phone.
        try { StreamServer.start(this) } catch (_: Exception) { }
    }

    override fun onStop() {
        CastManager.stopDiscovery()
        TvAppDiscovery.stop()
        super.onStop()
    }

    private fun connect(target: ScreenItem) {
        if (NetUtils.localIp() == null) {
            CastManager.reportError("Votre téléphone n'est pas connecté au Wi‑Fi. Connectez-le au Wi‑Fi de la box où est branchée la TV.")
            return
        }
        pending = target
        val perms = mutableListOf<String>()
        if (Prefs.audio && Build.VERSION.SDK_INT >= 29 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) perms += Manifest.permission.RECORD_AUDIO
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) perms += Manifest.permission.POST_NOTIFICATIONS
        if (perms.isNotEmpty()) permsLauncher.launch(perms.toTypedArray()) else launchProjection()
    }

    private fun launchProjection() {
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val intent = if (Build.VERSION.SDK_INT >= 34) {
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            mpm.createScreenCaptureIntent()
        }
        projectionLauncher.launch(intent)
    }

    private fun onProjectionResult(code: Int, data: Intent?) {
        val target = pending ?: return
        pending = null
        if (code != Activity.RESULT_OK || data == null) {
            CastManager.reportError("Autorisation refusée. Touchez « Connecter » puis « Démarrer ».")
            return
        }
        if (ScreenCastService.isRunning) stopService(Intent(this, ScreenCastService::class.java))
        HlsStore.reset()
        val svc = Intent(this, ScreenCastService::class.java)
            .putExtra(ScreenCastService.EXTRA_CODE, code)
            .putExtra(ScreenCastService.EXTRA_DATA, data)
            .putExtra(ScreenCastService.EXTRA_ID, target.id)
            .putExtra(ScreenCastService.EXTRA_NAME, target.name)
        if (target.direct) {
            svc.putExtra(ScreenCastService.EXTRA_HOST, target.host).putExtra(ScreenCastService.EXTRA_PORT, target.port)
            target.tv?.let { tv ->
                svc.putExtra(ScreenCastService.EXTRA_RX, tv.rx)
                    .putExtra(ScreenCastService.EXTRA_HEVC, tv.hevc)
                    .putExtra(ScreenCastService.EXTRA_AVC, tv.avc)
                    .putExtra(ScreenCastService.EXTRA_HZ, tv.hz)
            }
            CastManager.directConnecting(target.id, target.name)
            ContextCompat.startForegroundService(this, svc)
        } else {
            val ip = NetUtils.localIp() ?: return CastManager.reportError("Pas de connexion Wi‑Fi.")
            ContextCompat.startForegroundService(this, svc)
            CastManager.castTo(target.id, "http://$ip:${StreamServer.PORT}/live.m3u8", "application/x-mpegurl",
                "Écran de mon téléphone", live = true)
        }
    }
}

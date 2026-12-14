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
import android.provider.OpenableColumns
import android.provider.Settings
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

    private var pendingScreenDevice: String? = null
    private var pendingFileDevice: String? = null
    private var autoRequested by mutableStateOf(false)
    private var autoDone = false

    private val projectionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
            onProjectionResult(res.resultCode, res.data)
        }

    private val fileLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) onFilePicked(uri)
        }

    private val notifLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val audioLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) LiveStats.audio = false
            launchProjection()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        Prefs.load(this)
        CastManager.init(this)
        autoRequested = intent?.getBooleanExtra(EXTRA_AUTO, false) == true
        val actions = UiActions(
            connect = ::connectScreen,
            sendFile = ::pickFile,
            stop = { CastManager.stopCasting() },
            refresh = { CastManager.restartDiscovery() },
            native = ::openNativeCast,
            wifiOk = { NetUtils.isOnWifi(this) },
            vpnOn = { NetUtils.usesVpn(this) },
            finishOnboarding = {
                Prefs.onboarded = true
                if (Build.VERSION.SDK_INT >= 33 &&
                    ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            },
            openUrl = { url -> try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Exception) { } },
            version = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "" } catch (_: Exception) { "" },
        )
        setContent {
            val casting = CastManager.state == CastState.CASTING
            DisposableEffect(casting, Prefs.keepScreenOn) {
                if (casting && Prefs.keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                onDispose { }
            }
            // One-tap auto connection to the last TV (setting or Quick Settings tile).
            val devicesCount = CastManager.devices.size
            LaunchedEffect(devicesCount, autoRequested) {
                val last = CastManager.lastDeviceId
                if (!autoDone && Prefs.onboarded && (autoRequested || Prefs.autoConnect) && last != null &&
                    CastManager.state != CastState.CASTING && CastManager.devices.any { it.id == last }
                ) {
                    autoDone = true
                    connectScreen(last)
                }
            }
            AppRoot(actions)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_AUTO, false)) {
            autoDone = false
            CastManager.lastDeviceId?.let { id ->
                if (CastManager.devices.any { it.id == id } && CastManager.state != CastState.CASTING) {
                    autoDone = true; connectScreen(id)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        CastManager.startDiscovery()
    }

    override fun onStop() {
        CastManager.stopDiscovery()
        super.onStop()
    }

    private fun connectScreen(deviceId: String) {
        if (NetUtils.localIp() == null) {
            CastManager.reportError("Votre téléphone n'est pas connecté au Wi‑Fi de la box. Activez le Wi‑Fi puis réessayez.")
            return
        }
        pendingScreenDevice = deviceId
        if (Prefs.audio && Build.VERSION.SDK_INT >= 29 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) {
            audioLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        launchProjection()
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
        val device = pendingScreenDevice ?: return
        pendingScreenDevice = null
        if (code != Activity.RESULT_OK || data == null) {
            CastManager.reportError("Autorisation de capture refusée. Touchez « Diffuser » puis « Démarrer ».")
            return
        }
        val ip = NetUtils.localIp() ?: return CastManager.reportError("Pas de connexion Wi‑Fi.")
        if (ScreenCastService.isRunning) stopService(Intent(this, ScreenCastService::class.java))
        HlsStore.reset()
        val svc = Intent(this, ScreenCastService::class.java)
            .putExtra(ScreenCastService.EXTRA_CODE, code)
            .putExtra(ScreenCastService.EXTRA_DATA, data)
        ContextCompat.startForegroundService(this, svc)
        CastManager.castTo(device, "http://$ip:${StreamServer.PORT}/live.m3u8", "application/x-mpegurl",
            "Écran de mon téléphone", live = true)
    }

    private fun pickFile(deviceId: String) {
        pendingFileDevice = deviceId
        fileLauncher.launch(arrayOf("video/*", "image/*", "audio/*"))
    }

    private fun onFilePicked(uri: Uri) {
        val device = pendingFileDevice ?: return
        pendingFileDevice = null
        val ip = NetUtils.localIp() ?: return CastManager.reportError("Pas de connexion Wi‑Fi.")
        if (ScreenCastService.isRunning) stopService(Intent(this, ScreenCastService::class.java))
        try { StreamServer.start(this) } catch (e: Exception) {
            return CastManager.reportError("Serveur local impossible à démarrer : ${e.message}")
        }
        val mime = contentResolver.getType(uri) ?: "video/mp4"
        var name = "Fichier"
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) name = it.getString(0) ?: name
            }
        } catch (_: Exception) { }
        StreamServer.mediaUri = uri
        StreamServer.mediaMime = mime
        CastManager.castTo(device, "http://$ip:${StreamServer.PORT}/media?t=${System.currentTimeMillis()}",
            mime, name, live = false)
    }

    private fun openNativeCast() {
        val intents = listOf(
            Intent(Settings.ACTION_CAST_SETTINGS),
            Intent("android.settings.CAST_SETTINGS"),
            Intent(Settings.ACTION_WIRELESS_SETTINGS),
        )
        for (i in intents) {
            try { startActivity(i); return } catch (_: Exception) { }
        }
    }
}

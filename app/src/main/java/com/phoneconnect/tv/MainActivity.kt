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
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay

private val Blue = Color(0xFF1A73E8)
private val Bg = Color(0xFFF8F9FA)
private val Grey = Color(0xFF5F6368)
private val Green = Color(0xFF188038)
private val Red = Color(0xFFD93025)

class MainActivity : ComponentActivity() {

    private var pendingScreenDevice: String? = null
    private var pendingFileDevice: String? = null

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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CastManager.init(this)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Blue)) {
                HomeScreen(
                    onConnect = ::connectScreen,
                    onSendFile = ::pickFile,
                    onStop = { CastManager.stopCasting() },
                    onRefresh = { CastManager.restartDiscovery() },
                    onNative = ::openNativeCast,
                    wifiOk = { NetUtils.isOnWifi(this) },
                    vpnOn = { NetUtils.usesVpn(this) },
                )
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

    /** One click: system asks once for screen capture, then everything is automatic. */
    private fun connectScreen(deviceId: String) {
        if (NetUtils.localIp() == null) {
            CastManager.reportError("Votre téléphone n'est pas connecté au Wi‑Fi de la box. Activez le Wi‑Fi puis réessayez.")
            return
        }
        pendingScreenDevice = deviceId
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
            CastManager.reportError("Autorisation de capture refusée. Touchez « Connecter » puis « Démarrer ».")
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

@Composable
private fun HomeScreen(
    onConnect: (String) -> Unit,
    onSendFile: (String) -> Unit,
    onStop: () -> Unit,
    onRefresh: () -> Unit,
    onNative: () -> Unit,
    wifiOk: () -> Boolean,
    vpnOn: () -> Boolean,
) {
    val devices = CastManager.devices
    Column(
        Modifier
            .fillMaxSize()
            .background(Bg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 24.dp)
    ) {
        Text("Phone Connect to TV", fontSize = 28.sp, fontWeight = FontWeight.Normal, color = Color(0xFF202124))
        Text("Affichez votre téléphone sur la TV en un clic", color = Grey, fontSize = 15.sp)
        Spacer(Modifier.height(20.dp))

        StatusCard(onStop)

        if (!wifiOk()) {
            WarnCard("Le téléphone n'est pas sur le Wi‑Fi. Connectez-le au Wi‑Fi de la même box que la TV (la TV peut rester en câble Ethernet).")
        }
        if (vpnOn()) {
            WarnCard("Un VPN est actif : il bloque souvent la détection de la TV. Coupez-le le temps de la diffusion.")
        }

        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("Appareils à proximité", fontWeight = FontWeight.Medium, fontSize = 17.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = onRefresh) { Text("Actualiser") }
        }

        if (devices.isEmpty()) {
            SearchingCard()
        } else {
            devices.forEach { d ->
                DeviceCard(
                    d,
                    isLast = d.id == CastManager.lastDeviceId,
                    isConnected = d.id == CastManager.connectedId && CastManager.state == CastState.CASTING,
                    onConnect = { onConnect(d.id) },
                    onFile = { onSendFile(d.id) },
                    onStop = onStop,
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(16.dp)) {
                Text("Mode natif Android (sans délai)", fontWeight = FontWeight.Medium)
                Text(
                    "Idéal pour les jeux : utilise la duplication d'écran intégrée à Android (« Caster l'écran » / Smart View).",
                    color = Grey, fontSize = 13.sp
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onNative) { Text("Ouvrir la duplication native") }
            }
        }

        Spacer(Modifier.height(12.dp))
        HelpCard()
    }
}

@Composable
private fun StatusCard(onStop: () -> Unit) {
    val state = CastManager.state
    if (state == CastState.IDLE && CastManager.message.isEmpty()) return
    val (bg, fg) = when (state) {
        CastState.CASTING -> Color(0xFFE6F4EA) to Green
        CastState.ERROR -> Color(0xFFFCE8E6) to Red
        else -> Color(0xFFE8F0FE) to Blue
    }
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = bg),
        modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (state == CastState.CONNECTING) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp, color = fg)
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                val title = when (state) {
                    CastState.CASTING -> "Connecté à ${CastManager.connectedName ?: "la TV"}"
                    CastState.CONNECTING -> "Connexion…"
                    CastState.ERROR -> "Problème de connexion"
                    CastState.IDLE -> ""
                }
                if (title.isNotEmpty()) Text(title, color = fg, fontWeight = FontWeight.SemiBold)
                if (CastManager.message.isNotEmpty()) Text(CastManager.message, color = Color(0xFF3C4043), fontSize = 13.sp)
            }
            if (state == CastState.CASTING || state == CastState.CONNECTING) {
                Spacer(Modifier.width(8.dp))
                Button(onClick = onStop, colors = ButtonDefaults.buttonColors(containerColor = Red)) { Text("Arrêter") }
            }
        }
    }
}

@Composable
private fun WarnCard(text: String) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFFFEF7E0)),
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
    ) {
        Text("⚠️  $text", Modifier.padding(14.dp), fontSize = 13.sp, color = Color(0xFF3C4043))
    }
}

@Composable
private fun DeviceCard(
    d: TvDevice,
    isLast: Boolean,
    isConnected: Boolean,
    onConnect: () -> Unit,
    onFile: () -> Unit,
    onStop: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(52.dp).clip(CircleShape)
                        .background(if (isConnected) Color(0xFFE6F4EA) else Color(0xFFE8F0FE)),
                    contentAlignment = Alignment.Center
                ) { Text("📺", fontSize = 24.sp) }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(d.name, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = Color(0xFF202124))
                    Text(
                        when {
                            isConnected -> "Diffusion en cours"
                            isLast -> "Dernier appareil utilisé · ${d.description}"
                            else -> d.description
                        },
                        color = if (isConnected) Green else Grey, fontSize = 13.sp
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (isConnected) {
                    Button(
                        onClick = onStop, modifier = Modifier.weight(1f).height(48.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Red)
                    ) { Text("Déconnecter") }
                } else {
                    Button(
                        onClick = onConnect, modifier = Modifier.weight(1f).height(48.dp),
                        enabled = CastManager.state != CastState.CONNECTING
                    ) { Text("Connecter", fontSize = 16.sp) }
                }
                OutlinedButton(onClick = onFile, modifier = Modifier.height(48.dp)) { Text("Vidéo / photo") }
            }
        }
    }
}

@Composable
private fun SearchingCard() {
    var showTips by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(8000)
        showTips = true
    }
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
    ) {
        Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 3.dp)
            Spacer(Modifier.height(12.dp))
            Text("Recherche de votre TV…", fontWeight = FontWeight.Medium)
            if (showTips) {
                Spacer(Modifier.height(10.dp))
                Text(
                    "Toujours rien ? Allumez la TV (Google TV / Chromecast), vérifiez que le téléphone est en Wi‑Fi sur la même box que la TV, puis touchez « Actualiser ».",
                    color = Grey, fontSize = 13.sp
                )
            }
        }
    }
}

@Composable
private fun HelpCard() {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp)) {
            Text("La TV n'apparaît pas ?", fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            val tips = listOf(
                "TV en Ethernet : aucun souci, tant que le câble va à la même box que le Wi‑Fi du téléphone.",
                "N'utilisez pas le Wi‑Fi « invité » de la box, ni un répéteur/CPL configuré comme routeur séparé.",
                "Désactivez « l'isolation Wi‑Fi / AP isolation » dans les réglages de la box si elle existe.",
                "Coupez le VPN et l'économiseur de données du téléphone.",
                "Sur la TV : Paramètres › Système › Cast / Chromecast intégré doit être activé (« Toujours »).",
                "Aucun code ni QR code n'est nécessaire : la connexion passe par Google Cast, directement.",
            )
            tips.forEach { Text("•  $it", color = Grey, fontSize = 13.sp, modifier = Modifier.padding(vertical = 2.dp)) }
        }
    }
}

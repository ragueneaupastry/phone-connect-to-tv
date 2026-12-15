package com.phoneconnect.tv

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

data class ScreenItem(val id: String, val name: String, val direct: Boolean, val host: String? = null, val port: Int = 0, val tv: TvAppDiscovery.AppTv? = null)

class UiActions(
    val connect: (ScreenItem) -> Unit,
    val stop: () -> Unit,
    val refresh: () -> Unit,
    val wifiOk: () -> Boolean,
    val vpnOn: () -> Boolean,
    val apkUrl: () -> String?,
    val openUrl: (String) -> Unit,
    val version: String,
    val openAccessibility: () -> Unit = {},
    val openAppInfo: () -> Unit = {},
    val remoteEnabled: () -> Boolean = { false },
)

const val REPO_URL = "https://github.com/ragueneaupastry/phone-connect-to-tv"

/** TVs running the app (direct link) first; Cast devices with the same name are hidden. */
fun currentScreens(): List<ScreenItem> {
    val app = TvAppDiscovery.devices.map { ScreenItem("app:" + it.name, it.name, true, it.host, it.port, it) }
    val cast = CastManager.devices
        .filter { c -> app.none { it.name.equals(c.name, ignoreCase = true) } }
        .map { ScreenItem(it.id, it.name, false) }
    return app + cast
}

@Composable
fun AppRoot(a: UiActions) {
    BrandTheme {
        var page by remember { mutableIntStateOf(0) }
        BackHandler(enabled = page != 0) { page = if (page == 3) 1 else 0 }
        Box(Modifier.fillMaxSize().background(Brand.Bg)) {
            val live = CastManager.state == CastState.CASTING || CastManager.state == CastState.CONNECTING
            val target = if (page == 0 && live) 9 else page
            Crossfade(targetState = target, animationSpec = tween(220), label = "page") { p ->
                when (p) {
                    9 -> StreamScreen(a) { page = 1 }
                    1 -> SettingsScreen(a, back = { page = 0 }, install = { page = 3 })
                    3 -> InstallTvScreen(a) { page = 1 }
                    else -> ConnectScreen(a, settings = { page = 1 }, install = { page = 3 })
                }
            }
        }
    }
}

// ============================================================ Connect

@Composable
private fun ConnectScreen(a: UiActions, settings: () -> Unit, install: () -> Unit) {
    val screens = currentScreens()
    var selectedId by remember { mutableStateOf<String?>(null) }
    val selected = screens.firstOrNull { it.id == selectedId }
        ?: screens.firstOrNull { it.id == CastManager.lastDeviceId }
        ?: screens.firstOrNull()
    val hasDirect = screens.any { it.direct }

    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp).padding(top = 14.dp, bottom = 20.dp)
        ) {
            TopBar(onSettings = settings)
            Spacer(Modifier.height(28.dp))
            Text("Connecter", style = Type.Display)
            Spacer(Modifier.height(6.dp))
            Text("Choisissez l'écran sur lequel afficher votre téléphone.", style = Type.Body)

            Spacer(Modifier.height(28.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("ÉCRANS DISPONIBLES", style = Type.Overline, modifier = Modifier.weight(1f))
                Text("Actualiser", style = Type.Meta.copy(color = Brand.Ink2),
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { a.refresh() }.padding(6.dp))
            }
            Spacer(Modifier.height(8.dp))
            Group {
                if (screens.isEmpty()) {
                    Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), color = Brand.Ink3, strokeWidth = 2.dp)
                        Spacer(Modifier.width(14.dp))
                        Column {
                            Text("Recherche en cours…", style = Type.Row)
                            Text("Allumez la TV. Elle doit être reliée à la même box que le téléphone.", style = Type.Meta)
                        }
                    }
                } else screens.forEachIndexed { i, s ->
                    if (i > 0) Divider()
                    ScreenRow(s, selected?.id == s.id) { selectedId = s.id }
                }
            }

            if (CastManager.state == CastState.ERROR && CastManager.message.isNotEmpty()) {
                Spacer(Modifier.height(12.dp)); Notice(CastManager.message, Brand.Signal)
            }
            if (!a.wifiOk()) {
                Spacer(Modifier.height(12.dp)); Notice("Le téléphone n'est pas en Wi‑Fi. Connectez-le au Wi‑Fi de la box où est branchée la TV.", Brand.Warn)
            }
            if (a.vpnOn()) {
                Spacer(Modifier.height(12.dp)); Notice("Un VPN est actif. Coupez-le pendant la diffusion.", Brand.Warn)
            }

            if (!hasDirect) {
                Spacer(Modifier.height(20.dp))
                Group(Modifier.clickable(onClick = install)) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Image instantanée sur la TV", style = Type.Row)
                            Text("Installez Phone Connect sur votre Google TV pour une diffusion sans délai ni coupure.", style = Type.Meta)
                        }
                        Spacer(Modifier.width(12.dp))
                        Chevron()
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
            Text("RÉGLAGES", style = Type.Overline)
            Spacer(Modifier.height(8.dp))
            Group(Modifier.clickable(onClick = settings)) {
                InfoRow("Qualité", Prefs.qualityNames[Prefs.quality.coerceIn(0, 3)] + " · " + Prefs.qualityLabel(selected?.direct ?: true))
                Divider()
                InfoRow("Couleurs", Prefs.colorNames[Prefs.colorMode.coerceIn(0, 2)])
                Divider()
                InfoRow("Son", if (Prefs.audio && Build.VERSION.SDK_INT >= 29) "Sur la TV" else "Sur le téléphone")
                Divider()
                InfoRow("Paysage", if (Prefs.landscape == 0) "Plein écran TV" else "Image entière")
            }
        }

        // Bottom action
        Column(Modifier.fillMaxWidth().background(Brand.Bg).padding(horizontal = 20.dp).padding(top = 8.dp, bottom = 18.dp)) {
            PrimaryButton(
                if (selected == null) "Connecter" else "Connecter à ${selected.name}",
                enabled = selected != null
            ) { selected?.let(a.connect) }
            Spacer(Modifier.height(10.dp))
            Text(
                if (selected?.direct == false) "Via Google Cast · délai ≈ 3 s" else "Le téléphone et la TV doivent être sur la même box.",
                style = Type.Meta, modifier = Modifier.align(Alignment.CenterHorizontally)
            )
        }
    }
}

@Composable
private fun ScreenRow(s: ScreenItem, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TvIcon(Modifier.size(24.dp), if (selected) Brand.Ink else Brand.Ink3)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(s.name, style = Type.Row, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (s.direct) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(Brand.Ok))
                    Spacer(Modifier.width(6.dp))
                    Text("Liaison directe · ≈ 0,1 s", style = Type.Meta)
                } else Text("Google Cast · ≈ 3 s", style = Type.Meta)
            }
        }
        Radio(selected)
    }
}

// ============================================================ Stream

@Composable
private fun StreamScreen(a: UiActions, settings: () -> Unit) {
    val connecting = CastManager.state == CastState.CONNECTING
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    val direct = LiveStats.direct || CastManager.connectedId?.startsWith("app:") == true

    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp).padding(top = 14.dp, bottom = 20.dp)
        ) {
            TopBar(onSettings = settings)
            Spacer(Modifier.height(28.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (connecting) {
                    CircularProgressIndicator(Modifier.size(12.dp), color = Brand.Ink2, strokeWidth = 1.5.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("CONNEXION", style = Type.Overline.copy(color = Brand.Ink2))
                } else {
                    LiveDot()
                    Spacer(Modifier.width(8.dp))
                    Text("STREAM EN DIRECT", style = Type.Overline.copy(color = Brand.Signal))
                    Spacer(Modifier.width(10.dp))
                    val s = ((now - CastManager.castStartMs) / 1000).coerceAtLeast(0)
                    Text(String.format("%02d:%02d", s / 60, s % 60), style = Type.Overline.copy(color = Brand.Ink3))
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(CastManager.connectedName ?: "TV", style = Type.Display, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Text(
                if (connecting) CastManager.message.ifEmpty { "Connexion en cours…" }
                else if (direct) "Liaison directe avec la TV" else "Via Google Cast",
                style = Type.Body
            )

            Spacer(Modifier.height(26.dp))
            Group {
                Row(Modifier.height(IntrinsicSize.Min)) {
                    Stat("Résolution", if (LiveStats.height > 0 && !connecting) (if (LiveStats.height >= 2160) "4K" else "${LiveStats.height}p") + " · " + LiveStats.codec else "—", Modifier.weight(1f))
                    VLine()
                    Stat("Fluidité", if (LiveStats.fps > 0 && !connecting) "${LiveStats.fps} i/s" else "—", Modifier.weight(1f))
                }
                Divider()
                Row(Modifier.height(IntrinsicSize.Min)) {
                    Stat("Débit", if (!connecting && LiveStats.kbps > 0) String.format("%.1f Mb/s", LiveStats.kbps / 1000f) else "—", Modifier.weight(1f))
                    VLine()
                    Stat("Réseau", if (connecting) "—" else if (direct) (if (LiveStats.delayMs < 25) "Excellent" else if (LiveStats.delayMs < 60) "Bon" else "Chargé") else "Cast", Modifier.weight(1f))
                }
            }

            Spacer(Modifier.height(20.dp))
            Group {
                InfoRow("Son", if (LiveStats.audio) (if (Prefs.mutePhone) "Sur la TV uniquement" else "Sur la TV") else "Sur le téléphone")
                Divider()
                InfoRow("Télécommande", when {
                    !direct -> "Liaison directe requise"
                    LiveStats.rxVersion in 1..3 -> "Mettre à jour la TV"
                    a.remoteEnabled() -> "Active"
                    else -> "À activer (Réglages)"
                })
                Divider()
                InfoRow("Paysage", if (Prefs.landscape == 0) "Plein écran TV" else "Image entière")
                Divider()
                InfoRow("Vertical", if (Prefs.portrait == 0) "Fond flouté" else "Bandes noires")
            }
            if (direct && !connecting && LiveStats.rxVersion in 1..3) {
                Spacer(Modifier.height(14.dp))
                Notice(
                    if (LiveStats.rxVersion >= 2) "Mise à jour TV disponible (télécommande, synchro du son) : arrêtez la diffusion, puis appuyez sur OK sur la TV quand elle le propose."
                    else "Facultatif : mettez à jour l'app de la TV (Réglages › Installer sur la TV) pour la 4K, les 120 i/s et une image plus régulière. Ensuite, la TV se mettra à jour toute seule.",
                    Brand.Ok
                )
            }
            Spacer(Modifier.height(18.dp))
            Text(
                "Tournez le téléphone à l'horizontale : l'image passe automatiquement en plein écran sur la TV. Vous pouvez quitter l'application, la diffusion continue.",
                style = Type.Meta
            )
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 8.dp, bottom = 18.dp)) {
            SecondaryButton(if (connecting) "Annuler" else "Arrêter la diffusion", a.stop)
        }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    Column(modifier.padding(16.dp)) {
        Text(label.uppercase(), style = Type.Overline)
        Spacer(Modifier.height(6.dp))
        Text(value, style = Type.Value, maxLines = 1)
    }
}

// ============================================================ Settings

@Composable
private fun SettingsScreen(a: UiActions, back: () -> Unit, install: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp).padding(top = 14.dp, bottom = 28.dp)
    ) {
        BackBar("Réglages", back)

        Section("Image")
        Group {
            Column(Modifier.padding(16.dp)) {
                Text("Résolution", style = Type.Row)
                Text("Jusqu'à ${listOf("720p", "1080p", "1440p", "4K (3840×2160)")[Prefs.quality.coerceIn(0, 3)]}. " +
                    "L'app choisit automatiquement le meilleur format que le téléphone et la TV gèrent tous les deux.", style = Type.Meta)
                Spacer(Modifier.height(12.dp))
                Segmented(Prefs.qualityNames, Prefs.quality) { Prefs.quality = it }
            }
            Divider()
            Column(Modifier.padding(16.dp)) {
                Text("Fluidité", style = Type.Row)
                Text("120 i/s si l'écran du téléphone, la TV et son affichage le permettent ; sinon 60 i/s, sans perte. " +
                    "Avec 120 i/s, la fluidité passe avant la résolution.", style = Type.Meta)
                Spacer(Modifier.height(12.dp))
                Segmented(listOf("60 i/s", "120 i/s"), if (Prefs.fps120) 1 else 0) { Prefs.fps120 = it == 1 }
            }
            Divider()
            Column(Modifier.padding(16.dp)) {
                Text("Couleurs", style = Type.Row)
                Text("« Comme le tél. » reproduit l'éclat des écrans de téléphone. Les couleurs sont aussi calibrées automatiquement pour votre téléphone (une fois, à la première connexion).", style = Type.Meta)
                Spacer(Modifier.height(12.dp))
                Segmented(Prefs.colorNames, Prefs.colorMode.coerceIn(0, 2)) { Prefs.colorMode = it }
            }
            Divider()
            Column(Modifier.padding(16.dp)) {
                Text("Téléphone à l'horizontale", style = Type.Row)
                Text("Plein écran : l'image remplit toute la TV, sans bandes (bords légèrement recadrés).", style = Type.Meta)
                Spacer(Modifier.height(12.dp))
                Segmented(listOf("Plein écran TV", "Image entière"), Prefs.landscape) { Prefs.landscape = it }
            }
            Divider()
            Column(Modifier.padding(16.dp)) {
                Text("Téléphone à la verticale", style = Type.Row)
                Text("Comment remplir les côtés de la TV. Astuce : en vertical, « Ultra 4K » garde nettement plus de détails.", style = Type.Meta)
                Spacer(Modifier.height(12.dp))
                Segmented(listOf("Fond flouté", "Bandes noires"), Prefs.portrait) { Prefs.portrait = it }
            }
        }

        Section("Son")
        Group {
            Toggle("Son sur la TV",
                if (Build.VERSION.SDK_INT >= 29) "Branché automatiquement à chaque connexion." else "Nécessite Android 10 ou plus.",
                Prefs.audio && Build.VERSION.SDK_INT >= 29, Build.VERSION.SDK_INT >= 29) { Prefs.audio = it }
            Divider()
            Toggle("Couper le son du téléphone",
                "Le son sort uniquement sur la TV. Le volume du téléphone est rétabli à la fin. Vérifié automatiquement.",
                Prefs.mutePhone, Prefs.audio && Build.VERSION.SDK_INT >= 29) { Prefs.mutePhone = it }
            Divider()
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Synchro du son", style = Type.Row)
                        Text("Calée automatiquement. À ajuster seulement avec une barre de son lente.", style = Type.Meta)
                    }
                    Spacer(Modifier.width(10.dp))
                    StepButton("−") { Prefs.avOffset = Prefs.avOffset - 10 }
                    Text(
                        (if (Prefs.avOffset > 0) "+" else "") + "${Prefs.avOffset} ms",
                        style = Type.Body.copy(color = Brand.Ink), modifier = Modifier.width(72.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                    StepButton("+") { Prefs.avOffset = Prefs.avOffset + 10 }
                }
            }
        }

        Section("Télécommande de la TV")
        RemoteSetup(a)

        Section("Diffusion")
        Group {
            Toggle("Garder l'écran allumé", "Évite les coupures quand le téléphone se met en veille.", Prefs.keepScreenOn) { Prefs.keepScreenOn = it }
            Divider()
            Toggle("Connexion automatique", "Se connecte à la dernière TV à l'ouverture.", Prefs.autoConnect) { Prefs.autoConnect = it }
        }

        Section("Télévision")
        Group(Modifier.clickable(onClick = install)) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Installer sur la TV", style = Type.Row)
                    Text("Pour la liaison directe, sans délai.", style = Type.Meta)
                }
                Chevron()
            }
        }

        Section("À propos")
        Group {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                AppBadge(40.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("Phone Connect", style = Type.Row)
                    Text("Version ${a.version}", style = Type.Meta)
                }
            }
            Divider()
            Row(Modifier.fillMaxWidth().clickable { a.openUrl(REPO_URL) }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Mises à jour", style = Type.Row, modifier = Modifier.weight(1f))
                Chevron()
            }
        }
        Spacer(Modifier.height(16.dp))
        Text("Les applis protégées (Netflix, Disney+, banques) s'affichent en noir : c'est une protection d'Android.", style = Type.Meta)
    }
}

@Composable
private fun StepButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(36.dp).clip(CircleShape).border(1.dp, Brand.Line, CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Text(label, style = Type.Title) }
}

/** Setup and status of "use the TV remote on the phone". */
@Composable
private fun RemoteSetup(a: UiActions) {
    var enabled by remember { mutableStateOf(a.remoteEnabled()) }
    // Refresh when coming back from Android settings.
    LaunchedEffect(Unit) { while (true) { enabled = a.remoteEnabled(); delay(1500) } }
    Group {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Piloter le téléphone avec la télécommande", style = Type.Row)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(if (enabled) Brand.Ok else Brand.Warn))
                    Spacer(Modifier.width(6.dp))
                    Text(if (enabled) "Activée" else "À activer une fois", style = Type.Meta)
                }
            }
        }
        Divider()
        if (!enabled) {
            Column(Modifier.padding(16.dp)) {
                Text("1. Touchez « Activer », choisissez « Phone Connect · Télécommande TV » et activez-le.", style = Type.Meta.copy(color = Brand.Ink2))
                Spacer(Modifier.height(4.dp))
                Text("2. Si Android affiche « Paramètre restreint » : touchez « Infos de l'app », puis ⋮ en haut à droite › « Autoriser les paramètres restreints », et recommencez l'étape 1.", style = Type.Meta.copy(color = Brand.Ink2))
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SmallButton("Activer", primary = true, modifier = Modifier.weight(1f), onClick = a.openAccessibility)
                    SmallButton("Infos de l'app", modifier = Modifier.weight(1f), onClick = a.openAppInfo)
                }
            }
            Divider()
        }
        Column(Modifier.padding(16.dp)) {
            Text("Pendant la diffusion, sur la télécommande :", style = Type.Meta.copy(color = Brand.Ink2))
            Spacer(Modifier.height(8.dp))
            listOf(
                "Flèches" to "déplacer le pointeur",
                "OK" to "toucher · maintenu : appui long",
                "Retour" to "retour · maintenu 2 s : couper",
                "CH+ / CH−" to "faire défiler",
                "Lecture/Pause" to "contrôle la vidéo (sans activation)",
            ).forEach { (k, v) ->
                Row(Modifier.padding(vertical = 3.dp)) {
                    Text(k, style = Type.Meta.copy(color = Brand.Ink), modifier = Modifier.width(110.dp))
                    Text(v, style = Type.Meta)
                }
            }
        }
    }
}

@Composable
private fun SmallButton(text: String, primary: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(42.dp).clip(RoundedCornerShape(10.dp))
            .background(if (primary) Brand.Ink else Brand.Raised)
            .border(1.dp, Brand.Line, RoundedCornerShape(10.dp)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Text(text, style = Type.Meta.copy(color = if (primary) Brand.Bg else Brand.Ink)) }
}

// ============================================================ Install on TV

@Composable
private fun InstallTvScreen(a: UiActions, back: () -> Unit) {
    val url = remember { a.apkUrl() }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp).padding(top = 14.dp, bottom = 28.dp)
    ) {
        BackBar("Installer sur la TV", back)
        Spacer(Modifier.height(8.dp))
        Text("À faire une seule fois. Votre téléphone envoie l'application à la TV, rien à télécharger ailleurs.", style = Type.Body)
        Spacer(Modifier.height(22.dp))
        Group {
            Step(1, "Sur la TV, ouvrez le Play Store et installez l'application « Downloader ».")
            Divider()
            Column(Modifier.padding(16.dp)) {
                Row {
                    StepNumber(2)
                    Spacer(Modifier.width(14.dp))
                    Text("Ouvrez Downloader et saisissez cette adresse :", style = Type.Row.copy(fontWeight = Type.Body.fontWeight))
                }
                Spacer(Modifier.height(14.dp))
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Brand.Raised)
                        .border(1.dp, Brand.Line, RoundedCornerShape(12.dp)).padding(vertical = 16.dp, horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(url ?: "Connectez le téléphone au Wi‑Fi", style = Type.Mono.copy(color = if (url != null) Brand.Ink else Brand.Warn))
                }
                Spacer(Modifier.height(8.dp))
                Text("Gardez cette page ouverte pendant le téléchargement.", style = Type.Meta)
            }
            Divider()
            Step(3, "Installez, puis ouvrez Phone Connect sur la TV. Elle apparaît ici avec « Liaison directe ».")
        }
        Spacer(Modifier.height(16.dp))
        Text(
            "Si la TV bloque l'installation, autorisez « Sources inconnues » pour Downloader (Paramètres › Applications › Sécurité et restrictions).",
            style = Type.Meta
        )
    }
}

@Composable
private fun Step(n: Int, text: String) {
    Row(Modifier.padding(16.dp)) {
        StepNumber(n)
        Spacer(Modifier.width(14.dp))
        Text(text, style = Type.Body.copy(color = Brand.Ink))
    }
}

@Composable
private fun StepNumber(n: Int) {
    Box(Modifier.size(24.dp).clip(CircleShape).border(1.dp, Brand.Line, CircleShape), contentAlignment = Alignment.Center) {
        Text("$n", style = Type.Meta.copy(color = Brand.Ink))
    }
}

// ============================================================ Components

@Composable
private fun TopBar(onSettings: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        AppBadge(30.dp)
        Spacer(Modifier.width(10.dp))
        Text("Phone Connect", style = Type.Title, modifier = Modifier.weight(1f))
        Box(
            Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onSettings),
            contentAlignment = Alignment.Center
        ) { GearIcon(Modifier.size(20.dp), Brand.Ink2) }
    }
}

@Composable
private fun BackBar(title: String, back: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(CircleShape).clickable(onClick = back), contentAlignment = Alignment.Center) {
            BackIcon(Modifier.size(18.dp), Brand.Ink)
        }
        Spacer(Modifier.width(6.dp))
        Text(title, style = Type.Title)
    }
}

@Composable
fun AppBadge(size: Dp) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * 0.28f)).background(Brand.Raised)
            .border(1.dp, Brand.Line, RoundedCornerShape(size * 0.28f)),
        contentAlignment = Alignment.Center
    ) { LogoMark(Modifier.size(size * 0.72f)) }
}

@Composable
private fun Group(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Brand.Surface)
            .border(1.dp, Brand.Line, RoundedCornerShape(14.dp)).then(modifier),
        content = content
    )
}

@Composable
private fun Divider() { Box(Modifier.fillMaxWidth().height(1.dp).background(Brand.Line)) }

@Composable
private fun VLine() { Box(Modifier.width(1.dp).fillMaxHeight().background(Brand.Line)) }

@Composable
private fun Section(title: String) {
    Spacer(Modifier.height(26.dp))
    Text(title.uppercase(), style = Type.Overline, modifier = Modifier.padding(bottom = 8.dp))
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = Type.Body, modifier = Modifier.weight(1f))
        Text(value, style = Type.Body.copy(color = Brand.Ink), maxLines = 1)
    }
}

@Composable
private fun Notice(text: String, color: Color) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Brand.Surface)
            .border(1.dp, Brand.Line, RoundedCornerShape(12.dp)).padding(14.dp)
    ) {
        Box(Modifier.padding(top = 6.dp).size(6.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(10.dp))
        Text(text, style = Type.Meta.copy(color = Brand.Ink2))
    }
}

@Composable
private fun PrimaryButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(14.dp))
            .background(if (enabled) Brand.Ink else Brand.Raised)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, style = Type.Label.copy(color = if (enabled) Brand.Bg else Brand.Ink3), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SecondaryButton(text: String, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(14.dp)).background(Brand.Surface)
            .border(1.dp, Brand.Line, RoundedCornerShape(14.dp)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Text(text, style = Type.Label.copy(color = Brand.Signal)) }
}

@Composable
private fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Brand.Bg).border(1.dp, Brand.Line, RoundedCornerShape(10.dp)).padding(3.dp)) {
        options.forEachIndexed { i, label ->
            val sel = i == selected
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(if (sel) Brand.Raised else Color.Transparent)
                    .clickable { onSelect(i) }.padding(vertical = 9.dp),
                contentAlignment = Alignment.Center
            ) { Text(label, style = Type.Meta.copy(color = if (sel) Brand.Ink else Brand.Ink3), maxLines = 1) }
        }
    }
}

@Composable
private fun Toggle(title: String, sub: String, value: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp).alpha(if (enabled) 1f else 0.5f), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.Row)
            Text(sub, style = Type.Meta)
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = value, onCheckedChange = onChange, enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedTrackColor = Brand.Ink, checkedThumbColor = Brand.Bg, checkedBorderColor = Brand.Ink,
                uncheckedTrackColor = Brand.Bg, uncheckedThumbColor = Brand.Ink3, uncheckedBorderColor = Brand.Line
            )
        )
    }
}

@Composable
private fun Radio(selected: Boolean) {
    Box(
        Modifier.size(20.dp).clip(CircleShape).border(1.5.dp, if (selected) Brand.Ink else Brand.Line, CircleShape),
        contentAlignment = Alignment.Center
    ) { if (selected) Box(Modifier.size(10.dp).clip(CircleShape).background(Brand.Ink)) }
}

@Composable
private fun LiveDot() {
    val t = rememberInfiniteTransition(label = "live")
    val a by t.animateFloat(0.4f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "a")
    Box(Modifier.size(7.dp).clip(CircleShape).background(Brand.Signal.copy(alpha = a)))
}

@Composable
private fun Chevron() {
    Canvas(Modifier.size(14.dp)) {
        val w = size.width
        drawLine(Brand.Ink3, Offset(w * 0.35f, w * 0.15f), Offset(w * 0.7f, w * 0.5f), 2.dp.toPx(), StrokeCap.Round)
        drawLine(Brand.Ink3, Offset(w * 0.7f, w * 0.5f), Offset(w * 0.35f, w * 0.85f), 2.dp.toPx(), StrokeCap.Round)
    }
}

@Composable
private fun BackIcon(modifier: Modifier, color: Color) {
    Canvas(modifier) {
        val w = size.width; val s = 2.dp.toPx()
        drawLine(color, Offset(w * 0.15f, w * 0.5f), Offset(w * 0.9f, w * 0.5f), s, StrokeCap.Round)
        drawLine(color, Offset(w * 0.15f, w * 0.5f), Offset(w * 0.5f, w * 0.15f), s, StrokeCap.Round)
        drawLine(color, Offset(w * 0.15f, w * 0.5f), Offset(w * 0.5f, w * 0.85f), s, StrokeCap.Round)
    }
}

@Composable
private fun GearIcon(modifier: Modifier, color: Color) {
    // Three slider lines: a calm "settings" glyph
    Canvas(modifier) {
        val w = size.width; val s = 1.8.dp.toPx()
        for ((i, k) in listOf(0.3f, 0.65f, 0.45f).withIndex()) {
            val y = w * (0.22f + i * 0.28f)
            drawLine(color, Offset(w * 0.08f, y), Offset(w * 0.92f, y), s, StrokeCap.Round)
            drawCircle(Brand.Bg, w * 0.11f, Offset(w * k, y))
            drawCircle(color, w * 0.11f, Offset(w * k, y), style = Stroke(s))
        }
    }
}

@Composable
fun TvIcon(modifier: Modifier, color: Color) {
    Canvas(modifier) {
        val w = size.width; val h = size.height; val s = 1.8.dp.toPx()
        drawRoundRect(color, Offset(w * 0.06f, h * 0.16f), Size(w * 0.88f, h * 0.58f), CornerRadius(w * 0.08f), style = Stroke(s))
        drawLine(color, Offset(w * 0.34f, h * 0.88f), Offset(w * 0.66f, h * 0.88f), s, StrokeCap.Round)
    }
}

package com.phoneconnect.tv

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.abs

class UiActions(
    val connect: (String) -> Unit,
    val sendFile: (String) -> Unit,
    val stop: () -> Unit,
    val refresh: () -> Unit,
    val native: () -> Unit,
    val wifiOk: () -> Boolean,
    val vpnOn: () -> Boolean,
    val finishOnboarding: () -> Unit,
    val openUrl: (String) -> Unit,
    val version: String,
)

private const val REPO_URL = "https://github.com/ragueneaupastry/phone-connect-to-tv"

@Composable
fun AppRoot(a: UiActions) {
    BrandTheme {
        var screen by remember { mutableIntStateOf(0) }
        BackHandler(enabled = screen != 0 && Prefs.onboarded) { screen = 0 }
        Box(Modifier.fillMaxSize().background(Brand.Backdrop)) {
            AmbientGlow()
            val target = if (!Prefs.onboarded) -1 else screen
            Crossfade(targetState = target, animationSpec = tween(350), label = "screen") { s ->
                when (s) {
                    -1 -> Onboarding { a.finishOnboarding() }
                    0 -> HomeScreen(a) { screen = 1 }
                    else -> SettingsScreen(a) { screen = 0 }
                }
            }
        }
    }
}

/** Soft coloured light behind the content — the brand's "salon de nuit" atmosphere. */
@Composable
private fun AmbientGlow() {
    val t = rememberInfiniteTransition(label = "ambient")
    val drift by t.animateFloat(0f, 1f, infiniteRepeatable(tween(9000), RepeatMode.Reverse), label = "d")
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width
        drawCircle(
            Brush.radialGradient(listOf(Brand.Signal.copy(alpha = 0.22f), Color.Transparent),
                center = Offset(w * (0.15f + 0.2f * drift), w * 0.25f), radius = w * 0.7f),
            radius = w * 0.7f, center = Offset(w * (0.15f + 0.2f * drift), w * 0.25f)
        )
        drawCircle(
            Brush.radialGradient(listOf(Brand.Aurora.copy(alpha = 0.18f), Color.Transparent),
                center = Offset(w * (0.95f - 0.15f * drift), w * 0.55f), radius = w * 0.6f),
            radius = w * 0.6f, center = Offset(w * (0.95f - 0.15f * drift), w * 0.55f)
        )
    }
}

// ================================================================= Onboarding

@Composable
private fun Onboarding(done: () -> Unit) {
    var step by remember { mutableIntStateOf(0) }
    BackHandler(enabled = step > 0) { step-- }
    Column(
        Modifier.fillMaxSize().padding(horizontal = 28.dp).padding(top = 28.dp, bottom = 28.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LogoTile(36.dp)
            Spacer(Modifier.width(10.dp))
            Text("Phone Connect", style = Type.Title)
            Spacer(Modifier.weight(1f))
            if (step < 2) Text("Passer", style = Type.Small.copy(color = Brand.InkSoft),
                modifier = Modifier.clip(RoundedCornerShape(50)).clickable { done() }.padding(10.dp))
        }
        Spacer(Modifier.weight(0.6f))
        Crossfade(targetState = step, animationSpec = tween(400), label = "ob") { s ->
            Column {
                Box(Modifier.fillMaxWidth().height(230.dp), contentAlignment = Alignment.Center) {
                    when (s) {
                        0 -> CastIllustration(live = true, active = true, modifier = Modifier.fillMaxSize())
                        1 -> NetworkIllustration(Modifier.fillMaxSize())
                        else -> TapIllustration(Modifier.fillMaxSize())
                    }
                }
                Spacer(Modifier.height(36.dp))
                Text(listOf("ÉTAPE 1 SUR 3", "ÉTAPE 2 SUR 3", "ÉTAPE 3 SUR 3")[s], style = Type.Overline)
                Spacer(Modifier.height(10.dp))
                Text(
                    listOf("Votre téléphone,\nen grand.", "Même box,\nzéro code.", "Un appui,\nc'est en direct.")[s],
                    style = Type.Display
                )
                Spacer(Modifier.height(14.dp))
                Text(
                    listOf(
                        "Vidéos, photos, jeux, applis : tout ce qui s'affiche sur votre téléphone passe sur la TV, en plein écran et avec le son.",
                        "Votre Google TV peut rester branchée en Ethernet. Il suffit que le téléphone soit sur le Wi‑Fi de la même box. Pas de code, pas de QR code.",
                        "Android vous demandera d'autoriser la capture d'écran, et l'accès audio pour envoyer le son à la TV. Rien n'est enregistré ni envoyé ailleurs.",
                    )[s],
                    style = Type.Body
                )
            }
        }
        Spacer(Modifier.weight(1f))
        Row(verticalAlignment = Alignment.CenterVertically) {
            repeat(3) { i ->
                val w by animateDpAsState(if (i == step) 26.dp else 8.dp, label = "dot")
                Box(
                    Modifier.padding(end = 6.dp).height(8.dp).width(w).clip(RoundedCornerShape(50))
                        .background(if (i == step) Brand.SignalBrush else SolidColor(Brand.StrokeHi))
                )
            }
            Spacer(Modifier.weight(1f))
            PillButton(if (step < 2) "Suivant" else "Commencer") { if (step < 2) step++ else done() }
        }
    }
}

@Composable
private fun PillButton(text: String, onClick: () -> Unit) {
    Box(
        Modifier.height(54.dp).clip(RoundedCornerShape(50)).background(Brand.SignalBrush)
            .clickable(onClick = onClick).padding(horizontal = 28.dp),
        contentAlignment = Alignment.Center
    ) { Text(text, style = Type.Label) }
}

// ================================================================= Home

@Composable
private fun HomeScreen(a: UiActions, openSettings: () -> Unit) {
    val devices = CastManager.devices
    val state = CastManager.state
    val target = devices.firstOrNull { it.id == CastManager.lastDeviceId } ?: devices.firstOrNull()

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = Brand.Gutter).padding(top = 18.dp, bottom = 36.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LogoTile(42.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Phone Connect", style = Type.Title)
                Text("to TV", style = Type.Small)
            }
            RoundIcon(onClick = openSettings) {
                Icon(Icons.Filled.Settings, contentDescription = "Réglages", tint = Brand.Ink)
            }
        }

        Spacer(Modifier.height(22.dp))
        HeroCard(state, target)
        Spacer(Modifier.height(16.dp))

        when (state) {
            CastState.CASTING -> {
                StatsRow()
                Spacer(Modifier.height(14.dp))
                BigButton("Arrêter la diffusion", danger = true, onClick = a.stop)
            }
            CastState.CONNECTING -> BigButton("Connexion en cours…", loading = true, enabled = false, onClick = {})
            else -> {
                if (target == null) BigButton("Recherche de votre TV…", loading = true, enabled = false, onClick = {})
                else BigButton("Diffuser sur ${target.name}", onClick = { a.connect(target.id) })
            }
        }

        if (state == CastState.ERROR && CastManager.message.isNotEmpty()) {
            Spacer(Modifier.height(12.dp)); Banner(CastManager.message, Brand.Live)
        }
        if (!a.wifiOk()) {
            Spacer(Modifier.height(12.dp))
            Banner("Le téléphone n'est pas en Wi‑Fi. Connectez-le au Wi‑Fi de la box où est branchée la TV (la TV peut rester en Ethernet).", Brand.Amber)
        }
        if (a.vpnOn()) {
            Spacer(Modifier.height(12.dp))
            Banner("Un VPN est actif : il bloque souvent la détection de la TV. Coupez-le pendant la diffusion.", Brand.Amber)
        }

        SectionHeader("Vos écrans") {
            RoundIcon(onClick = a.refresh, size = 36.dp) {
                Icon(Icons.Filled.Refresh, contentDescription = "Actualiser", tint = Brand.InkMute, modifier = Modifier.size(20.dp))
            }
        }
        if (devices.isEmpty()) SearchingCard() else devices.forEach { d ->
            DeviceRow(
                d,
                isLast = d.id == CastManager.lastDeviceId,
                live = d.id == CastManager.connectedId && state == CastState.CASTING,
                busy = state == CastState.CONNECTING,
                onClick = { if (state != CastState.CONNECTING) a.connect(d.id) },
            )
            Spacer(Modifier.height(10.dp))
        }

        SectionHeader("Raccourcis")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ShortcutTile("Vidéo / Photo", "Qualité d'origine", Modifier.weight(1f), kind = 0, enabled = target != null) {
                target?.let { a.sendFile(it.id) }
            }
            ShortcutTile("Mode natif", "Sans délai, jeux", Modifier.weight(1f), kind = 1, onClick = a.native)
        }
        Spacer(Modifier.height(18.dp))
        HelpCard()
    }
}

@Composable
private fun SectionHeader(title: String, trailing: @Composable () -> Unit = {}) {
    Spacer(Modifier.height(28.dp))
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 10.dp)) {
        Text(title, style = Type.Title, modifier = Modifier.weight(1f))
        trailing()
    }
}

@Composable
private fun HeroCard(state: CastState, target: TvDevice?) {
    val live = state == CastState.CASTING
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(live) { while (live) { now = System.currentTimeMillis(); delay(1000) } }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(Brand.RCard + 4.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFF19243F), Color(0xFF111829))))
            .border(1.dp, Brand.Stroke, RoundedCornerShape(Brand.RCard + 4.dp))
            .padding(20.dp)
    ) {
        CastIllustration(live = live, active = live || state == CastState.CONNECTING, modifier = Modifier.fillMaxWidth().height(170.dp))
        Spacer(Modifier.height(18.dp))
        when (state) {
            CastState.CASTING -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LiveDot()
                    Spacer(Modifier.width(8.dp))
                    Text("EN DIRECT", style = Type.Overline.copy(color = Brand.Live))
                    Spacer(Modifier.width(10.dp))
                    val s = ((now - CastManager.castStartMs) / 1000).coerceAtLeast(0)
                    Text(String.format("%02d:%02d", s / 60, s % 60), style = Type.Small)
                }
                Spacer(Modifier.height(6.dp))
                Text(CastManager.connectedName ?: "Votre TV", style = Type.Headline)
                Text(CastManager.message.ifEmpty { "Votre écran est affiché sur la TV" }, style = Type.Body)
            }
            CastState.CONNECTING -> {
                Text("Connexion…", style = Type.Headline)
                Text(CastManager.message, style = Type.Body)
            }
            else -> {
                Text(if (target != null) "Prêt à diffuser" else "Recherche de vos écrans", style = Type.Headline)
                Text(
                    if (target != null) "Un appui et votre téléphone s'affiche sur ${target.name}."
                    else "Allumez votre Google TV, elle va apparaître ici.",
                    style = Type.Body
                )
            }
        }
    }
}

@Composable
private fun StatsRow() {
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1000); tick++ } }
    val chips = remember(tick) {
        buildList {
            if (CastManager.screenMode && LiveStats.height > 0) {
                add("${LiveStats.height}p")
                add("${LiveStats.fps} ips")
                add(String.format("%.1f Mb/s", LiveStats.kbps / 1000f))
                add(if (LiveStats.audio) "Son TV" else "Son tél.")
            } else add("Fichier en qualité d'origine")
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        chips.forEach { c ->
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(Brand.Signal.copy(alpha = 0.12f))
                    .border(1.dp, Brand.Signal.copy(alpha = 0.25f), RoundedCornerShape(50))
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) { Text(c, style = Type.Chip, maxLines = 1) }
        }
    }
}

@Composable
private fun BigButton(text: String, danger: Boolean = false, loading: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val brush = when {
        danger -> Brand.LiveBrush
        enabled -> Brand.SignalBrush
        else -> SolidColor(Brand.SurfaceHi)
    }
    Box(
        Modifier.fillMaxWidth().height(62.dp).clip(RoundedCornerShape(Brand.RControl + 2.dp)).background(brush)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 20.dp)) {
            if (loading) {
                CircularProgressIndicator(Modifier.size(18.dp), color = Brand.InkMute, strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
            } else if (!danger) {
                CastGlyph(Modifier.size(20.dp), Color.White)
                Spacer(Modifier.width(10.dp))
            }
            Text(text, style = Type.Label.copy(color = if (enabled || danger) Color.White else Brand.InkMute),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun DeviceRow(d: TvDevice, isLast: Boolean, live: Boolean, busy: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(Brand.RCard - 4.dp)).background(Brand.Surface)
            .border(1.dp, if (live) Brand.Ok.copy(alpha = 0.5f) else Brand.Stroke, RoundedCornerShape(Brand.RCard - 4.dp))
            .clickable(enabled = !busy && !live, onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(48.dp).clip(RoundedCornerShape(14.dp))
                .background(if (live) Brand.Ok.copy(alpha = 0.15f) else Brand.Signal.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) { TvGlyph(Modifier.size(26.dp), if (live) Brand.Ok else Brand.Signal) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(d.name, style = Type.BodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                when { live -> "En direct"; isLast -> "Dernière TV utilisée"; else -> d.description },
                style = Type.Small.copy(color = if (live) Brand.Ok else Brand.InkMute), maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        if (!live) {
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(Color(0x1FFFFFFF)).padding(horizontal = 14.dp, vertical = 8.dp)
            ) { Text("Diffuser", style = Type.Chip.copy(color = Brand.Ink)) }
        } else LiveDot()
    }
}

@Composable
private fun SearchingCard() {
    var showTips by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(8000); showTips = true }
    val t = rememberInfiniteTransition(label = "search")
    val pulse by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1800, easing = LinearEasing)), label = "pulse")
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(Brand.RCard - 4.dp)).background(Brand.Surface)
            .border(1.dp, Brand.Stroke, RoundedCornerShape(Brand.RCard - 4.dp)).padding(22.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Canvas(Modifier.size(70.dp)) {
            val c = Offset(size.width / 2, size.height / 2)
            for (k in 0..1) {
                val p = (pulse + k * 0.5f) % 1f
                drawCircle(Brand.Signal.copy(alpha = (1f - p) * 0.6f), size.minDimension / 2 * p, c, style = Stroke(3f))
            }
            drawCircle(Brand.SignalDiag, 8f, c)
        }
        Spacer(Modifier.height(10.dp))
        Text("Recherche des TV sur votre réseau…", style = Type.BodyStrong)
        AnimatedVisibility(showTips) {
            Text(
                "Toujours rien ? Vérifiez que la TV est allumée et que le téléphone est sur le Wi‑Fi de la même box.",
                style = Type.Small, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp)
            )
        }
    }
}

@Composable
private fun ShortcutTile(title: String, sub: String, modifier: Modifier, kind: Int, enabled: Boolean = true, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(Brand.RCard - 4.dp)).background(Brand.Surface)
            .border(1.dp, Brand.Stroke, RoundedCornerShape(Brand.RCard - 4.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else 0.5f)
            .padding(16.dp)
    ) {
        Box(
            Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(Brand.Aurora.copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center
        ) {
            if (kind == 0) PlayGlyph(Modifier.size(18.dp), Brand.Aurora) else BoltGlyph(Modifier.size(18.dp), Brand.Aurora)
        }
        Spacer(Modifier.height(12.dp))
        Text(title, style = Type.BodyStrong)
        Text(sub, style = Type.Small)
    }
}

@Composable
private fun Banner(text: String, color: Color) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(color.copy(alpha = 0.10f))
            .border(1.dp, color.copy(alpha = 0.35f), RoundedCornerShape(16.dp)).padding(14.dp)
    ) {
        Box(Modifier.padding(top = 6.dp).size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(10.dp))
        Text(text, style = Type.Small.copy(color = Brand.Ink))
    }
}

@Composable
private fun HelpCard() {
    var open by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(Brand.RCard - 4.dp)).background(Brand.Surface)
            .border(1.dp, Brand.Stroke, RoundedCornerShape(Brand.RCard - 4.dp))
            .clickable { open = !open }.padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("La TV n'apparaît pas ?", style = Type.BodyStrong, modifier = Modifier.weight(1f))
            Text(if (open) "Fermer" else "Aide", style = Type.Chip.copy(color = Brand.Signal))
        }
        AnimatedVisibility(open) {
            Column(Modifier.padding(top = 10.dp)) {
                listOf(
                    "TV en Ethernet : aucun souci si le câble va à la même box que le Wi‑Fi du téléphone.",
                    "Évitez le Wi‑Fi « invité » et les répéteurs/CPL réglés en routeur séparé.",
                    "Désactivez l'« isolation Wi‑Fi / AP isolation » de la box si l'option existe.",
                    "Coupez le VPN du téléphone.",
                    "Sur la TV : Paramètres › Système › Cast : « Toujours ».",
                    "Aucun code ni QR code : la connexion passe directement par Google Cast.",
                    "Astuce : ajoutez la tuile « Phone → TV » à vos réglages rapides pour diffuser depuis le volet de notifications.",
                ).forEach { Text("•  $it", style = Type.Small, modifier = Modifier.padding(vertical = 3.dp)) }
            }
        }
    }
}

// ================================================================= Settings

@Composable
private fun SettingsScreen(a: UiActions, back: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = Brand.Gutter).padding(top = 18.dp, bottom = 36.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RoundIcon(onClick = back) { Icon(Icons.Filled.ArrowBack, contentDescription = "Retour", tint = Brand.Ink) }
            Spacer(Modifier.width(14.dp))
            Column {
                Text("Réglages", style = Type.Headline)
                Text("Appliqués à la prochaine connexion", style = Type.Small)
            }
        }

        Section("Qualité d'image")
        ChoiceSetting("Résolution", "Max : idéal pour les TV 4K récentes", listOf("720p", "1080p", "Max 1440p"), Prefs.resolution) { Prefs.resolution = it }
        ChoiceSetting("Fluidité", "60 ips pour les vidéos et les jeux", listOf("30 ips", "60 ips"), Prefs.fps) { Prefs.fps = it }
        ChoiceSetting("Débit", "Plus haut = plus net, Wi‑Fi solide requis", listOf("Auto", "8", "12", "20", "30 Mb/s"), Prefs.bitrate) { Prefs.bitrate = it }

        Section("Affichage sur la TV")
        ChoiceSetting("Téléphone à la verticale", "À l'horizontale, l'image remplit toujours la TV", listOf("Fond flouté", "Bandes noires", "Zoom"), Prefs.portrait) { Prefs.portrait = it }
        ToggleSetting("Mode cinéma", "Pas de titre ni d'infos sur la TV, juste l'image", Prefs.cinema) { Prefs.cinema = it }

        Section("Réactivité")
        ChoiceSetting("Délai d'affichage", "Faible = plus réactif · Stable = Wi‑Fi faible", listOf("Faible", "Équilibré", "Stable"), Prefs.latency) { Prefs.latency = it }

        Section("Son")
        ToggleSetting(
            "Son sur la TV",
            if (Build.VERSION.SDK_INT >= 29) "Le son des vidéos, jeux et musiques sort sur la TV" else "Nécessite Android 10 ou plus récent",
            Prefs.audio && Build.VERSION.SDK_INT >= 29, enabled = Build.VERSION.SDK_INT >= 29
        ) { Prefs.audio = it }

        Section("Confort")
        ToggleSetting("Connexion automatique", "Diffuse sur la dernière TV dès l'ouverture", Prefs.autoConnect) { Prefs.autoConnect = it }
        ToggleSetting("Garder l'écran allumé", "Évite que la diffusion se coupe en veille", Prefs.keepScreenOn) { Prefs.keepScreenOn = it }

        Section("À propos")
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(Brand.RCard)).background(Brand.Surface)
                .border(1.dp, Brand.Stroke, RoundedCornerShape(Brand.RCard)).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            LogoTile(64.dp)
            Spacer(Modifier.height(12.dp))
            Text("Phone Connect to TV", style = Type.Title)
            Text("Version ${a.version}", style = Type.Small)
            Spacer(Modifier.height(10.dp))
            Text(
                "Pour Google TV, Android TV et Chromecast. Gratuit, sans publicité, sans compte. Tout reste sur votre réseau.",
                style = Type.Small, textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(14.dp))
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(Color(0x1FFFFFFF)).clickable { a.openUrl(REPO_URL) }
                    .padding(horizontal = 16.dp, vertical = 9.dp)
            ) { Text("Mises à jour sur GitHub", style = Type.Chip.copy(color = Brand.Ink)) }
            Spacer(Modifier.height(8.dp))
            Box(
                Modifier.clip(RoundedCornerShape(50)).clickable { Prefs.onboarded = false }
                    .padding(horizontal = 16.dp, vertical = 9.dp)
            ) { Text("Revoir la présentation", style = Type.Chip.copy(color = Brand.Signal)) }
        }

        Spacer(Modifier.height(18.dp))
        Text(
            "Les applis protégées (Netflix, Disney+, banques…) s'affichent en noir : c'est une protection d'Android. Utilisez leur bouton Cast intégré.",
            style = Type.Small
        )
    }
}

@Composable
private fun Section(title: String) {
    Spacer(Modifier.height(26.dp))
    Text(title.uppercase(), style = Type.Overline, modifier = Modifier.padding(start = 4.dp, bottom = 10.dp))
}

@Composable
private fun SettingCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(Brand.RCard - 4.dp)).background(Brand.Surface)
            .border(1.dp, Brand.Stroke, RoundedCornerShape(Brand.RCard - 4.dp)).padding(16.dp),
        content = content
    )
}

@Composable
private fun ChoiceSetting(title: String, sub: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    SettingCard {
        Text(title, style = Type.BodyStrong)
        Text(sub, style = Type.Small)
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0x14FFFFFF)).padding(4.dp)) {
            options.forEachIndexed { i, label ->
                val sel = i == selected
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                        .background(if (sel) Brand.SignalBrush else SolidColor(Color.Transparent))
                        .clickable { onSelect(i) }.padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(label, style = Type.Chip.copy(color = if (sel) Color.White else Brand.InkMute), maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun ToggleSetting(title: String, sub: String, value: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    SettingCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = Type.BodyStrong)
                Text(sub, style = Type.Small)
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = value, onCheckedChange = onChange, enabled = enabled,
                colors = SwitchDefaults.colors(
                    checkedTrackColor = Brand.Signal, checkedThumbColor = Color.White,
                    uncheckedTrackColor = Brand.SurfaceHi, uncheckedBorderColor = Brand.StrokeHi, uncheckedThumbColor = Brand.InkMute
                )
            )
        }
    }
}

// ================================================================= Illustrations

@Composable
private fun CastIllustration(live: Boolean, active: Boolean, modifier: Modifier) {
    val t = rememberInfiniteTransition(label = "waves")
    val phase by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart), label = "p")
    val glow by t.animateFloat(0.6f, 1f, infiniteRepeatable(tween(2200), RepeatMode.Reverse), label = "g")
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val tvW = w * 0.58f
        val tvH = tvW * 9f / 16f
        val tvX = w - tvW - w * 0.02f
        val tvY = (h - tvH) / 2f - h * 0.04f
        if (live) drawCircle(Brush.radialGradient(listOf(Brand.Aurora.copy(alpha = 0.35f * glow), Color.Transparent),
            center = Offset(tvX + tvW / 2, tvY + tvH / 2), radius = tvW * 0.75f), tvW * 0.75f, Offset(tvX + tvW / 2, tvY + tvH / 2))
        drawRoundRect(Color(0xFF0B1020), Offset(tvX - 6f, tvY - 6f), Size(tvW + 12f, tvH + 12f), CornerRadius(24f))
        drawRoundRect(Brand.StrokeHi, Offset(tvX - 6f, tvY - 6f), Size(tvW + 12f, tvH + 12f), CornerRadius(24f), style = Stroke(2f))
        val screen = if (live) Brush.linearGradient(
            listOf(Brand.Signal.copy(alpha = glow), Brand.Aurora.copy(alpha = glow), Brand.Glow.copy(alpha = glow * 0.8f)),
            start = Offset(tvX, tvY), end = Offset(tvX + tvW, tvY + tvH)
        ) else SolidColor(Color(0xFF18223B))
        drawRoundRect(screen, Offset(tvX, tvY), Size(tvW, tvH), CornerRadius(16f))
        if (live) {
            val pw = tvH * 0.42f; val ph = tvH * 0.82f
            drawRoundRect(Color(0x55000000), Offset(tvX + (tvW - pw) / 2, tvY + (tvH - ph) / 2), Size(pw, ph), CornerRadius(10f))
        }
        drawRoundRect(Brand.StrokeHi, Offset(tvX + tvW * 0.38f, tvY + tvH + 16f), Size(tvW * 0.24f, 6f), CornerRadius(3f))

        val phW = w * 0.15f; val phH = phW * 2.05f
        val phX = w * 0.03f; val phY = (h - phH) / 2f
        drawRoundRect(Color(0xFF0B1020), Offset(phX, phY), Size(phW, phH), CornerRadius(20f))
        drawRoundRect(Color(0x40FFFFFF), Offset(phX, phY), Size(phW, phH), CornerRadius(20f), style = Stroke(2f))
        drawRoundRect(if (active) Brand.SignalDiag else SolidColor(Color(0xFF18223B)),
            Offset(phX + 6f, phY + 10f), Size(phW - 12f, phH - 20f), CornerRadius(13f))

        val sx = phX + phW + 12f; val ex = tvX - 18f; val cy = h / 2f - h * 0.02f
        for (i in 0 until 5) {
            val base = i / 5f
            val p = if (active) (base + phase) % 1f else base
            val a = if (active) (1f - abs(p - 0.5f) * 2f).coerceIn(0.15f, 1f) else 0.18f
            drawCircle(Brand.Signal.copy(alpha = a), 4f + 3f * (if (active) a else 0f), Offset(sx + (ex - sx) * p, cy))
        }
    }
}

@Composable
private fun NetworkIllustration(modifier: Modifier) {
    val t = rememberInfiniteTransition(label = "net")
    val phase by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1800, easing = LinearEasing)), label = "p")
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val box = Offset(w * 0.5f, h * 0.24f)
        val phone = Offset(w * 0.18f, h * 0.72f)
        val tv = Offset(w * 0.8f, h * 0.72f)
        // links: dotted Wi‑Fi to phone, solid "cable" to TV
        for (i in 0 until 8) {
            val p = ((i / 8f) + phase) % 1f
            drawCircle(Brand.Signal.copy(alpha = 0.3f + 0.7f * (1 - p)), 4f, Offset(box.x + (phone.x - box.x) * p, box.y + (phone.y - box.y) * p))
        }
        drawLine(Brand.Aurora.copy(alpha = 0.8f), box, tv, 6f, StrokeCap.Round)
        // box
        drawRoundRect(Color(0xFF0B1020), Offset(box.x - w * 0.16f, box.y - h * 0.09f), Size(w * 0.32f, h * 0.18f), CornerRadius(20f))
        drawRoundRect(Brand.StrokeHi, Offset(box.x - w * 0.16f, box.y - h * 0.09f), Size(w * 0.32f, h * 0.18f), CornerRadius(20f), style = Stroke(2f))
        for (k in 0..2) drawCircle(if (k == 0) Brand.Ok else Brand.Signal, 5f, Offset(box.x - w * 0.07f + k * w * 0.07f, box.y))
        for (r in listOf(0.07f, 0.12f)) {
            drawArc(Brand.Signal, 225f, 90f, false, Offset(box.x - w * r, box.y - h * 0.09f - w * r * 0.6f), Size(w * r * 2, w * r * 2), style = Stroke(5f, cap = StrokeCap.Round))
        }
        // phone
        drawRoundRect(Color(0xFF0B1020), Offset(phone.x - w * 0.07f, phone.y - w * 0.14f), Size(w * 0.14f, w * 0.28f), CornerRadius(18f))
        drawRoundRect(Brand.SignalDiag, Offset(phone.x - w * 0.07f + 6f, phone.y - w * 0.14f + 10f), Size(w * 0.14f - 12f, w * 0.28f - 20f), CornerRadius(12f))
        // tv
        drawRoundRect(Color(0xFF0B1020), Offset(tv.x - w * 0.17f, tv.y - w * 0.1f), Size(w * 0.34f, w * 0.2f), CornerRadius(16f))
        drawRoundRect(Brand.SignalDiag, Offset(tv.x - w * 0.17f + 6f, tv.y - w * 0.1f + 6f), Size(w * 0.34f - 12f, w * 0.2f - 12f), CornerRadius(10f))
    }
}

@Composable
private fun TapIllustration(modifier: Modifier) {
    val t = rememberInfiniteTransition(label = "tap")
    val p by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1500, easing = LinearEasing)), label = "p")
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val c = Offset(w / 2, h / 2)
        for (k in 0..2) {
            val q = (p + k / 3f) % 1f
            drawCircle(Brand.Signal.copy(alpha = (1 - q) * 0.5f), h * 0.18f + h * 0.3f * q, c, style = Stroke(3f))
        }
        drawCircle(Brand.SignalDiag, h * 0.18f, c)
        val s = h * 0.16f
        drawLine(Color.White, Offset(c.x - s * 0.55f, c.y - s * 0.1f), Offset(c.x - s * 0.55f, c.y - s * 0.5f), 6f, StrokeCap.Round)
        drawLine(Color.White, Offset(c.x - s * 0.55f, c.y - s * 0.5f), Offset(c.x + s * 0.55f, c.y - s * 0.5f), 6f, StrokeCap.Round)
        drawLine(Color.White, Offset(c.x + s * 0.55f, c.y - s * 0.5f), Offset(c.x + s * 0.55f, c.y + s * 0.5f), 6f, StrokeCap.Round)
        drawLine(Color.White, Offset(c.x + s * 0.55f, c.y + s * 0.5f), Offset(c.x + s * 0.1f, c.y + s * 0.5f), 6f, StrokeCap.Round)
        val o = Offset(c.x - s * 0.55f, c.y + s * 0.5f)
        drawCircle(Color.White, 5f, o)
        for (r in listOf(0.35f, 0.65f)) {
            drawArc(Color.White, 270f, 90f, false, Offset(o.x - s * r, o.y - s * r), Size(s * r * 2, s * r * 2), style = Stroke(6f, cap = StrokeCap.Round))
        }
    }
}

// ================================================================= Brand pieces

@Composable
fun LogoTile(size: Dp) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * 0.3f)).background(Brand.SignalDiag),
        contentAlignment = Alignment.Center
    ) { LogoMark(Modifier.size(size * 0.78f)) }
}

/** The brand mark (phone beaming to a screen), drawn from the same geometry as the app icon. */
@Composable
private fun LogoMark(modifier: Modifier) {
    Canvas(modifier) {
        val k = size.width / 62f
        fun o(x: Float, y: Float) = Offset((x - 23f) * k, (y - 24f) * k)
        val sw = 5f * k
        // screen outline
        drawLine(Color.White, o(40f, 33f), o(75f, 33f), sw, StrokeCap.Round)
        drawArc(Color.White, 270f, 90f, false, o(68f, 33f), Size(14f * k, 14f * k), style = Stroke(sw, cap = StrokeCap.Round))
        drawLine(Color.White, o(82f, 40f), o(82f, 63f), sw, StrokeCap.Round)
        drawArc(Color.White, 0f, 90f, false, o(68f, 56f), Size(14f * k, 14f * k), style = Stroke(sw, cap = StrokeCap.Round))
        drawLine(Color.White, o(75f, 70f), o(64f, 70f), sw, StrokeCap.Round)
        drawArc(Color.White, 180f, 90f, false, o(33f, 33f), Size(14f * k, 14f * k), style = Stroke(sw, cap = StrokeCap.Round))
        drawLine(Color.White, o(56f, 77f), o(70f, 77f), sw, StrokeCap.Round)
        // phone
        drawRoundRect(Color.White, o(26f, 48f), Size(20f * k, 33f * k), CornerRadius(5f * k))
        drawRoundRect(Color(0xFF5A72F5), o(29.5f, 52.5f), Size(13f * k, 22f * k), CornerRadius(2.5f * k))
        // beam
        drawArc(Color.White, 270f, 90f, false, o(39f, 52f), Size(24f * k, 24f * k), style = Stroke(4.5f * k, cap = StrokeCap.Round))
        drawArc(Color.White.copy(alpha = 0.75f), 270f, 90f, false, o(31f, 42f), Size(42f * k, 42f * k), style = Stroke(4.5f * k, cap = StrokeCap.Round))
    }
}

@Composable
private fun RoundIcon(onClick: () -> Unit, size: Dp = 42.dp, content: @Composable () -> Unit) {
    Box(
        Modifier.size(size).clip(CircleShape).background(Color(0x14FFFFFF))
            .border(1.dp, Brand.Stroke, CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { content() }
}

@Composable
private fun LiveDot() {
    val t = rememberInfiniteTransition(label = "live")
    val a by t.animateFloat(0.35f, 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "a")
    Box(Modifier.size(10.dp).clip(CircleShape).background(Brand.Live.copy(alpha = a)))
}

@Composable
private fun TvGlyph(modifier: Modifier, color: Color) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        drawRoundRect(color, Offset(w * 0.06f, h * 0.14f), Size(w * 0.88f, h * 0.58f), CornerRadius(w * 0.1f), style = Stroke(w * 0.09f))
        drawLine(color, Offset(w * 0.32f, h * 0.88f), Offset(w * 0.68f, h * 0.88f), w * 0.09f, StrokeCap.Round)
    }
}

@Composable
private fun PlayGlyph(modifier: Modifier, color: Color) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(w * 0.25f, h * 0.15f); lineTo(w * 0.85f, h * 0.5f); lineTo(w * 0.25f, h * 0.85f); close()
        }
        drawPath(path, color)
    }
}

@Composable
private fun BoltGlyph(modifier: Modifier, color: Color) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(w * 0.6f, 0f); lineTo(w * 0.15f, h * 0.58f); lineTo(w * 0.48f, h * 0.58f)
            lineTo(w * 0.38f, h); lineTo(w * 0.85f, h * 0.4f); lineTo(w * 0.52f, h * 0.4f); close()
        }
        drawPath(path, color)
    }
}

@Composable
private fun CastGlyph(modifier: Modifier, color: Color) {
    Canvas(modifier) { drawCast(color) }
}

private fun DrawScope.drawCast(color: Color) {
    val w = size.width; val h = size.height; val sw = w * 0.1f
    drawLine(color, Offset(w * 0.08f, h * 0.38f), Offset(w * 0.08f, h * 0.15f), sw, StrokeCap.Round)
    drawLine(color, Offset(w * 0.08f, h * 0.15f), Offset(w * 0.92f, h * 0.15f), sw, StrokeCap.Round)
    drawLine(color, Offset(w * 0.92f, h * 0.15f), Offset(w * 0.92f, h * 0.85f), sw, StrokeCap.Round)
    drawLine(color, Offset(w * 0.92f, h * 0.85f), Offset(w * 0.6f, h * 0.85f), sw, StrokeCap.Round)
    val o = Offset(w * 0.08f, h * 0.85f)
    drawCircle(color, sw * 0.8f, o)
    for (r in listOf(0.24f, 0.42f)) {
        drawArc(color, 270f, 90f, false, Offset(o.x - w * r, o.y - h * r), Size(w * r * 2, h * r * 2), style = Stroke(sw, cap = StrokeCap.Round))
    }
}

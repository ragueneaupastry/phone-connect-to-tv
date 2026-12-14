package com.phoneconnect.tv

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private val BgTop = Color(0xFF0D1322)
private val BgBottom = Color(0xFF070B14)
private val CardBg = Color(0xFF141C2E)
private val CardBorder = Color(0x1AFFFFFF)
private val TextHi = Color(0xFFF2F5FA)
private val TextLo = Color(0xFF8D97AD)
private val Accent1 = Color(0xFF4F8BFF)
private val Accent2 = Color(0xFF9B6BFF)
private val LiveRed = Color(0xFFFF4D5E)
private val OkGreen = Color(0xFF3DDC97)
private val Warn = Color(0xFFFFC857)
private val AccentBrush = Brush.horizontalGradient(listOf(Accent1, Accent2))

class UiActions(
    val connect: (String) -> Unit,
    val sendFile: (String) -> Unit,
    val stop: () -> Unit,
    val refresh: () -> Unit,
    val native: () -> Unit,
    val wifiOk: () -> Boolean,
    val vpnOn: () -> Boolean,
)

@Composable
fun AppRoot(a: UiActions) {
    MaterialTheme(colorScheme = darkColorScheme(primary = Accent1, secondary = Accent2, background = BgBottom, surface = CardBg)) {
        var screen by remember { mutableIntStateOf(0) }
        BackHandler(enabled = screen != 0) { screen = 0 }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(BgTop, BgBottom)))) {
            Crossfade(targetState = screen, label = "screen") { s ->
                if (s == 0) HomeScreen(a) { screen = 1 } else SettingsScreen { screen = 0 }
            }
        }
    }
}

// ---------------------------------------------------------------- Home

@Composable
private fun HomeScreen(a: UiActions, openSettings: () -> Unit) {
    val devices = CastManager.devices
    val state = CastManager.state
    val target = devices.firstOrNull { it.id == CastManager.lastDeviceId } ?: devices.firstOrNull()

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp).padding(top = 18.dp, bottom = 32.dp)
    ) {
        // Top bar
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(AccentBrush),
                contentAlignment = Alignment.Center
            ) { CastGlyph(Modifier.size(22.dp), Color.White) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Phone Connect", color = TextHi, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Text("to TV", color = TextLo, fontSize = 13.sp)
            }
            RoundIcon(onClick = openSettings) {
                Icon(Icons.Filled.Settings, contentDescription = "Réglages", tint = TextHi)
            }
        }

        Spacer(Modifier.height(20.dp))
        HeroCard(state, target)
        Spacer(Modifier.height(16.dp))

        // Main action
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
            Spacer(Modifier.height(12.dp))
            Banner(CastManager.message, LiveRed)
        }
        if (!a.wifiOk()) {
            Spacer(Modifier.height(12.dp))
            Banner("Le téléphone n'est pas en Wi‑Fi. Connectez-le au Wi‑Fi de la box où est branchée la TV (la TV peut rester en Ethernet).", Warn)
        }
        if (a.vpnOn()) {
            Spacer(Modifier.height(12.dp))
            Banner("Un VPN est actif : il bloque souvent la détection de la TV. Coupez-le pendant la diffusion.", Warn)
        }

        // Devices
        Spacer(Modifier.height(26.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Vos écrans", color = TextHi, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            RoundIcon(onClick = a.refresh, size = 36) {
                Icon(Icons.Filled.Refresh, contentDescription = "Actualiser", tint = TextLo, modifier = Modifier.size(20.dp))
            }
        }
        Spacer(Modifier.height(8.dp))
        if (devices.isEmpty()) {
            SearchingCard()
        } else {
            devices.forEach { d ->
                DeviceRow(
                    d,
                    isLast = d.id == CastManager.lastDeviceId,
                    live = d.id == CastManager.connectedId && state == CastState.CASTING,
                    busy = state == CastState.CONNECTING,
                    onClick = { if (state != CastState.CONNECTING) a.connect(d.id) },
                )
                Spacer(Modifier.height(10.dp))
            }
        }

        // Shortcuts
        Spacer(Modifier.height(18.dp))
        Text("Raccourcis", color = TextHi, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ShortcutTile("Vidéo / Photo", "Qualité d'origine", Modifier.weight(1f), enabled = target != null) {
                target?.let { a.sendFile(it.id) }
            }
            ShortcutTile("Mode natif", "Sans délai, jeux", Modifier.weight(1f), onClick = a.native)
        }

        Spacer(Modifier.height(18.dp))
        HelpCard()
    }
}

@Composable
private fun HeroCard(state: CastState, target: TvDevice?) {
    val live = state == CastState.CASTING
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(live) {
        while (live) { now = System.currentTimeMillis(); delay(1000) }
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFF18233D), Color(0xFF111827))))
            .border(1.dp, CardBorder, RoundedCornerShape(28.dp))
            .padding(20.dp)
    ) {
        CastIllustration(state, Modifier.fillMaxWidth().height(170.dp))
        Spacer(Modifier.height(16.dp))
        when (state) {
            CastState.CASTING -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LiveDot()
                    Spacer(Modifier.width(8.dp))
                    Text("EN DIRECT", color = LiveRed, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                    Spacer(Modifier.width(10.dp))
                    val s = ((now - CastManager.castStartMs) / 1000).coerceAtLeast(0)
                    Text(String.format("%02d:%02d", s / 60, s % 60), color = TextLo, fontSize = 12.sp)
                }
                Spacer(Modifier.height(6.dp))
                Text(CastManager.connectedName ?: "Votre TV", color = TextHi, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                Text(CastManager.message.ifEmpty { "Votre écran est affiché sur la TV" }, color = TextLo, fontSize = 14.sp)
            }
            CastState.CONNECTING -> {
                Text("Connexion…", color = TextHi, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                Text(CastManager.message, color = TextLo, fontSize = 14.sp)
            }
            else -> {
                Text(if (target != null) "Prêt à diffuser" else "Recherche de vos écrans",
                    color = TextHi, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    if (target != null) "Un appui et votre téléphone s'affiche sur ${target.name}"
                    else "Allumez votre Google TV, elle va apparaître ici",
                    color = TextLo, fontSize = 14.sp
                )
            }
        }
    }
}

@Composable
private fun CastIllustration(state: CastState, modifier: Modifier) {
    val t = rememberInfiniteTransition(label = "waves")
    val phase by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart), label = "p")
    val glow by t.animateFloat(0.55f, 1f, infiniteRepeatable(tween(2200), RepeatMode.Reverse), label = "g")
    val live = state == CastState.CASTING
    val active = state == CastState.CONNECTING || live

    Canvas(modifier) {
        val w = size.width
        val h = size.height
        // TV
        val tvW = w * 0.58f
        val tvH = tvW * 9f / 16f
        val tvX = w - tvW - w * 0.02f
        val tvY = (h - tvH) / 2f - h * 0.04f
        drawRoundRect(Color(0xFF0B1020), Offset(tvX - 6f, tvY - 6f), Size(tvW + 12f, tvH + 12f), CornerRadius(22f))
        drawRoundRect(Color(0x33FFFFFF), Offset(tvX - 6f, tvY - 6f), Size(tvW + 12f, tvH + 12f), CornerRadius(22f), style = Stroke(2f))
        val screenBrush = if (live) Brush.linearGradient(
            listOf(Accent1.copy(alpha = glow), Accent2.copy(alpha = glow), Color(0xFFFF7AA8).copy(alpha = glow * 0.8f)),
            start = Offset(tvX, tvY), end = Offset(tvX + tvW, tvY + tvH)
        ) else SolidColor(Color(0xFF1A2440))
        drawRoundRect(screenBrush, Offset(tvX, tvY), Size(tvW, tvH), CornerRadius(14f))
        if (live) {
            // mirrored phone silhouette on the TV
            val pw = tvH * 0.42f
            val ph = tvH * 0.82f
            drawRoundRect(Color(0x55000000), Offset(tvX + (tvW - pw) / 2, tvY + (tvH - ph) / 2), Size(pw, ph), CornerRadius(10f))
        }
        // stand
        drawRoundRect(Color(0x33FFFFFF), Offset(tvX + tvW * 0.38f, tvY + tvH + 14f), Size(tvW * 0.24f, 6f), CornerRadius(3f))

        // Phone
        val phW = w * 0.15f
        val phH = phW * 2.05f
        val phX = w * 0.03f
        val phY = (h - phH) / 2f
        drawRoundRect(Color(0xFF0B1020), Offset(phX, phY), Size(phW, phH), CornerRadius(18f))
        drawRoundRect(Color(0x40FFFFFF), Offset(phX, phY), Size(phW, phH), CornerRadius(18f), style = Stroke(2f))
        drawRoundRect(
            if (active) AccentBrush else SolidColor(Color(0xFF1A2440)),
            Offset(phX + 6f, phY + 10f), Size(phW - 12f, phH - 20f), CornerRadius(12f)
        )

        // Waves between phone and TV
        val startX = phX + phW + 10f
        val endX = tvX - 16f
        val cy = h / 2f - h * 0.02f
        val count = 5
        for (i in 0 until count) {
            val base = i / count.toFloat()
            val p = if (active) (base + phase) % 1f else base
            val x = startX + (endX - startX) * p
            val a = if (active) (1f - kotlin.math.abs(p - 0.5f) * 2f).coerceIn(0.15f, 1f) else 0.18f
            val r = 4f + 3f * (if (active) a else 0f)
            drawCircle(Accent1.copy(alpha = a), r, Offset(x, cy))
        }
    }
}

@Composable
private fun StatsRow() {
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1000); tick++ } }
    @Suppress("UNUSED_EXPRESSION") tick
    val chips = buildList {
        if (CastManager.screenMode && LiveStats.height > 0) {
            add("${LiveStats.height}p")
            add("${LiveStats.fps} ips")
            add(String.format("%.1f Mb/s", LiveStats.kbps / 1000f))
            add(if (LiveStats.audio) "Son TV" else "Son téléphone")
        } else add("Fichier en qualité d'origine")
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        chips.forEach { c ->
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(Color(0x1A4F8BFF))
                    .border(1.dp, Color(0x334F8BFF), RoundedCornerShape(50))
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) { Text(c, color = Color(0xFFBFD3FF), fontSize = 12.sp, maxLines = 1) }
        }
    }
}

@Composable
private fun BigButton(text: String, danger: Boolean = false, loading: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val brush = when {
        danger -> Brush.horizontalGradient(listOf(Color(0xFFFF5F6D), Color(0xFFE0355B)))
        enabled -> AccentBrush
        else -> SolidColor(Color(0xFF1E2840))
    }
    Box(
        Modifier.fillMaxWidth().height(60.dp).clip(RoundedCornerShape(20.dp)).background(brush)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (loading) {
                CircularProgressIndicator(Modifier.size(18.dp), color = TextLo, strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
            } else if (!danger) {
                CastGlyph(Modifier.size(20.dp), Color.White)
                Spacer(Modifier.width(10.dp))
            }
            Text(text, color = if (enabled || danger) Color.White else TextLo, fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun DeviceRow(d: TvDevice, isLast: Boolean, live: Boolean, busy: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(CardBg)
            .border(1.dp, if (live) OkGreen.copy(alpha = 0.5f) else CardBorder, RoundedCornerShape(20.dp))
            .clickable(enabled = !busy && !live, onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(48.dp).clip(RoundedCornerShape(14.dp))
                .background(if (live) OkGreen.copy(alpha = 0.15f) else Color(0x1A4F8BFF)),
            contentAlignment = Alignment.Center
        ) { TvGlyph(Modifier.size(26.dp), if (live) OkGreen else Accent1) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(d.name, color = TextHi, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                when { live -> "En direct"; isLast -> "Dernière TV utilisée"; else -> d.description },
                color = if (live) OkGreen else TextLo, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        if (!live) {
            Box(
                Modifier.clip(RoundedCornerShape(50)).background(Color(0x1FFFFFFF)).padding(horizontal = 14.dp, vertical = 8.dp)
            ) { Text("Diffuser", color = TextHi, fontSize = 13.sp, fontWeight = FontWeight.Medium) }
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
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(CardBg)
            .border(1.dp, CardBorder, RoundedCornerShape(20.dp)).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Canvas(Modifier.size(64.dp)) {
            val c = Offset(size.width / 2, size.height / 2)
            for (k in 0..1) {
                val p = (pulse + k * 0.5f) % 1f
                drawCircle(Accent1.copy(alpha = (1f - p) * 0.6f), size.minDimension / 2 * p, c, style = Stroke(3f))
            }
            drawCircle(Accent1, 7f, c)
        }
        Spacer(Modifier.height(10.dp))
        Text("Recherche des TV sur votre réseau…", color = TextHi, fontSize = 15.sp)
        AnimatedVisibility(showTips) {
            Text(
                "Toujours rien ? Vérifiez que la TV est allumée et que le téléphone est sur le Wi‑Fi de la même box. Voir l'aide ci-dessous.",
                color = TextLo, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp)
            )
        }
    }
}

@Composable
private fun ShortcutTile(title: String, sub: String, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(20.dp)).background(CardBg)
            .border(1.dp, CardBorder, RoundedCornerShape(20.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else 0.5f)
            .padding(16.dp)
    ) {
        Text(title, color = TextHi, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Text(sub, color = TextLo, fontSize = 12.sp)
    }
}

@Composable
private fun Banner(text: String, color: Color) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(color.copy(alpha = 0.10f))
            .border(1.dp, color.copy(alpha = 0.35f), RoundedCornerShape(16.dp)).padding(14.dp)
    ) {
        Box(Modifier.padding(top = 5.dp).size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(10.dp))
        Text(text, color = TextHi, fontSize = 13.sp)
    }
}

@Composable
private fun HelpCard() {
    var open by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(CardBg)
            .border(1.dp, CardBorder, RoundedCornerShape(20.dp))
            .clickable { open = !open }.padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("La TV n'apparaît pas ?", color = TextHi, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Text(if (open) "Fermer" else "Aide", color = Accent1, fontSize = 13.sp)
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
                    "Astuce : ajoutez la tuile « Phone → TV » dans vos réglages rapides pour diffuser depuis le volet de notifications.",
                ).forEach {
                    Text("•  $it", color = TextLo, fontSize = 13.sp, modifier = Modifier.padding(vertical = 3.dp))
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Settings

@Composable
private fun SettingsScreen(back: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp).padding(top = 18.dp, bottom = 32.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RoundIcon(onClick = back) { Icon(Icons.Filled.ArrowBack, contentDescription = "Retour", tint = TextHi) }
            Spacer(Modifier.width(12.dp))
            Text("Réglages", color = TextHi, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(8.dp))
        Text("Appliqués à la prochaine connexion.", color = TextLo, fontSize = 13.sp, modifier = Modifier.padding(start = 4.dp))

        Section("Qualité d'image")
        ChoiceSetting("Résolution", "Max : idéal pour les TV 4K récentes", listOf("720p", "1080p", "Max 1440p"), Prefs.resolution) { Prefs.resolution = it }
        ChoiceSetting("Fluidité", "60 ips pour les vidéos et les jeux", listOf("30 ips", "60 ips"), Prefs.fps) { Prefs.fps = it }
        ChoiceSetting("Débit", "Plus haut = image plus nette, Wi‑Fi solide requis", listOf("Auto", "8", "12", "20", "30 Mb/s"), Prefs.bitrate) { Prefs.bitrate = it }

        Section("Affichage sur la TV")
        ChoiceSetting("Téléphone à la verticale", "En horizontal, l'image remplit toujours la TV", listOf("Fond flouté", "Bandes noires", "Zoom"), Prefs.portrait) { Prefs.portrait = it }
        ToggleSetting("Mode cinéma", "Pas de titre ni d'infos sur la TV, juste l'image", Prefs.cinema) { Prefs.cinema = it }

        Section("Réactivité")
        ChoiceSetting("Délai d'affichage", "Faible = plus réactif · Stable = Wi‑Fi faible", listOf("Faible", "Équilibré", "Stable"), Prefs.latency) { Prefs.latency = it }

        Section("Son")
        ToggleSetting(
            "Son sur la TV",
            if (Build.VERSION.SDK_INT >= 29) "Le son des vidéos, jeux et musiques sort sur la TV"
            else "Nécessite Android 10 ou plus récent",
            Prefs.audio && Build.VERSION.SDK_INT >= 29, enabled = Build.VERSION.SDK_INT >= 29
        ) { Prefs.audio = it }

        Section("Confort")
        ToggleSetting("Connexion automatique", "Diffuse sur la dernière TV dès l'ouverture de l'app", Prefs.autoConnect) { Prefs.autoConnect = it }
        ToggleSetting("Garder l'écran allumé", "Évite que la diffusion se coupe quand le téléphone se met en veille", Prefs.keepScreenOn) { Prefs.keepScreenOn = it }

        Spacer(Modifier.height(24.dp))
        Text(
            "Les applis protégées (Netflix, Disney+, banques…) apparaissent en noir : c'est une protection d'Android. " +
                "Pour ces applis, utilisez leur bouton Cast intégré.",
            color = TextLo, fontSize = 12.sp
        )
    }
}

@Composable
private fun Section(title: String) {
    Spacer(Modifier.height(24.dp))
    Text(title.uppercase(), color = Accent1, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp,
        modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
}

@Composable
private fun SettingCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(20.dp)).background(CardBg)
            .border(1.dp, CardBorder, RoundedCornerShape(20.dp)).padding(16.dp),
        content = content
    )
}

@Composable
private fun ChoiceSetting(title: String, sub: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    SettingCard {
        Text(title, color = TextHi, fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Text(sub, color = TextLo, fontSize = 12.sp)
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0x14FFFFFF)).padding(4.dp)
        ) {
            options.forEachIndexed { i, label ->
                val sel = i == selected
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                        .background(if (sel) AccentBrush else SolidColor(Color.Transparent))
                        .clickable { onSelect(i) }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(label, color = if (sel) Color.White else TextLo, fontSize = 12.sp,
                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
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
                Text(title, color = TextHi, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(sub, color = TextLo, fontSize = 12.sp)
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = value, onCheckedChange = onChange, enabled = enabled,
                colors = SwitchDefaults.colors(checkedTrackColor = Accent1, checkedThumbColor = Color.White)
            )
        }
    }
}

// ---------------------------------------------------------------- Small pieces

@Composable
private fun RoundIcon(onClick: () -> Unit, size: Int = 42, content: @Composable () -> Unit) {
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(Color(0x14FFFFFF)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { content() }
}

@Composable
private fun LiveDot() {
    val t = rememberInfiniteTransition(label = "live")
    val a by t.animateFloat(0.35f, 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "a")
    Box(Modifier.size(10.dp).clip(CircleShape).background(LiveRed.copy(alpha = a)))
}

@Composable
private fun TvGlyph(modifier: Modifier, color: Color) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        drawRoundRect(color, Offset(w * 0.06f, h * 0.14f), Size(w * 0.88f, h * 0.58f), CornerRadius(w * 0.1f), style = Stroke(w * 0.09f))
        drawLine(color, Offset(w * 0.32f, h * 0.88f), Offset(w * 0.68f, h * 0.88f), w * 0.09f, StrokeCap.Round)
    }
}

@Composable
private fun CastGlyph(modifier: Modifier, color: Color) {
    Canvas(modifier) { drawCast(color) }
}

private fun DrawScope.drawCast(color: Color) {
    val w = size.width
    val h = size.height
    val sw = w * 0.1f
    // frame
    drawLine(color, Offset(w * 0.08f, h * 0.38f), Offset(w * 0.08f, h * 0.15f), sw, StrokeCap.Round)
    drawLine(color, Offset(w * 0.08f, h * 0.15f), Offset(w * 0.92f, h * 0.15f), sw, StrokeCap.Round)
    drawLine(color, Offset(w * 0.92f, h * 0.15f), Offset(w * 0.92f, h * 0.85f), sw, StrokeCap.Round)
    drawLine(color, Offset(w * 0.92f, h * 0.85f), Offset(w * 0.6f, h * 0.85f), sw, StrokeCap.Round)
    // waves
    val o = Offset(w * 0.08f, h * 0.85f)
    drawCircle(color, sw * 0.8f, o)
    for (r in listOf(0.24f, 0.42f)) {
        drawArc(color, 270f, 90f, false, Offset(o.x - w * r, o.y - h * r), Size(w * r * 2, h * r * 2), style = Stroke(sw, cap = StrokeCap.Round))
    }
}

package com.phoneconnect.tv

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp

/**
 * Phone Connect — design system.
 * Graphite surfaces, warm off-white type, a single signal colour used only for "live" and focus.
 * Inter for the interface, Sora reserved for large titles.
 */
object Brand {
    val Bg = Color(0xFF0F1012)
    val Surface = Color(0xFF17181B)
    val Raised = Color(0xFF1F2124)
    val Line = Color(0xFF2A2C30)
    val Ink = Color(0xFFEDEDEB)
    val Ink2 = Color(0xFFA3A6AC)
    val Ink3 = Color(0xFF6E7279)
    val Signal = Color(0xFFFF5A36)
    val Ok = Color(0xFF4CC38A)
    val Warn = Color(0xFFE8B04B)
}

object Fonts {
    val Sora = FontFamily(Font(R.font.sora_semibold, FontWeight.SemiBold), Font(R.font.sora_bold, FontWeight.Bold))
    val Inter = FontFamily(
        Font(R.font.inter_regular, FontWeight.Normal),
        Font(R.font.inter_medium, FontWeight.Medium),
        Font(R.font.inter_semibold, FontWeight.SemiBold),
    )
}

object Type {
    val Display = TextStyle(fontFamily = Fonts.Sora, fontWeight = FontWeight.SemiBold, fontSize = 30.sp, lineHeight = 36.sp, letterSpacing = (-0.6).sp, color = Brand.Ink)
    val Title = TextStyle(fontFamily = Fonts.Inter, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 22.sp, color = Brand.Ink)
    val Body = TextStyle(fontFamily = Fonts.Inter, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 22.sp, color = Brand.Ink2)
    val Row = TextStyle(fontFamily = Fonts.Inter, fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 21.sp, color = Brand.Ink)
    val Meta = TextStyle(fontFamily = Fonts.Inter, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 18.sp, color = Brand.Ink3)
    val Label = TextStyle(fontFamily = Fonts.Inter, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = Brand.Bg)
    val Overline = TextStyle(fontFamily = Fonts.Inter, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, letterSpacing = 1.4.sp, color = Brand.Ink3)
    val Value = TextStyle(fontFamily = Fonts.Inter, fontWeight = FontWeight.Medium, fontSize = 20.sp, color = Brand.Ink, fontFeatureSettings = "tnum")
    val Mono = TextStyle(fontFamily = Fonts.Inter, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, color = Brand.Ink, fontFeatureSettings = "tnum", textAlign = TextAlign.Center)
}

@Composable
fun BrandTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Brand.Ink, onPrimary = Brand.Bg, secondary = Brand.Signal,
            background = Brand.Bg, surface = Brand.Surface, onSurface = Brand.Ink, onBackground = Brand.Ink,
        ),
        typography = Typography(bodyLarge = Type.Body, bodyMedium = Type.Body, titleMedium = Type.Title),
        content = content
    )
}

/** Brand mark (phone sending to a screen), same geometry as the app icon. */
@Composable
fun LogoMark(modifier: Modifier, ink: Color = Brand.Ink, accent: Color = Brand.Signal, cutout: Color = Brand.Raised) {
    Canvas(modifier) {
        val k = size.width / 62f
        fun o(x: Float, y: Float) = Offset((x - 23f) * k, (y - 24f) * k)
        val sw = 5f * k
        drawLine(ink, o(40f, 33f), o(75f, 33f), sw, StrokeCap.Round)
        drawArc(ink, 270f, 90f, false, o(68f, 33f), Size(14f * k, 14f * k), style = Stroke(sw, cap = StrokeCap.Round))
        drawLine(ink, o(82f, 40f), o(82f, 63f), sw, StrokeCap.Round)
        drawArc(ink, 0f, 90f, false, o(68f, 56f), Size(14f * k, 14f * k), style = Stroke(sw, cap = StrokeCap.Round))
        drawLine(ink, o(75f, 70f), o(64f, 70f), sw, StrokeCap.Round)
        drawArc(ink, 180f, 90f, false, o(33f, 33f), Size(14f * k, 14f * k), style = Stroke(sw, cap = StrokeCap.Round))
        drawLine(ink, o(56f, 77f), o(70f, 77f), sw, StrokeCap.Round)
        drawRoundRect(ink, o(26f, 48f), Size(20f * k, 33f * k), CornerRadius(5f * k))
        drawRoundRect(cutout, o(29.5f, 52.5f), Size(13f * k, 22f * k), CornerRadius(2.5f * k))
        drawArc(ink, 270f, 90f, false, o(39f, 52f), Size(24f * k, 24f * k), style = Stroke(4.5f * k, cap = StrokeCap.Round))
        drawArc(accent, 270f, 90f, false, o(31f, 42f), Size(42f * k, 42f * k), style = Stroke(4.5f * k, cap = StrokeCap.Round))
    }
}

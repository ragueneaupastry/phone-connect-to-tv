package com.phoneconnect.tv

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Phone Connect — design system.
 * Mood: "salon de nuit" — deep navy surfaces, an electric blue → violet signal,
 * a warm coral for live states. Sora for headlines, Inter for everything else.
 */
object Brand {
    // Surfaces
    val Night = Color(0xFF0A0F1C)
    val NightTop = Color(0xFF0E1526)
    val Deep = Color(0xFF070B14)
    val Surface = Color(0xFF131B2D)
    val SurfaceHi = Color(0xFF1A2338)
    val Stroke = Color(0x1AFFFFFF)
    val StrokeHi = Color(0x33FFFFFF)

    // Text
    val Ink = Color(0xFFF3F6FB)
    val InkSoft = Color(0xFFB7C0D3)
    val InkMute = Color(0xFF7F8AA3)

    // Signal
    val Signal = Color(0xFF4F8BFF)
    val Aurora = Color(0xFF8B5CFF)
    val Glow = Color(0xFFFF7AA8)
    val Live = Color(0xFFFF4D5E)
    val Ok = Color(0xFF3DDC97)
    val Amber = Color(0xFFFFC857)

    val SignalBrush = Brush.horizontalGradient(listOf(Signal, Aurora))
    val SignalDiag = Brush.linearGradient(listOf(Signal, Aurora))
    val LiveBrush = Brush.horizontalGradient(listOf(Color(0xFFFF5F6D), Color(0xFFE0355B)))
    val Backdrop = Brush.verticalGradient(listOf(NightTop, Night, Deep))

    // Spacing & radii
    val Gutter = 20.dp
    val RCard = 24.dp
    val RControl = 18.dp
}

object Fonts {
    val Sora = FontFamily(
        Font(R.font.sora_semibold, FontWeight.SemiBold),
        Font(R.font.sora_bold, FontWeight.Bold),
    )
    val Inter = FontFamily(
        Font(R.font.inter_regular, FontWeight.Normal),
        Font(R.font.inter_medium, FontWeight.Medium),
        Font(R.font.inter_semibold, FontWeight.SemiBold),
    )
}

object Type {
    val Display = TextStyle(fontFamily = Fonts.Sora, fontWeight = FontWeight.Bold, fontSize = 32.sp, lineHeight = 38.sp, letterSpacing = (-0.5).sp, color = Brand.Ink)
    val Headline = TextStyle(fontFamily = Fonts.Sora, fontWeight = FontWeight.SemiBold, fontSize = 24.sp, lineHeight = 30.sp, letterSpacing = (-0.3).sp, color = Brand.Ink)
    val Title = TextStyle(fontFamily = Fonts.Sora, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 24.sp, color = Brand.Ink)
    val Body = TextStyle(fontFamily = Fonts.Inter, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 22.sp, color = Brand.InkSoft)
    val BodyStrong = TextStyle(fontFamily = Fonts.Inter, fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 21.sp, color = Brand.Ink)
    val Label = TextStyle(fontFamily = Fonts.Inter, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = Color.White)
    val Small = TextStyle(fontFamily = Fonts.Inter, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 18.sp, color = Brand.InkMute)
    val Chip = TextStyle(fontFamily = Fonts.Inter, fontWeight = FontWeight.Medium, fontSize = 12.sp, color = Color(0xFFC6D6FF))
    val Overline = TextStyle(fontFamily = Fonts.Inter, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, letterSpacing = 1.6.sp, color = Brand.Signal)
}

@Composable
fun BrandTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Brand.Signal, secondary = Brand.Aurora, background = Brand.Night,
            surface = Brand.Surface, onSurface = Brand.Ink, onBackground = Brand.Ink,
        ),
        typography = Typography(
            bodyLarge = Type.Body, bodyMedium = Type.Body, labelLarge = Type.Label,
            titleLarge = Type.Title, headlineMedium = Type.Headline, displaySmall = Type.Display,
        ),
        content = content
    )
}

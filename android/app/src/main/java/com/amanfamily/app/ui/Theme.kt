package com.amanfamily.app.ui

import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amanfamily.app.AmanApp
import com.amanfamily.app.R
import java.util.Locale

// Brand: a warm indigo-violet for trust and calm, coral and sunshine for warmth and play.
val Indigo = Color(0xFF5B4FE0)
val Violet = Color(0xFF8E54E9)
val Amber = Color(0xFFF5A524)
val Coral = Color(0xFFFF6B5A)
val Sky = Color(0xFF2E9BF0)
val Grass = Color(0xFF17B26A)
val Rose = Color(0xFFE5484D)
val Teal = Color(0xFF14B8A6)

/** The brand gradient used on hero cards and the big action buttons. */
val BrandGradient = Brush.linearGradient(listOf(Indigo, Violet))
val WarmGradient = Brush.linearGradient(listOf(Color(0xFFFF8A65), Coral))
val CoolGradient = Brush.linearGradient(listOf(Color(0xFF38BDF8), Sky))
val FreshGradient = Brush.linearGradient(listOf(Color(0xFF34D399), Grass))

private val Light = lightColorScheme(
    primary = Indigo, onPrimary = Color.White, primaryContainer = Color(0xFFE9E6FF), onPrimaryContainer = Color(0xFF1C1466),
    secondary = Coral, onSecondary = Color.White, secondaryContainer = Color(0xFFFFE6E1), onSecondaryContainer = Color(0xFF4A1208),
    tertiary = Amber, onTertiary = Color(0xFF2A1B00), tertiaryContainer = Color(0xFFFFF1D6), onTertiaryContainer = Color(0xFF4A2D00),
    error = Rose, onError = Color.White, errorContainer = Color(0xFFFFE5E6), onErrorContainer = Color(0xFF5A0A0E),
    background = Color(0xFFF6F5FB), onBackground = Color(0xFF1A1830), surface = Color(0xFFFFFFFF), surfaceVariant = Color(0xFFEDEBF6),
    onSurface = Color(0xFF1A1830), onSurfaceVariant = Color(0xFF5E5B75), outline = Color(0xFFC9C6DA), outlineVariant = Color(0xFFE3E1EE),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFAF9FE), surfaceContainer = Color(0xFFF3F1FA),
    surfaceContainerHigh = Color(0xFFEDEBF6), surfaceContainerHighest = Color(0xFFE6E3F1),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFAEA6FF), onPrimary = Color(0xFF1C1466), primaryContainer = Color(0xFF3B31A6), onPrimaryContainer = Color(0xFFE9E6FF),
    secondary = Color(0xFFFFA494), onSecondary = Color(0xFF4A1208), secondaryContainer = Color(0xFF7A2A1C), onSecondaryContainer = Color(0xFFFFE6E1),
    tertiary = Color(0xFFFFC95C), onTertiary = Color(0xFF2A1B00), tertiaryContainer = Color(0xFF6B4500), onTertiaryContainer = Color(0xFFFFF1D6),
    error = Color(0xFFFF8F92), onError = Color(0xFF5A0A0E), errorContainer = Color(0xFF8A1C22), onErrorContainer = Color(0xFFFFE5E6),
    background = Color(0xFF0F0E19), onBackground = Color(0xFFECEAF8), surface = Color(0xFF181727), surfaceVariant = Color(0xFF252438),
    onSurface = Color(0xFFECEAF8), onSurfaceVariant = Color(0xFFB5B2CA), outline = Color(0xFF4A4863), outlineVariant = Color(0xFF302E46),
    surfaceContainerLowest = Color(0xFF0B0A14), surfaceContainerLow = Color(0xFF141322), surfaceContainer = Color(0xFF1C1B2C),
    surfaceContainerHigh = Color(0xFF232236), surfaceContainerHighest = Color(0xFF2B2A40),
)

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun rubik(w: Int) = Font(R.font.rubik, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
val Rubik = FontFamily(rubik(400), rubik(500), rubik(600), rubik(700), rubik(800))

@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
private fun kufi(w: Int) = Font(R.font.noto_kufi_arabic, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
/** Noto Kufi Arabic: the family's chosen font for Arabic. */
val Kufi = FontFamily(kufi(400), kufi(500), kufi(600), kufi(700), kufi(800))

/** [lineScale] gives Kufi's taller letters room so marks above and below are never cut. */
private fun typography(family: FontFamily, lineScale: Float): Typography {
    fun style(size: Int, line: Int, weight: FontWeight = FontWeight.Normal, spacing: Double = 0.0) =
        TextStyle(fontFamily = family, fontSize = size.sp, lineHeight = (line * lineScale).sp, fontWeight = weight, letterSpacing = spacing.sp)
    return Typography(
        displaySmall = style(34, 42, FontWeight.ExtraBold),
        headlineLarge = style(30, 38, FontWeight.Bold),
        headlineMedium = style(26, 34, FontWeight.Bold),
        headlineSmall = style(22, 30, FontWeight.Bold),
        titleLarge = style(20, 28, FontWeight.SemiBold),
        titleMedium = style(16, 24, FontWeight.SemiBold),
        titleSmall = style(14, 20, FontWeight.SemiBold),
        bodyLarge = style(16, 24),
        bodyMedium = style(14, 21),
        bodySmall = style(13, 19),
        labelLarge = style(14, 20, FontWeight.SemiBold),
        labelMedium = style(12, 16, FontWeight.Medium),
        labelSmall = style(11, 16, FontWeight.Medium),
    )
}

private val LatinType = typography(Rubik, 1f)
private val ArabicType = typography(Kufi, 1.2f)

private val AmanShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp), extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun AmanTheme(content: @Composable () -> Unit) {
    val arabic = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language == "ar"
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, typography = if (arabic) ArabicType else LatinType,
        shapes = AmanShapes, content = content)
}

/** Applies the language picked inside the app (Arabic, Turkish or English) with correct RTL. */
object LocaleHelper {
    val SUPPORTED = listOf("ar", "tr", "en", "es", "fr", "ru")
    /** Language names as their speakers write them, in the order shown in the picker. */
    val NAMES = listOf("ar" to "العربية", "en" to "English", "tr" to "Türkçe", "es" to "Español", "fr" to "Français", "ru" to "Русский")

    fun wrap(base: Context): Context {
        val code = AmanApp.get(base).prefs.language ?: return base
        val locale = Locale.forLanguageTag(code)
        Locale.setDefault(locale)
        val cfg = Configuration(base.resources.configuration)
        cfg.setLocale(locale)
        cfg.setLayoutDirection(locale)
        return base.createConfigurationContext(cfg)
    }

    fun current(c: Context): String =
        AmanApp.get(c).prefs.language ?: c.resources.configuration.locales[0].language.takeIf { it in SUPPORTED } ?: "en"
}

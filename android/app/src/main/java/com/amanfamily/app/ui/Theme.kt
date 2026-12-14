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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amanfamily.app.AmanApp
import java.util.Locale

val Teal = Color(0xFF0F766E)
val TealDark = Color(0xFF5EEAD4)
val Amber = Color(0xFFF59E0B)
val Coral = Color(0xFFE11D48)
val Sky = Color(0xFF0284C7)
val Grass = Color(0xFF16A34A)

private val Light = lightColorScheme(
    primary = Teal, onPrimary = Color.White, primaryContainer = Color(0xFFCCFBF1), onPrimaryContainer = Color(0xFF042F2E),
    secondary = Color(0xFF7C3AED), onSecondary = Color.White, secondaryContainer = Color(0xFFEDE9FE), onSecondaryContainer = Color(0xFF2E1065),
    tertiary = Amber, onTertiary = Color(0xFF1C1917), tertiaryContainer = Color(0xFFFEF3C7), onTertiaryContainer = Color(0xFF451A03),
    error = Coral, errorContainer = Color(0xFFFFE4E6), onErrorContainer = Color(0xFF4C0519),
    background = Color(0xFFF6FAF9), surface = Color(0xFFFFFFFF), surfaceVariant = Color(0xFFE7F0EE),
    onSurface = Color(0xFF10201E), onSurfaceVariant = Color(0xFF475A57), outline = Color(0xFFB5C7C4),
    surfaceContainer = Color(0xFFEFF6F4), surfaceContainerHigh = Color(0xFFE8F1EF), surfaceContainerLow = Color(0xFFF3F8F7),
)

private val Dark = darkColorScheme(
    primary = TealDark, onPrimary = Color(0xFF042F2E), primaryContainer = Color(0xFF134E4A), onPrimaryContainer = Color(0xFFCCFBF1),
    secondary = Color(0xFFC4B5FD), secondaryContainer = Color(0xFF4C1D95), onSecondaryContainer = Color(0xFFEDE9FE),
    tertiary = Color(0xFFFCD34D), tertiaryContainer = Color(0xFF78350F), onTertiaryContainer = Color(0xFFFEF3C7),
    error = Color(0xFFFDA4AF), errorContainer = Color(0xFF881337), onErrorContainer = Color(0xFFFFE4E6),
    background = Color(0xFF0B1514), surface = Color(0xFF111D1C), surfaceVariant = Color(0xFF1F2E2C),
    onSurface = Color(0xFFE2EEEC), onSurfaceVariant = Color(0xFFA7BAB7), outline = Color(0xFF3F5552),
    surfaceContainer = Color(0xFF162321), surfaceContainerHigh = Color(0xFF1B2927), surfaceContainerLow = Color(0xFF131F1E),
)

private val Type = Typography(
    headlineLarge = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.Bold, lineHeight = 38.sp),
    headlineMedium = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.Bold, lineHeight = 32.sp),
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, lineHeight = 28.sp),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, lineHeight = 24.sp),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
    labelLarge = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
)

private val AmanShapes = Shapes(
    small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(24.dp),
)

@Composable
fun AmanTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, typography = Type, shapes = AmanShapes, content = content)
}

/** Applies the language picked inside the app (Arabic, Turkish or English) with correct RTL. */
object LocaleHelper {
    val SUPPORTED = listOf("ar", "tr", "en")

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

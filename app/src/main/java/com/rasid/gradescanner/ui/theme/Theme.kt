package com.rasid.gradescanner.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.rasid.gradescanner.R

val EmeraldPrimary = Color(0xFF0F6B5E)
val EmeraldDark = Color(0xFF0A4F45)
val EmeraldSoft = Color(0xFFDDF0EC)
val AmberAccent = Color(0xFFC88A2B)
val AmberSoft = Color(0xFFFBF1DF)
val PaperBg = Color(0xFFF6F4EE)
val CardLight = Color(0xFFFFFFFF)
val OutlineLight = Color(0xFFE3DED3)
val TextPrimaryLight = Color(0xFF1A2421)
val TextSecondaryLight = Color(0xFF5D6B67)
val SuccessGreen = Color(0xFF1B8754)
val DangerRed = Color(0xFFC23B3B)

val DarkBg = Color(0xFF0F1716)
val DarkCard = Color(0xFF182321)
val DarkSurfaceVariant = Color(0xFF22312E)
val DarkOutline = Color(0xFF2D403C)
val EmeraldBright = Color(0xFF5BC2B0)
val TextPrimaryDark = Color(0xFFECF3F1)
val TextSecondaryDark = Color(0xFF9BB0AA)

val TajawalFont = FontFamily(
    Font(R.font.tajawal_regular, FontWeight.Normal),
    Font(R.font.tajawal_medium, FontWeight.Medium),
    Font(R.font.tajawal_bold, FontWeight.Bold),
    Font(R.font.tajawal_extrabold, FontWeight.ExtraBold)
)

private val RasidTypography = Typography(
    headlineLarge = TextStyle(fontFamily = TajawalFont, fontWeight = FontWeight.ExtraBold, fontSize = 26.sp, lineHeight = 34.sp),
    headlineMedium = TextStyle(fontFamily = TajawalFont, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 30.sp),
    titleLarge = TextStyle(fontFamily = TajawalFont, fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 25.sp),
    titleMedium = TextStyle(fontFamily = TajawalFont, fontWeight = FontWeight.Bold, fontSize = 15.sp, lineHeight = 22.sp),
    bodyLarge = TextStyle(fontFamily = TajawalFont, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 23.sp),
    bodyMedium = TextStyle(fontFamily = TajawalFont, fontWeight = FontWeight.Normal, fontSize = 13.5.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontFamily = TajawalFont, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontFamily = TajawalFont, fontWeight = FontWeight.Bold, fontSize = 14.sp),
    labelMedium = TextStyle(fontFamily = TajawalFont, fontWeight = FontWeight.Medium, fontSize = 12.sp),
    labelSmall = TextStyle(fontFamily = TajawalFont, fontWeight = FontWeight.Medium, fontSize = 11.sp)
)

private val LightColors = lightColorScheme(
    primary = EmeraldPrimary,
    onPrimary = Color.White,
    primaryContainer = EmeraldSoft,
    onPrimaryContainer = EmeraldDark,
    secondary = AmberAccent,
    onSecondary = Color.White,
    secondaryContainer = AmberSoft,
    onSecondaryContainer = Color(0xFF5D3E0A),
    background = PaperBg,
    onBackground = TextPrimaryLight,
    surface = CardLight,
    onSurface = TextPrimaryLight,
    surfaceVariant = Color(0xFFEDEAE2),
    onSurfaceVariant = TextSecondaryLight,
    outline = OutlineLight,
    error = DangerRed
)

private val DarkColors = darkColorScheme(
    primary = EmeraldBright,
    onPrimary = Color(0xFF062C26),
    primaryContainer = Color(0xFF17453E),
    onPrimaryContainer = Color(0xFFC3EDE5),
    secondary = Color(0xFFE5AE54),
    onSecondary = Color(0xFF3A2600),
    secondaryContainer = Color(0xFF4F3810),
    onSecondaryContainer = Color(0xFFFDE3B4),
    background = DarkBg,
    onBackground = TextPrimaryDark,
    surface = DarkCard,
    onSurface = TextPrimaryDark,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = TextSecondaryDark,
    outline = DarkOutline,
    error = Color(0xFFEB7575)
)

@Composable
fun RasidTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = RasidTypography,
        content = content
    )
}

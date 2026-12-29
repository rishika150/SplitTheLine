package splittheline.scanner.ui

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import splittheline.scanner.R

/** The colors of the simulator's page. */
object Colors {
    val page = Color(0xFF100F19)
    val surface = Color(0xFF1A1927)
    val raised = Color(0xFF211E31)
    val ink = Color(0xFFF7F6FB)
    val inkSoft = Color(0xFFB8B6C9)
    val line = Color(0xFF353344)
    val lineControl = Color(0xFF6B677F)
    val iris = Color(0xFFC3B1FF)
    val onIris = Color(0xFF130E21)
    val irisWash = Color(0xFF2B2740)
    val irisEdge = Color(0xFF5B5088)
    val peach = Color(0xFFFFBE86)
    val group = Color(0xFF88A2FF)
    val berry = Color(0xFFFFACB3)

    /** Only for an admission that has been stored. */
    val admitted = Color(0xFF7EE1B2)

    /** Text on any of the bright colors above. */
    val dark = Color(0xFF100F19)
}

private val jakarta = FontFamily(
    listOf(FontWeight.Medium, FontWeight.SemiBold, FontWeight.ExtraBold).map { weight ->
        Font(
            R.font.plus_jakarta_sans, weight,
            variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
        )
    },
)
val grotesk = FontFamily(Font(R.font.space_grotesk_bold, FontWeight.Bold))

private fun heading(size: Int) = TextStyle(
    fontFamily = grotesk, fontWeight = FontWeight.Bold, fontSize = size.sp, lineHeight = (size * 1.15).sp,
)

private fun body(size: Int, weight: FontWeight = FontWeight.Medium) = TextStyle(
    fontFamily = jakarta, fontWeight = weight, fontSize = size.sp, lineHeight = (size * 1.45).sp,
    fontFeatureSettings = "tnum",
)

@Composable
fun ScannerTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Colors.iris, onPrimary = Colors.onIris,
        background = Colors.page, onBackground = Colors.ink,
        surface = Colors.surface, onSurface = Colors.ink, onSurfaceVariant = Colors.inkSoft,
        outline = Colors.lineControl, outlineVariant = Colors.line,
    ),
    typography = Typography(
        displayLarge = heading(96), displayMedium = heading(52), displaySmall = heading(40),
        headlineMedium = heading(28), headlineSmall = heading(22), titleLarge = heading(19),
        bodyLarge = body(18), bodyMedium = body(16), bodySmall = body(14),
        labelLarge = body(17, FontWeight.ExtraBold), labelMedium = body(14, FontWeight.SemiBold),
    ),
) { CompositionLocalProvider(LocalContentColor provides Colors.ink, content = content) }

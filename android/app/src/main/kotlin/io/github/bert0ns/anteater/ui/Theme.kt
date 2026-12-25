package io.github.bert0ns.anteater.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.bert0ns.anteater.R

/** The colors of the design, from the app icon, under the names of docs/redesign ("Sizes and colours"). Red only means the trash. */
@Immutable
data class Palette(
    val bg: Color,
    val card: Color,
    val raised: Color,
    val line: Color,
    val track: Color,
    val sys: Color,
    val outline: Color,
    val text: Color,
    val muted: Color,
    val pri: Color,
    val onpri: Color,
    val red: Color,
    val redtext: Color,
    val redc: Color,
    val onredc: Color,
    val keep: Color,
    val keepc: Color,
    val onkeepc: Color,
    val snack: Color,
    val onsnack: Color,
    /** Sheets, dialogs and menus: the background in the light theme, lifted above it in the dark one. */
    val popup: Color,
)

internal val LightPalette = Palette(
    bg = Color(0xFFFAFAF8),
    card = Color(0xFFEFEFEB),
    raised = Color(0xFFE2E2DC),
    line = Color(0xFFD5D5CF),
    track = Color(0xFFCFCFC8),
    sys = Color(0xFF9A9D9D),
    outline = Color(0xFF74787B),
    text = Color(0xFF14181B),
    muted = Color(0xFF54585B),
    pri = Color(0xFF14181B),
    onpri = Color(0xFFFAFAF8),
    red = Color(0xFFD32F2F),
    redtext = Color(0xFFB3261E),
    redc = Color(0xFFFBE0DC),
    onredc = Color(0xFF7A1712),
    keep = Color(0xFF0B6B5D),
    keepc = Color(0xFFCFE8E1),
    onkeepc = Color(0xFF06382F),
    snack = Color(0xFF2A2F33),
    onsnack = Color(0xFFF4F1EA),
    popup = Color(0xFFFAFAF8),
)

internal val DarkPalette = Palette(
    bg = Color(0xFF121619),
    card = Color(0xFF1D2327),
    raised = Color(0xFF2F383D),
    line = Color(0xFF3A4349),
    track = Color(0xFF4A555C),
    sys = Color(0xFF7A8388),
    outline = Color(0xFF8A9196),
    text = Color(0xFFF4F1EA),
    muted = Color(0xFFB7B4AB),
    pri = Color(0xFFF4F1EA),
    onpri = Color(0xFF14181B),
    red = Color(0xFFD93A36),
    redtext = Color(0xFFFF8A85),
    redc = Color(0xFF54211F),
    onredc = Color(0xFFFFDAD6),
    keep = Color(0xFF7FD1BF),
    keepc = Color(0xFF1E4A42),
    onkeepc = Color(0xFFCDF1E8),
    snack = Color(0xFFE6E3DC),
    onsnack = Color(0xFF14181B),
    popup = Color(0xFF232A2F),
)

/** Every role Material reads, so nothing falls back to its baseline purple. */
internal fun Palette.colorScheme(): ColorScheme = lightColorScheme(
    primary = pri,
    onPrimary = onpri,
    primaryContainer = raised,
    onPrimaryContainer = text,
    inversePrimary = onsnack,
    secondary = muted,
    onSecondary = bg,
    secondaryContainer = raised,
    onSecondaryContainer = text,
    tertiary = keep,
    onTertiary = onpri,
    tertiaryContainer = keepc,
    onTertiaryContainer = onkeepc,
    background = bg,
    onBackground = text,
    surface = bg,
    onSurface = text,
    surfaceVariant = raised,
    onSurfaceVariant = muted,
    // Raised surfaces get no tint of the primary color.
    surfaceTint = bg,
    inverseSurface = snack,
    inverseOnSurface = onsnack,
    error = redtext,
    onError = onpri,
    errorContainer = redc,
    onErrorContainer = onredc,
    outline = outline,
    outlineVariant = line,
    scrim = Color.Black,
    surfaceBright = popup,
    surfaceDim = card,
    surfaceContainerLowest = bg,
    surfaceContainerLow = popup,
    surfaceContainer = popup,
    surfaceContainerHigh = popup,
    surfaceContainerHighest = card,
)

// Built once: a new scheme at each recomposition would recompose everything that reads it.
private val LightColors = LightPalette.colorScheme()
private val DarkColors = DarkPalette.colorScheme()

val LocalPalette = staticCompositionLocalOf { LightPalette }

/** Margins of a page, the gap between tiles and between cards. */
object Spacing {
    val margin = 16.dp
    val tile = 4.dp
    val card = 8.dp
}

/** Tiles, menus and snackbars 12 dp, cards 20, sheets and dialogs 28, chips and labels 8. Buttons are Material's pills. */
private val AnteaterShapes = Shapes(
    extraSmall = RoundedCornerShape(12.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** Bricolage Grotesque, the font of the site, for titles and large numbers. Text stays in the phone's own font. */
@OptIn(ExperimentalTextApi::class)
private val Heading = FontFamily(
    listOf(FontWeight.SemiBold, FontWeight.Bold).map {
        Font(R.font.bricolage_grotesque, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight)))
    },
)

private val AnteaterTypography = Typography().run {
    fun TextStyle.title() = copy(fontFamily = Heading, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp)
    fun TextStyle.number(size: Int, line: Int) = copy(fontFamily = Heading, fontWeight = FontWeight.Bold, fontSize = size.sp, lineHeight = line.sp, letterSpacing = (-0.015).em)
    copy(
        displayLarge = displayLarge.number(57, 64),
        displayMedium = displayMedium.number(50, 52),
        displaySmall = displaySmall.number(30, 36),
        headlineLarge = headlineLarge.title(),
        headlineMedium = headlineMedium.number(28, 34),
        headlineSmall = headlineSmall.title().copy(fontSize = 22.sp, lineHeight = 28.sp),
        titleLarge = titleLarge.title(),
    )
}

/**
 * The colors, corners and fonts of the design, light or dark as the system is set. No dynamic colors from the
 * wallpaper, so the marks of the review look the same on every phone.
 */
@Composable
fun AnteaterTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val palette = if (dark) DarkPalette else LightPalette
    CompositionLocalProvider(LocalPalette provides palette) {
        MaterialTheme(colorScheme = if (dark) DarkColors else LightColors, shapes = AnteaterShapes, typography = AnteaterTypography, content = content)
    }
}

/** The red of the trash mark: a tile's bin and ring, and the full size checkbox. White reads on it. */
val markColor: Color
    @Composable @ReadOnlyComposable
    get() = LocalPalette.current.red

/** A dialog's confirm button for an action that deletes or is hard to take back, in the error color. */
@Composable
fun destructive(): ButtonColors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)

/** The widest a screen of text and lists gets, centered, so lines stay readable on an unfolded Fold or a tablet. */
fun Modifier.readableWidth(): Modifier = fillMaxWidth().wrapContentWidth().widthIn(max = 640.dp)

/**
 * Buttons side by side, the first one taking the room the others leave, or one under the other at full width when
 * their text does not fit on one line, as with a large font.
 */
@Composable
fun Buttons(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val gap = 8.dp.roundToPx()
        val widths = measurables.map { it.maxIntrinsicWidth(Constraints.Infinity) }
        val fits = widths.sum() + gap * (measurables.size - 1) <= constraints.maxWidth
        if (fits) {
            val first = constraints.maxWidth - widths.drop(1).sum() - gap * (measurables.size - 1)
            val placeables = measurables.mapIndexed { index, it ->
                val width = if (index == 0) first else widths[index]
                it.measure(Constraints.fixedWidth(width))
            }
            layout(constraints.maxWidth, placeables.maxOf { it.height }) {
                var x = 0
                for (placeable in placeables) {
                    placeable.placeRelative(x, 0)
                    x += placeable.width + gap
                }
            }
        } else {
            val placeables = measurables.map { it.measure(Constraints.fixedWidth(constraints.maxWidth)) }
            layout(constraints.maxWidth, placeables.sumOf { it.height } + gap * (placeables.size - 1)) {
                var y = 0
                for (placeable in placeables) {
                    placeable.placeRelative(0, y)
                    y += placeable.height + gap
                }
            }
        }
    }
}

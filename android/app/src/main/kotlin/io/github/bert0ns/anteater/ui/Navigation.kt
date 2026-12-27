package io.github.bert0ns.anteater.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteColors
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteItemColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.bert0ns.anteater.R

/** The bar, or the rail, on the card color. */
@Composable
fun navigationColors(): NavigationSuiteColors = NavigationSuiteDefaults.colors(
    navigationBarContainerColor = LocalPalette.current.card,
    navigationRailContainerColor = LocalPalette.current.card,
)

/** The destination the user is on: its icon in a pill of the primary color, its name in the text color. */
@Composable
fun destinationColors(): NavigationSuiteItemColors {
    val colors = MaterialTheme.colorScheme
    return NavigationSuiteDefaults.itemColors(
        navigationBarItemColors = NavigationBarItemDefaults.colors(
            selectedIconColor = colors.onPrimary,
            selectedTextColor = colors.onSurface,
            indicatorColor = colors.primary,
        ),
        navigationRailItemColors = NavigationRailItemDefaults.colors(
            selectedIconColor = colors.onPrimary,
            selectedTextColor = colors.onSurface,
            indicatorColor = colors.primary,
        ),
    )
}

@Composable
fun Destination.label(): String = stringResource(
    when (this) {
        Destination.Clean -> R.string.nav_clean
        Destination.Storage -> R.string.storage
        Destination.Trash -> R.string.trash
        Destination.Settings -> R.string.nav_settings
    },
)

val Destination.icon: ImageVector
    get() = when (this) {
        Destination.Clean -> BroomIcon
        Destination.Storage -> PieIcon
        Destination.Trash -> Icons.Filled.Delete
        Destination.Settings -> Icons.Filled.Settings
    }

/** A disc with a quarter cut out, for the space files take. The core icon set has no chart and the extended one is large. */
private val PieIcon = ImageVector.Builder("Pie", 24.dp, 24.dp, 24f, 24f).apply {
    path(fill = SolidColor(Color.Black)) {
        // The left half.
        moveTo(11f, 2.05f)
        curveTo(5.95f, 2.55f, 2f, 6.81f, 2f, 12f)
        reflectiveCurveTo(5.95f, 21.45f, 11f, 21.95f)
        close()
        // The quarter at the top right.
        moveTo(13f, 2.05f)
        verticalLineTo(11f)
        horizontalLineTo(21.95f)
        curveTo(21.48f, 6.27f, 17.73f, 2.52f, 13f, 2.05f)
        close()
        // The quarter at the bottom right.
        moveTo(13f, 13f)
        verticalLineTo(21.95f)
        curveTo(17.73f, 21.48f, 21.48f, 17.73f, 21.95f, 13f)
        close()
    }
}.build()

/**
 * A broom: a handle over a head of bristles, with three cuts between them. A check circle read as "done" and was the
 * review's kept badge too. The core icon set has no broom and the extended one is large.
 */
private val BroomIcon = ImageVector.Builder("Broom", 24.dp, 24.dp, 24f, 24f).apply {
    path(fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd) {
        // The handle.
        moveTo(11f, 2f)
        horizontalLineTo(13f)
        verticalLineTo(9f)
        horizontalLineTo(11f)
        close()
        // The head, wider at the bottom.
        moveTo(7f, 10f)
        horizontalLineTo(17f)
        lineTo(20f, 16f)
        verticalLineTo(22f)
        horizontalLineTo(4f)
        verticalLineTo(16f)
        close()
        // The cuts between the bristles: with even-odd filling they are holes in the head.
        for (x in listOf(8f, 11.25f, 14.5f)) {
            moveTo(x, 17f)
            horizontalLineTo(x + 1.5f)
            verticalLineTo(22f)
            horizontalLineTo(x)
            close()
        }
    }
}.build()

/** The way to Settings from the header of a destination, on the phone. The open Fold has Settings in its bar. */
@Composable
internal fun SettingsGear(onClick: () -> Unit) {
    IconButton(onClick, Modifier.size(48.dp)) {
        Icon(Icons.Filled.Settings, stringResource(R.string.nav_settings), tint = LocalPalette.current.text)
    }
}

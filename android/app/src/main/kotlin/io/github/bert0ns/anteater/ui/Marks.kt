package io.github.bert0ns.anteater.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.bert0ns.anteater.R

/** How much near black lies on a photo that goes to the trash. To try on the phone between 25% and 40%. */
const val DIM_ALPHA = 0.36f

private val DimColor = Color(0xFF121619).copy(alpha = DIM_ALPHA)

/** The ground of a label on a photo. White on it reads over any picture. */
internal val PhotoLabelColor = Color(0xFF0A0C0E).copy(alpha = 0.76f)

internal val HeartColor = Color(0xFFFF8A85)

/** The corners of a photo tile. */
val TileShape = RoundedCornerShape(12.dp)

/** How far a badge or a label sits from the corner of its tile. */
val MarkInset = 6.dp

/** Dims what is drawn under it, a photo marked for the trash. */
fun Modifier.dimmed(marked: Boolean): Modifier = if (marked) {
    drawWithContent {
        drawContent()
        drawRect(DimColor)
    }
} else {
    this
}

/** The ring of a copy in a group, [color] inside the tile's edge and a line of the background inside that, so it shows on any photo. */
@Composable
fun Modifier.ring(color: Color): Modifier = border(2.dp, color, TileShape).border(3.dp, MaterialTheme.colorScheme.background, TileShape)

/** The red bin of what goes to the trash. Decorative: the tile's description says it. */
@Composable
fun TrashMark(modifier: Modifier = Modifier) = Badge(Icons.Filled.Delete, LocalPalette.current.red, Color.White, modifier)

/** The green check of what is kept, in the corner the bin takes. */
@Composable
fun KeptMark(modifier: Modifier = Modifier) = Badge(Icons.Filled.Check, LocalPalette.current.keepc, LocalPalette.current.onkeepc, modifier)

/** The check of what is selected for an action, where nothing is marked: Compress and the trash. */
@Composable
internal fun SelectedCheck(modifier: Modifier = Modifier) = Badge(Icons.Filled.Check, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary, modifier)

@Composable
private fun Badge(icon: ImageVector, color: Color, tint: Color, modifier: Modifier, size: Dp = 26.dp) {
    Box(modifier.size(size).background(color, CircleShape), Alignment.Center) {
        Icon(icon, null, Modifier.size(16.dp), tint = tint)
    }
}

/** A short text on a photo, such as a length or a size. */
@Composable
fun PhotoLabel(text: String, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) = Text(
    text,
    modifier.clip(MaterialTheme.shapes.small).background(PhotoLabelColor).padding(horizontal = 7.dp, vertical = 3.dp),
    color = Color.White,
    style = MaterialTheme.typography.labelMedium,
    maxLines = maxLines,
    softWrap = maxLines != 1,
    overflow = TextOverflow.Ellipsis,
)

/**
 * The label of the best copy of a group. The tile's description says it, so a screen reader skips it. [check] goes off
 * when the best copy is marked for the trash, where a check beside the bin would say the opposite.
 */
@Composable
fun BestLabel(modifier: Modifier = Modifier, check: Boolean = true) {
    val palette = LocalPalette.current
    Row(
        modifier.clip(MaterialTheme.shapes.small).background(palette.keepc).padding(horizontal = 7.dp, vertical = 3.dp).clearAndSetSemantics {},
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (check) Icon(Icons.Filled.Check, null, Modifier.size(14.dp), tint = palette.onkeepc)
        Text(
            stringResource(R.string.best_copy),
            color = palette.onkeepc,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Tells the image is a favourite in the gallery, on the ground of a photo label. */
@Composable
internal fun FavoriteHeart(modifier: Modifier = Modifier) {
    Icon(
        Icons.Filled.Favorite,
        contentDescription = stringResource(R.string.favorite),
        tint = HeartColor,
        modifier = modifier.clip(MaterialTheme.shapes.small).background(PhotoLabelColor).padding(horizontal = 7.dp, vertical = 3.dp).size(16.dp),
    )
}

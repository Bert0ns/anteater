package io.github.bert0ns.anteater.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** How an action is drawn: the page's main one, a second one beside it, or the two of a selection that keep or trash. */
enum class ActionStyle { MAIN, OTHER, KEEP, DELETE }

/**
 * One action of a page, drawn by [ActionBar] on a phone and by [FoldActions] in the bar of the open Fold. [bin] puts the
 * red bin before the text, [detail] is a second smaller line, and [foldWidth] is the button's width in that bar when it
 * is not the usual one.
 */
data class PageAction(
    val text: String,
    val style: ActionStyle = ActionStyle.MAIN,
    val detail: String? = null,
    val bin: Boolean = false,
    val icon: ImageVector? = null,
    val enabled: Boolean = true,
    val destructive: Boolean = false,
    val foldWidth: Dp = Dp.Unspecified,
    val onClick: () -> Unit,
)

/**
 * The actions at the foot of a page: the first takes the room the others leave, and they stack when they do not fit (see [Buttons]).
 * Inside [FoldScaffold] on the open Fold, the actions move to the shared bottom bar instead of drawing inline.
 */
@Composable
fun ActionBar(actions: List<PageAction>, modifier: Modifier = Modifier) {
    if (LocalFoldBarActions.current != null) {
        FoldPageActions(actions)
        return
    }
    Buttons(modifier.fillMaxWidth().padding(horizontal = Spacing.margin, vertical = Spacing.card)) {
        for (action in actions) ActionButton(action, Modifier.heightIn(min = 56.dp), withIcon = true, PaddingValues(horizontal = 24.dp, vertical = 8.dp))
    }
}

/**
 * The same actions as the right half of the one bar at the bottom of the open Fold, at its end and with fixed widths, so
 * they stay still from page to page: the first is 248 dp wide, a second 96 and one alone 352. With large text the
 * widths follow the text and the icons go, except the red bin.
 */
@Composable
fun FoldActions(actions: List<PageAction>, modifier: Modifier = Modifier) {
    val large = LocalDensity.current.fontScale >= LARGE_TEXT
    Row(
        modifier.heightIn(min = 60.dp).padding(horizontal = Spacing.margin),
        Arrangement.spacedBy(Spacing.card, Alignment.End),
        Alignment.CenterVertically,
    ) {
        actions.forEachIndexed { index, action -> FoldAction(action, index, actions.size, large) }
    }
}

@Composable
private fun RowScope.FoldAction(action: PageAction, index: Int, count: Int, large: Boolean) {
    val fixed = when {
        action.foldWidth != Dp.Unspecified -> action.foldWidth
        count == 1 -> 352.dp
        index == 0 -> 248.dp
        else -> Dp.Unspecified
    }
    val width = when {
        // One action alone keeps its width: there is room for it at any text size.
        fixed != Dp.Unspecified && (!large || count == 1) -> Modifier.width(fixed)
        // The first action takes what the others leave, and wraps its text on two lines when that is not enough.
        index == 0 -> Modifier.weight(1f, fill = false)
        else -> Modifier.widthIn(min = 96.dp)
    }
    ActionButton(action, width.heightIn(min = 56.dp), withIcon = !large, PaddingValues(horizontal = 12.dp, vertical = 6.dp))
}

@Composable
internal fun ActionButton(action: PageAction, modifier: Modifier, withIcon: Boolean, padding: PaddingValues) {
    val content: @Composable RowScope.() -> Unit = {
        if (action.bin) {
            TrashMark(Modifier.alpha(if (action.enabled) 1f else 0.38f))
            Spacer(Modifier.width(10.dp))
        }
        if (withIcon && action.icon != null) {
            Icon(action.icon, null, Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
        }
        // Two lines start together, one alone is centered.
        val detailed = action.detail != null
        Column(Modifier.weight(1f, fill = false), horizontalAlignment = if (detailed) Alignment.Start else Alignment.CenterHorizontally) {
            Text(action.text, style = MaterialTheme.typography.titleMedium, textAlign = if (detailed) TextAlign.Start else TextAlign.Center)
            if (action.detail != null) Text(action.detail, style = MaterialTheme.typography.bodySmall)
        }
    }
    val palette = LocalPalette.current
    when (action.style) {
        ActionStyle.OTHER -> OutlinedButton(
            action.onClick,
            modifier,
            action.enabled,
            // Material's own color here is the muted one.
            colors = ButtonDefaults.outlinedButtonColors(contentColor = if (action.destructive) palette.redtext else MaterialTheme.colorScheme.onSurface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            contentPadding = padding,
            content = content,
        )
        else -> Button(
            action.onClick,
            modifier,
            action.enabled,
            colors = when (action.style) {
                ActionStyle.KEEP -> ButtonDefaults.buttonColors(containerColor = palette.keepc, contentColor = palette.onkeepc)
                ActionStyle.DELETE -> ButtonDefaults.buttonColors(containerColor = palette.redc, contentColor = palette.onredc)
                else -> ButtonDefaults.buttonColors()
            },
            contentPadding = padding,
            content = content,
        )
    }
}

/**
 * From this font scale a layout gives way to the text: the Fold's panel and bar destinations widen and its actions give up
 * their fixed widths, the copies on a phone go two to a row, and a row of audio or files has its size under its name.
 */
internal const val LARGE_TEXT = 1.3f

package io.github.bert0ns.anteater.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.bert0ns.anteater.R

/** One choice of a [FilterMenuChip]: its name, and how much space it holds where that is known. */
data class FilterOption(val name: String, val size: String? = null)

/**
 * A chip that shows the filter in use and opens a menu with the choices and their sizes. The first choice is "all":
 * any other fills the chip, so a filtered list never looks whole.
 */
@Composable
fun FilterMenuChip(options: List<FilterOption>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    val on = selected != 0
    val chosen = options[selected]
    val colors = MaterialTheme.colorScheme
    val description = if (chosen.size == null) {
        stringResource(if (on) R.string.filter_description_plain_on else R.string.filter_description_plain, chosen.name)
    } else {
        stringResource(if (on) R.string.filter_description_on else R.string.filter_description, chosen.name, chosen.size)
    }
    val openLabel = stringResource(R.string.filter_open)
    Box(modifier) {
        AssistChip(
            onClick = { open = true },
            label = { Text(chosen.name, Modifier.clearAndSetSemantics {}) },
            // One stop that says the filter, its size and whether it is on.
            modifier = Modifier.semantics {
                contentDescription = description
                role = Role.Button
                onClick(openLabel) {
                    open = true
                    true
                }
            },
            leadingIcon = if (on) ({ Icon(FilterIcon, null, Modifier.size(18.dp)) }) else null,
            trailingIcon = { Icon(Icons.Filled.KeyboardArrowDown, null, Modifier.size(20.dp)) },
            colors = AssistChipDefaults.assistChipColors(
                containerColor = if (on) colors.primary else Color.Transparent,
                labelColor = if (on) colors.onPrimary else colors.onSurface,
                leadingIconContentColor = if (on) colors.onPrimary else colors.onSurface,
                trailingIconContentColor = if (on) colors.onPrimary else colors.onSurface,
            ),
            border = if (on) null else BorderStroke(1.dp, colors.outline),
        )
        DropdownMenu(open, { open = false }, Modifier.widthIn(min = 250.dp)) {
            options.forEachIndexed { index, option ->
                DropdownMenuItem(
                    text = { Text(option.name) },
                    modifier = Modifier.semantics {
                        this.selected = index == selected
                        role = Role.RadioButton
                    },
                    leadingIcon = { RadioButton(index == selected, onClick = null) },
                    trailingIcon = option.size?.let { size -> { Text(size, color = colors.onSurfaceVariant) } },
                    onClick = {
                        open = false
                        onSelect(index)
                    },
                )
            }
        }
    }
}

/** Three centred lines of falling length. The core icon set has no filter icon. */
private val FilterIcon = ImageVector.Builder("Filter", 24.dp, 24.dp, 24f, 24f)
    .addPath(addPathNodes("M10,18h4v-2h-4v2zM3,6v2h18V6H3zM6,13h12v-2H6v2z"), fill = SolidColor(Color.Black))
    .build()

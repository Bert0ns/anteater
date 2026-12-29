package io.github.bert0ns.anteater.widget

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.ui.LocalPalette
import io.github.bert0ns.anteater.ui.Spacing
import io.github.bert0ns.anteater.ui.readableWidth

/**
 * What the user picked for one widget: a [type], or a [category] of it. With no type the widget follows what weighs the
 * most, the default. Glance keeps it in the state of that widget, which it deletes with the widget.
 */
internal data class WidgetChoice(val type: MediaType? = null, val category: Category? = null) {
    fun save(state: MutablePreferences) {
        for ((key, value) in listOf(TYPE to type?.value, CATEGORY to category?.value)) {
            if (value == null) state.remove(key) else state[key] = value
        }
    }

    companion object {
        private val TYPE = stringPreferencesKey("type")
        private val CATEGORY = stringPreferencesKey("category")

        /** The default for a widget with no choice, or with one this version does not know. */
        fun of(state: Preferences): WidgetChoice {
            val category = state[CATEGORY]?.let { saved -> Category.entries.find { it.value == saved } ?: return WidgetChoice() }
            val type = MediaType.entries.find { it.value == state[TYPE] } ?: return WidgetChoice()
            return WidgetChoice(type, category)
        }
    }
}

/** A row of [WidgetChoicePage]. */
internal class WidgetOption(val choice: WidgetChoice, val name: String, val hint: String? = null, @param:DrawableRes val drawing: Int? = null)

/** The page of a widget's settings: [groups] of options under their titles. A tap on one picks it and ends the page. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WidgetChoicePage(title: String, groups: List<Pair<String?, List<WidgetOption>>>, selected: WidgetChoice, onPick: (WidgetChoice) -> Unit, onClose: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = { IconButton(onClose) { Icon(Icons.Default.Close, stringResource(R.string.cancel)) } },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().selectableGroup(), contentPadding = padding) {
            for ((group, options) in groups) {
                if (group != null) {
                    item {
                        Text(
                            group,
                            Modifier.readableWidth().fillMaxWidth().padding(start = Spacing.margin, end = Spacing.margin, top = 20.dp, bottom = 4.dp).semantics { heading() },
                            style = MaterialTheme.typography.titleSmall,
                            color = LocalPalette.current.muted,
                        )
                    }
                }
                items(options) { option ->
                    ListItem(
                        headlineContent = { Text(option.name) },
                        supportingContent = option.hint?.let { { Text(it) } },
                        leadingContent = { RadioButton(option.choice == selected, null) },
                        trailingContent = option.drawing?.let { { Image(painterResource(it), null, Modifier.size(72.dp, 48.dp)) } },
                        modifier = Modifier.readableWidth().selectable(option.choice == selected, role = Role.RadioButton) { onPick(option.choice) },
                    )
                }
            }
        }
    }
}

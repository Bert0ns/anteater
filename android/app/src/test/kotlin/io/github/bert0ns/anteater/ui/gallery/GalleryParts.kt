package io.github.bert0ns.anteater.ui.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.ui.ActionBar
import io.github.bert0ns.anteater.ui.ActionStyle
import io.github.bert0ns.anteater.ui.FilterMenuChip
import io.github.bert0ns.anteater.ui.FilterOption
import io.github.bert0ns.anteater.ui.FoldActions
import io.github.bert0ns.anteater.ui.LocalPalette
import io.github.bert0ns.anteater.ui.PageAction
import io.github.bert0ns.anteater.ui.SizeTab
import io.github.bert0ns.anteater.ui.SizeTabs
import io.github.bert0ns.anteater.ui.Spacing

/*
 * The shared parts of the redesign that no page of the app uses yet, or not in every form, on a plain page of their own.
 * The marks and the dimming are on the review pages' scenes. Sample text is written in both languages here, since the
 * strings of the pages that will use these parts do not exist yet.
 */

private fun Gallery.words(english: String, italian: String) = if (app.resources.configuration.locales[0].language == "it") italian else english

private fun Gallery.page(content: @Composable () -> Unit) = launch {
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(vertical = Spacing.margin), Arrangement.spacedBy(20.dp)) { content() }
    }
}

@Composable
private fun Caption(text: String) = Text(text, Modifier.padding(horizontal = Spacing.margin), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

private fun Gallery.types(vararg details: String) = listOf(R.string.tab_photos, R.string.tab_videos, R.string.tab_audio, R.string.tab_files).mapIndexed { index, name -> SizeTab(str(name), details[index]) }

private fun Gallery.tabsPage() {
    val free = types("2,8 GB", "2,0 GB", "30 MB", "212 MB")
    val waiting = free.toMutableList().also {
        it[1] = it[1].copy(detail = words("to scan", "da scansionare"))
        it[2] = it[2].copy(detail = words("all done", "a posto"), done = true)
    }
    val storage = types("18 GB", "61 GB", "3 GB", "9 GB")
    page {
        Caption(words("Clean", "Pulisci"))
        SizeTabs(free, 0, {})
        Caption(words("Videos never scanned, audio done", "Video mai scansionati, audio a posto"))
        SizeTabs(waiting, 1, {})
        Caption(words("Storage", "Spazio"))
        SizeTabs(storage, 1, {})
        Caption(words("In the 300 dp panel of the open Fold", "Nel pannello da 300 dp del Fold aperto"))
        SizeTabs(waiting, 0, {}, Modifier.width(300.dp))
    }
}

private fun Gallery.actionSets(): List<Pair<String, List<PageAction>>> = listOf(
    words("Review page", "Pagina di revisione") to listOf(
        PageAction(str(R.string.apply, 45, 3), bin = true) {},
        PageAction(str(R.string.skip), ActionStyle.OTHER) {},
    ),
    words("Files selected in Storage", "File selezionati in Spazio") to listOf(
        PageAction(words("Compress 2 of 3", "Comprimi 2 di 3"), ActionStyle.KEEP, detail = words("saves about 1.4 GB", "risparmi circa 1,4 GB")) {},
        PageAction(words("Trash 3", "Cestina 3"), ActionStyle.DELETE, detail = "2,9 GB", bin = true, foldWidth = 160.dp) {},
    ),
    words("Compress", "Comprimi") to listOf(
        PageAction(words("Compress 3 photos", "Comprimi 3 foto")) {},
        PageAction(words("Schedule", "Programma"), ActionStyle.OTHER, foldWidth = 160.dp) {},
    ),
    words("Trash", "Cestino") to listOf(PageAction(words("Restore 41", "Ripristina 41"), icon = Icons.Filled.Refresh) {}),
    words("While the page loads", "Mentre la pagina si carica") to listOf(
        PageAction(str(R.string.apply, 45, 3), bin = true, enabled = false) {},
        PageAction(str(R.string.skip), ActionStyle.OTHER, enabled = false) {},
    ),
)

private fun Gallery.actionBarPage() {
    val sets = actionSets()
    page {
        for ((name, actions) in sets) {
            Column {
                Caption(name)
                ActionBar(actions)
            }
        }
    }
}

/** The bar of the open Fold, with the room of the four destinations at its left left empty: they come with the Fold's base. */
private fun Gallery.foldBarPage() {
    val sets = actionSets()
    page {
        for ((name, actions) in sets) {
            Column {
                Caption(name)
                Surface(color = LocalPalette.current.card) {
                    Column {
                        HorizontalDivider()
                        Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(words("Destinations", "Destinazioni"), Modifier.width(300.dp).padding(horizontal = Spacing.margin))
                            FoldActions(actions, Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

private fun Gallery.chipPage() {
    val options = listOf(
        FilterOption(words("All", "Tutti"), "3 GB"),
        FilterOption(words("Voice notes", "Messaggi vocali"), "1,1 GB"),
        FilterOption(words("Chat audio", "Audio delle chat"), "600 MB"),
        FilterOption(words("Other", "Altro"), "1,3 GB"),
    )
    page {
        for ((name, selected) in listOf(words("No filter", "Nessun filtro") to 0, words("A filter in use", "Un filtro attivo") to 1)) {
            Column {
                Caption(name)
                Row(Modifier.background(MaterialTheme.colorScheme.surface).padding(horizontal = Spacing.margin), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    FilterMenuChip(options, selected, {})
                    Text(if (selected == 0) words("Largest first", "Dal più grande") else options[selected].size, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

internal val partScenes: List<Scene> = listOf(
    Scene("part-tabs", "Shared part: tabs with a size under the name", "Pick a type. Read how much each one holds, or that it is done or waits for a scan.", Variant.parts) {
        tabsPage()
    },
    Scene("part-action-bar", "Shared part: the action bar of each kind of page, on a phone", "Take the page's main action or the one beside it.", Variant.parts) {
        actionBarPage()
    },
    Scene("part-fold-bar", "Shared part: the actions in the right half of the bottom bar of the open Fold", "Take the page's main action or the one beside it, with the destinations still at the left.", Variant.foldOpen) {
        foldBarPage()
    },
    Scene("part-filter-chip", "Shared part: the chip with a menu, closed", "Open the menu to filter the list, and see whether a filter is on.", Variant.parts) {
        chipPage()
    },
    Scene("part-filter-menu", "Shared part: the chip's menu open", "Choose one filter, reading how much space each holds.", Variant.parts) {
        chipPage()
        compose.onAllNodesWithContentDescription(words("Filter", "Filtro"), substring = true)[0].performClick()
        awaitText(words("Chat audio", "Audio delle chat"))
    },
)

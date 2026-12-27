package io.github.bert0ns.anteater.ui.gallery

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.ui.ActionBar
import io.github.bert0ns.anteater.ui.ActionStyle
import io.github.bert0ns.anteater.ui.Destination
import io.github.bert0ns.anteater.ui.FilterMenuChip
import io.github.bert0ns.anteater.ui.FilterOption
import io.github.bert0ns.anteater.ui.FoldBottomBar
import io.github.bert0ns.anteater.ui.FoldDestination
import io.github.bert0ns.anteater.ui.FoldPanelFoot
import io.github.bert0ns.anteater.ui.FoldPanelRow
import io.github.bert0ns.anteater.ui.FoldScaffold
import io.github.bert0ns.anteater.ui.FoldSplit
import io.github.bert0ns.anteater.ui.KeptMark
import io.github.bert0ns.anteater.ui.LocalPalette
import io.github.bert0ns.anteater.ui.MarkInset
import io.github.bert0ns.anteater.ui.PageAction
import io.github.bert0ns.anteater.ui.SizeTab
import io.github.bert0ns.anteater.ui.SizeTabs
import io.github.bert0ns.anteater.ui.Spacing
import io.github.bert0ns.anteater.ui.TileShape
import io.github.bert0ns.anteater.ui.TrashMark
import io.github.bert0ns.anteater.ui.adaptiveGridCells
import io.github.bert0ns.anteater.ui.icon
import io.github.bert0ns.anteater.ui.label
import io.github.bert0ns.anteater.ui.markColor
import io.github.bert0ns.anteater.ui.ring

/*
 * The shared parts of the redesign that no page of the app uses yet, or not in every form, on a plain page of their own.
 * The marks are on the review pages' scenes. Sample text is written in both languages here, since the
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

/** The bar of the open Fold, with today's destinations on the left and each page's actions on the right. */
private fun Gallery.foldBarPage() {
    val sets = actionSets()
    page {
        val destinations = Destination.entries.map {
            FoldDestination(it.label(), it.icon, it == Destination.Clean) {}
        }
        for ((name, actions) in sets) {
            Column {
                Caption(name)
                FoldBottomBar(destinations, actions)
            }
        }
    }
}

private fun Gallery.foldBasePage(folded: Boolean) {
    val tabs = types("2,8 GB", "2,0 GB", "30 MB", "212 MB")
    val rows = listOf(
        Triple(words("Similar copies", "Copie simili"), words("217 photos · 950 MB", "217 foto · 950 MB"), 101),
        Triple(words("Blurry", "Sfocate"), words("128 photos · 522 MB", "128 foto · 522 MB"), 102),
        Triple(words("Screenshots", "Screenshot"), words("236 photos · 484 MB", "236 foto · 484 MB"), 103),
        Triple(words("Forwarded", "Inoltrate"), words("310 photos · 230 MB", "310 foto · 230 MB"), 104),
        Triple(words("Bursts", "Raffiche"), words("64 photos · 192 MB", "64 foto · 192 MB"), 105),
        Triple(words("Documents", "Documenti e appunti"), words("96 photos · 142 MB", "96 foto · 142 MB"), 106),
    )
    launch {
        val destinations = Destination.entries.map {
            FoldDestination(it.label(), it.icon, it == Destination.Clean) {}
        }
        val bitmaps = remember { (0 until 15).map { GalleryPictures.scene(2_000 + it, width = 240, height = 240).asImageBitmap() } }
        FoldScaffold(destinations) {
            FoldSplit(
                folded = folded,
                onToggleFold = {},
                modifier = Modifier.windowInsetsPadding(WindowInsets.statusBars),
                panelHeader = {
                    Column {
                        Text(words("From photos up to", "Dalle foto puoi liberare fino a"), style = MaterialTheme.typography.bodySmall, color = LocalPalette.current.muted, maxLines = 2)
                        Text("2,8 GB", style = MaterialTheme.typography.headlineMedium)
                    }
                },
                panelSubheader = { isFolded, _ ->
                    if (isFolded) {
                        val line = MaterialTheme.colorScheme.onSurface
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp)
                                .padding(bottom = 6.dp),
                        ) {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 58.dp)
                                    .drawBehind {
                                        val thickness = 3.dp.toPx()
                                        drawRect(line, Offset(0f, size.height - thickness), Size(size.width, thickness))
                                    },
                                Arrangement.Center,
                                Alignment.CenterHorizontally,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(str(R.string.tab_photos), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, maxLines = 1)
                                    Icon(Icons.Filled.ArrowDropDown, null, Modifier.size(16.dp))
                                }
                                Text("2,8 GB", style = MaterialTheme.typography.bodySmall, maxLines = 1)
                            }
                            HorizontalDivider()
                        }
                    } else {
                        SizeTabs(tabs, 0, {}, Modifier.padding(bottom = 6.dp))
                    }
                },
                panelRows = { isFolded, alpha ->
                    LazyColumn(Modifier.fillMaxSize()) {
                        itemsIndexed(rows) { index, (title, subtitle, _) ->
                            FoldPanelRow(
                                selected = index == 1,
                                folded = isFolded,
                                openAlpha = alpha,
                                leading = {
                                    Image(
                                        bitmaps[index],
                                        contentDescription = null,
                                        modifier = Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)),
                                        contentScale = ContentScale.Crop,
                                    )
                                },
                                title = title,
                                subtitle = subtitle,
                                spokenDescription = "$title, $subtitle",
                                onClick = {},
                            )
                        }
                    }
                },
                panelFoot = { isFolded, alpha ->
                    FoldPanelFoot(
                        folded = isFolded,
                        openAlpha = alpha,
                        button = { IconButton(onClick = {}) { Icon(Icons.Filled.Refresh, contentDescription = str(R.string.scan_now)) } },
                        content = {
                            Column {
                                Text(words("Last scan", "Ultima scansione"), style = MaterialTheme.typography.bodySmall, color = LocalPalette.current.muted, maxLines = 1)
                                Text(words("today, 03:12", "oggi, 03:12"), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, maxLines = 1)
                            }
                        },
                    )
                },
                detail = {
                    Column(Modifier.fillMaxSize()) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.margin, vertical = 12.dp)) {
                            Text(words("Blurry", "Sfocate"), style = MaterialTheme.typography.headlineSmall)
                            Text(words("Page 1 of 3 · 128 photos", "Pagina 1 di 3 · 128 foto"), style = MaterialTheme.typography.bodySmall, color = LocalPalette.current.muted)
                            LinearProgressIndicator(progress = { 0.33f }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                        }
                        LazyVerticalGrid(
                            columns = adaptiveGridCells(),
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = Spacing.margin, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(Spacing.tile),
                            verticalArrangement = Arrangement.spacedBy(Spacing.tile),
                        ) {
                            items(bitmaps.size) { index ->
                                val kept = index == 2 || index == 6
                                Box(Modifier.aspectRatio(1f).clip(TileShape)) {
                                    Image(
                                        bitmaps[index],
                                        contentDescription = null,
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop,
                                    )
                                    if (!kept) Box(Modifier.matchParentSize().ring(markColor))
                                    Box(Modifier.align(Alignment.TopEnd).padding(MarkInset)) {
                                        if (kept) KeptMark() else TrashMark()
                                    }
                                }
                            }
                        }
                        ActionBar(
                            listOf(
                                PageAction(str(R.string.apply, 45, 3), bin = true) {},
                                PageAction(str(R.string.skip), ActionStyle.OTHER) {},
                            ),
                        )
                    }
                },
            )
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
                    Text(if (selected == 0) words("Largest first", "Dal più grande") else options[selected].size.orEmpty(), color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    Scene("part-fold-bar", "Shared part: the bottom bar of the open Fold", "Switch destination on the left, or take the page's actions on the right.", Variant.foldOpen) {
        foldBarPage()
    },
    Scene("part-fold-open", "Open Fold base: panel open with adaptive grid and one bottom bar", "Fold the list to its 72 dp strip, switch category or destination, or act on the page from the shared bar.", Variant.foldOpen) {
        foldBasePage(folded = false)
    },
    Scene("part-fold-folded", "Open Fold base: panel folded to 72 dp with expanded adaptive grid", "Unfold the list, tap a thumbnail to switch category, or act on the page from the shared bar.", Variant.foldOpen) {
        foldBasePage(folded = true)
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

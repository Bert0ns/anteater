// Grouping of trashed items by the day they were trashed, in the phone's time zone (docs/design.md §9).
package io.github.bert0ns.anteater.ui

import androidx.annotation.StringRes
import io.github.bert0ns.anteater.R
import io.github.bert0ns.anteater.folders.isStickerFolder
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.trash.TrashedImage
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.ceil

private const val MILLIS_PER_DAY = 86_400_000.0

/** Tabs inside a day of the trash: All, then each media type present in that day, with stickers apart from photos (#526). */
enum class TrashDayTab(@StringRes val label: Int) {
    ALL(R.string.trash_tab_all),
    PHOTOS(R.string.tab_photos),
    VIDEOS(R.string.tab_videos),
    STICKERS(R.string.tab_stickers),
    AUDIO(R.string.tab_audio),
    FILES(R.string.tab_files),
}

/** The type tab [item] belongs to. A sticker is an image: a `.webp` sticker that is a ZIP is a file. */
fun trashTypeOf(item: TrashedImage): TrashDayTab = when (item.original.mediaType) {
    MediaType.VIDEO -> TrashDayTab.VIDEOS
    MediaType.AUDIO -> TrashDayTab.AUDIO
    MediaType.FILE -> TrashDayTab.FILES
    MediaType.IMAGE -> if (isStickerFolder(item.original.path)) TrashDayTab.STICKERS else TrashDayTab.PHOTOS
}

/** One calendar day in the trash, in the phone's time zone. */
data class TrashDay(
    val date: LocalDate,
    val items: List<TrashedImage>,
    val daysLeft: Long,
) {
    val totalBytes: Long = items.sumOf { it.original.size }

    /** Non-empty type buckets in tab order. */
    val byType: Map<TrashDayTab, List<TrashedImage>> = run {
        val grouped = items.groupBy(::trashTypeOf)
        TrashDayTab.entries
            .filter { it != TrashDayTab.ALL }
            .mapNotNull { tab -> grouped[tab]?.takeIf { it.isNotEmpty() }?.let { tab to it } }
            .toMap()
    }

    /** Tabs to display for this day: All + each present type when there are two or more types, or just the single type. */
    val availableTabs: List<TrashDayTab> =
        if (byType.size > 1) listOf(TrashDayTab.ALL) + byType.keys else byType.keys.toList()

    fun itemsFor(tab: TrashDayTab): List<TrashedImage> = if (tab == TrashDayTab.ALL) items else byType[tab].orEmpty()
}

/** The earliest calendar day on which trashed files expire, and how many files expire on that day. */
data class EarliestExpiry(val count: Int, val date: LocalDate)

fun daysLeft(purgeAt: Instant, now: Instant = Instant.now()): Long = ceil(Duration.between(now, purgeAt).toMillis() / MILLIS_PER_DAY).toLong().coerceAtLeast(0)

/** Groups [items] by the calendar day they were trashed in [zone], newest day first. */
fun groupTrashByDay(
    items: List<TrashedImage>,
    now: Instant = Instant.now(),
    zone: ZoneId = ZoneId.systemDefault(),
): List<TrashDay> = items
    .groupBy { it.trashedAt.atZone(zone).toLocalDate() }
    .entries
    .sortedByDescending { it.key }
    .map { (date, dayItems) ->
        val sorted = dayItems.sortedByDescending { it.trashedAt }
        TrashDay(date, sorted, daysLeft(sorted.minOf { it.purgeAt }, now))
    }

/** Returns the earliest expiry date and how many items expire on that date, or null when the trash is empty. */
fun earliestExpiry(items: List<TrashedImage>, zone: ZoneId = ZoneId.systemDefault()): EarliestExpiry? {
    if (items.isEmpty()) return null
    val dates = items.map { it.purgeAt.atZone(zone).toLocalDate() }
    val earliest = dates.min()
    return EarliestExpiry(dates.count { it == earliest }, earliest)
}

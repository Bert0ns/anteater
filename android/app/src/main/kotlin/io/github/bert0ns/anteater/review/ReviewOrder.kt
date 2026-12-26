// Display order of a category (docs/design.md §8): by date for the single-image categories, or by
// size. Neither reaches the ranker: photo age is never a deletion signal, and size is only a sort key.
package io.github.bert0ns.anteater.review

import android.content.SharedPreferences
import android.text.format.DateFormat
import androidx.core.content.edit
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale

enum class ReviewOrder {
    OFF,
    DAY,
    WEEK,
    MONTH,

    /** Largest first, in every category. One choice with the dates: the user picks one order at a time. */
    SIZE,
    ;

    /** Whether the groups carry a date and are labeled with it. */
    val byDate get() = this != OFF && this != SIZE

    /** The first day of the day, week or month that holds [date]: the date a group is named by. */
    fun start(date: LocalDate, firstDayOfWeek: DayOfWeek): LocalDate = when (this) {
        OFF, DAY, SIZE -> date
        WEEK -> date.with(TemporalAdjusters.previousOrSame(firstDayOfWeek))
        MONTH -> date.withDayOfMonth(1)
    }

    /** The group's header, in the locale's own format: a day, a week as its first and last day, or a month. */
    fun label(start: LocalDate, locale: Locale): String {
        val day = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
        return when (this) {
            OFF, DAY, SIZE -> day.format(start)
            WEEK -> "${day.format(start)} – ${day.format(start.plusDays(6))}"
            MONTH -> DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "yMMMM"), locale).format(start)
        }
    }

    companion object {
        /** Categories of one image per group: duplicates and bursts keep their order, and a sticker has no use for it. */
        val CATEGORIES = setOf(Category.BLURRY, Category.BAD_EXPOSURE, Category.SCREENSHOT, Category.DOCUMENT, Category.FORWARDED)

        /** What the menu of [category] offers: the dates only where they are allowed, the size everywhere. */
        fun optionsFor(category: Category) = if (category in CATEGORIES) entries else listOf(OFF, SIZE)
    }
}

/** The EXIF day when the index has one, the file's last modified day otherwise. Few images have EXIF. */
fun imageDate(image: MediaRef, capturedAt: LocalDateTime?, zone: ZoneId): LocalDate = capturedAt?.toLocalDate() ?: Instant.ofEpochSecond(0, image.mtimeNs).atZone(zone).toLocalDate()

/** What the sort menu of the audio of Storage offers, the default first. */
val AUDIO_ORDERS = listOf(ReviewOrder.SIZE, ReviewOrder.DAY, ReviewOrder.WEEK, ReviewOrder.MONTH)

/** The choice per category, stored with the other settings. Off until the user picks one. */
class ReviewOrderSetting(private val preferences: SharedPreferences) {
    operator fun get(category: Category): ReviewOrder = ReviewOrder.entries.firstOrNull { it.name == preferences.getString(key(category), null) } ?: ReviewOrder.OFF

    operator fun set(category: Category, value: ReviewOrder) {
        require(value in ReviewOrder.optionsFor(category)) { "$category has no $value grouping" }
        preferences.edit { putString(key(category), value.name) }
    }

    /** The order of the audio of Storage (docs/design.md §6.8): by size until the user picks a date. */
    var audio: ReviewOrder
        get() = AUDIO_ORDERS.firstOrNull { it.name == preferences.getString(AUDIO_KEY, null) } ?: ReviewOrder.SIZE
        set(value) {
            require(value in AUDIO_ORDERS) { "The audio has no $value order" }
            preferences.edit { putString(AUDIO_KEY, value.name) }
        }

    // The key and the enum names keep the old "date grouping" name, so a choice saved before the rename still loads.
    private fun key(category: Category) = "date_grouping_${category.name}"

    private companion object {
        const val AUDIO_KEY = "audio_order"
    }
}

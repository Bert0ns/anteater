// The history of the space the app freed (docs/design.md §9): one total for each day and kind, and nothing about the files.
package io.github.bert0ns.anteater.trash

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import io.github.bert0ns.anteater.model.MediaType
import org.json.JSONArray
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/** Where space came from: files deleted for good, or originals replaced by smaller copies. */
enum class FreedKind {
    DELETED_PHOTOS,
    DELETED_VIDEOS,
    DELETED_AUDIO,
    DELETED_FILES,
    COMPRESSED_PHOTOS,
    COMPRESSED_VIDEOS,
    ;

    companion object {
        fun deleted(mediaType: MediaType) = when (mediaType) {
            MediaType.IMAGE -> DELETED_PHOTOS
            MediaType.VIDEO -> DELETED_VIDEOS
            MediaType.AUDIO -> DELETED_AUDIO
            MediaType.FILE -> DELETED_FILES
        }

        fun compressed(mediaType: MediaType) = if (mediaType == MediaType.VIDEO) COMPRESSED_VIDEOS else COMPRESSED_PHOTOS
    }
}

/** [bytes] of [kind] freed on [day]. As a change to the history, negative [bytes] take back what that day holds. */
data class Freed(val day: LocalDate, val kind: FreedKind, val bytes: Long)

/**
 * Keeps the history in preferences of its own, one total for each day and kind, so it grows with the days used and not
 * with the files. A scan, a compression and the trash screen write it from their own threads.
 */
class SpaceFreed(private val preferences: SharedPreferences) {
    /** Oldest first. */
    fun records(): List<Freed> = synchronized(lock) { read() }

    /** Adds [changes] to their days. A total never goes below zero, so taking back what was never counted costs nothing. */
    fun add(changes: List<Freed>): Unit = synchronized(lock) {
        if (changes.isEmpty()) return
        val totals = read().associateTo(LinkedHashMap()) { (it.day to it.kind) to it.bytes }
        for (change in changes) {
            val key = change.day to change.kind
            val total = (totals[key] ?: 0) + change.bytes
            if (total > 0) totals[key] = total else totals.remove(key)
        }
        val json = JSONArray()
        for ((key, bytes) in totals) json.put(JSONArray(listOf(key.first.toEpochDay(), key.second.name, bytes)))
        // Committed: the files are gone already, so a process killed right after must not forget them.
        preferences.edit(commit = true) { putString(KEY, json.toString()) }
    }

    private fun read(): List<Freed> {
        val saved = preferences.getString(KEY, null) ?: return emptyList()
        return runCatching {
            val json = JSONArray(saved)
            List(json.length()) { json.getJSONArray(it) }.mapNotNull { record ->
                // A kind from a later build is left out.
                val kind = FreedKind.entries.find { it.name == record.getString(1) } ?: return@mapNotNull null
                Freed(LocalDate.ofEpochDay(record.getLong(0)), kind, record.getLong(2))
            }.sortedBy { it.day }
        }.onFailure { Log.w(TAG, "Could not read the history of freed space", it) }.getOrDefault(emptyList())
    }

    companion object {
        private const val TAG = "space-freed"
        private const val KEY = "days"
        private val lock = Any()

        fun forDevice(context: Context) = SpaceFreed(context.getSharedPreferences("space_freed", Context.MODE_PRIVATE))
    }
}

/** All the bytes of [records]. */
fun List<Freed>.totalBytes(): Long = sumOf { it.bytes }

/** The bytes of [records] by kind, every kind listed. */
fun List<Freed>.bytesByKind(): Map<FreedKind, Long> = FreedKind.entries.associateWith { kind -> filter { it.kind == kind }.totalBytes() }

/** The stretch of time the chart shows. */
enum class FreedPeriod { WEEK, MONTH, ALL }

/** The time one bar covers. */
enum class FreedStep { DAY, MONTH, YEAR }

/** The [bytes] freed from [start] until the next bar. */
data class FreedBar(val start: LocalDate, val bytes: Long)

data class FreedChart(val step: FreedStep, val bars: List<FreedBar>) {
    val bytes: Long get() = bars.sumOf { it.bytes }
}

private const val WEEK_DAYS = 7L
private const val MONTH_DAYS = 30L

/** All time has at least this many bars, so a young history is not one bar as wide as the screen. */
private const val MIN_MONTHS = 6L

/** Past this many months, all time shows a bar for each year. */
private const val MAX_MONTHS = 24L

/**
 * The bars of [records] up to [today]: a bar a day for the last 7 or 30 days, and for all time a bar a month, or a year
 * once the history is longer than two years. A bar with nothing freed is there too, so time reads evenly.
 */
fun freedChart(records: List<Freed>, period: FreedPeriod, today: LocalDate): FreedChart {
    fun days(count: Long): FreedChart {
        val byDay = records.groupBy { it.day }
        return FreedChart(FreedStep.DAY, (count - 1 downTo 0).map { today.minusDays(it) }.map { FreedBar(it, byDay[it].orEmpty().totalBytes()) })
    }
    if (period == FreedPeriod.WEEK) return days(WEEK_DAYS)
    if (period == FreedPeriod.MONTH) return days(MONTH_DAYS)
    // A record dated after today, as after the clock was set back, still gets its bar.
    val last = YearMonth.from(maxOf(today, records.maxOfOrNull { it.day } ?: today))
    val first = minOf(YearMonth.from(records.minOfOrNull { it.day } ?: today), last.minusMonths(MIN_MONTHS - 1))
    val months = first.until(last, ChronoUnit.MONTHS) + 1
    if (months <= MAX_MONTHS) {
        val byMonth = records.groupBy { YearMonth.from(it.day) }
        return FreedChart(FreedStep.MONTH, (0 until months).map { first.plusMonths(it) }.map { FreedBar(it.atDay(1), byMonth[it].orEmpty().totalBytes()) })
    }
    val byYear = records.groupBy { it.day.year }
    return FreedChart(FreedStep.YEAR, (first.year..last.year).map { FreedBar(LocalDate.of(it, 1, 1), byYear[it].orEmpty().totalBytes()) })
}

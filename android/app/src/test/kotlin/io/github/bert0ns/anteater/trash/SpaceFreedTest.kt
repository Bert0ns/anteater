package io.github.bert0ns.anteater.trash

import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import io.github.bert0ns.anteater.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
class SpaceFreedTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val history = SpaceFreed.forDevice(context)
    private val today = LocalDate.of(2026, 12, 4)

    private fun freed(daysAgo: Long, bytes: Long, kind: FreedKind = FreedKind.DELETED_PHOTOS) = Freed(today.minusDays(daysAgo), kind, bytes)

    @Test
    fun `it keeps one total for each day and kind, oldest first, for the next one to read`() {
        history.add(listOf(freed(0, 10), freed(0, 5, FreedKind.COMPRESSED_VIDEOS)))
        history.add(listOf(freed(0, 7), freed(3, 2)))

        assertEquals(
            listOf(freed(3, 2), freed(0, 17), freed(0, 5, FreedKind.COMPRESSED_VIDEOS)),
            SpaceFreed.forDevice(context).records(),
        )
    }

    @Test
    fun `taking back never leaves a day below zero`() {
        history.add(listOf(freed(1, 10, FreedKind.COMPRESSED_PHOTOS), freed(0, 4)))

        history.add(listOf(freed(1, -3, FreedKind.COMPRESSED_PHOTOS)))
        assertEquals(11, history.records().totalBytes())

        history.add(listOf(freed(1, -100, FreedKind.COMPRESSED_PHOTOS), freed(9, -5)))
        assertEquals(listOf(freed(0, 4)), history.records())

        // What was never counted costs a later total nothing.
        history.add(listOf(freed(9, 6)))
        assertEquals(10, history.records().totalBytes())
    }

    @Test
    fun `writes from several threads all count`() {
        val threads = List(4) { thread { repeat(50) { SpaceFreed.forDevice(context).add(listOf(freed(0, 1))) } } }
        threads.forEach { it.join() }

        assertEquals(listOf(freed(0, 200)), history.records())
    }

    @Test
    fun `a history that cannot be read is empty, and a kind it does not know is left out`() {
        val preferences = context.getSharedPreferences("space_freed", Context.MODE_PRIVATE)
        preferences.edit { putString("days", "not json") }
        assertEquals(emptyList<Freed>(), history.records())

        preferences.edit { putString("days", """[[${today.toEpochDay()},"DELETED_MESSAGES",3],[${today.toEpochDay()},"DELETED_VIDEOS",4]]""") }
        assertEquals(listOf(freed(0, 4, FreedKind.DELETED_VIDEOS)), history.records())
    }

    @Test
    fun `it keeps days, kinds and bytes, and nothing else`() {
        history.add(listOf(freed(0, 4)))

        val saved = context.getSharedPreferences("space_freed", Context.MODE_PRIVATE).all
        assertEquals(mapOf("days" to """[[${today.toEpochDay()},"DELETED_PHOTOS",4]]"""), saved)
    }

    @Test
    fun `deleted audio and deleted files each have a kind`() {
        assertEquals(FreedKind.DELETED_AUDIO, FreedKind.deleted(MediaType.AUDIO))
        assertEquals(FreedKind.DELETED_FILES, FreedKind.deleted(MediaType.FILE))
    }

    @Test
    fun `the totals by kind list every kind`() {
        val byKind = listOf(freed(2, 3), freed(0, 4), freed(0, 9, FreedKind.COMPRESSED_VIDEOS)).bytesByKind()

        assertEquals(mapOf(FreedKind.DELETED_PHOTOS to 7L, FreedKind.DELETED_VIDEOS to 0L, FreedKind.DELETED_AUDIO to 0L, FreedKind.DELETED_FILES to 0L, FreedKind.COMPRESSED_PHOTOS to 0L, FreedKind.COMPRESSED_VIDEOS to 9L), byKind)
    }

    @Test
    fun `the week and the month have a bar a day, up to today`() {
        val records = listOf(freed(40, 100), freed(29, 20), freed(7, 8), freed(6, 3), freed(0, 1), freed(0, 2, FreedKind.DELETED_VIDEOS))

        val week = freedChart(records, FreedPeriod.WEEK, today)
        assertEquals(FreedStep.DAY, week.step)
        assertEquals((6L downTo 0).map { today.minusDays(it) }, week.bars.map { it.start })
        assertEquals(listOf(3L, 0, 0, 0, 0, 0, 3), week.bars.map { it.bytes })

        val month = freedChart(records, FreedPeriod.MONTH, today)
        assertEquals(30, month.bars.size)
        assertEquals(34, month.bytes)
    }

    @Test
    fun `all time has a bar a month, at least six`() {
        val chart = freedChart(listOf(freed(40, 100), freed(0, 1)), FreedPeriod.ALL, today)

        assertEquals(FreedStep.MONTH, chart.step)
        assertEquals((7..12).map { LocalDate.of(2026, it, 1) }, chart.bars.map { it.start })
        assertEquals(listOf(0L, 0, 0, 100, 0, 1), chart.bars.map { it.bytes })
    }

    @Test
    fun `all time past two years has a bar a year`() {
        val old = Freed(LocalDate.of(2024, 12, 31), FreedKind.DELETED_PHOTOS, 5)

        val chart = freedChart(listOf(old, freed(0, 1)), FreedPeriod.ALL, today)

        assertEquals(FreedStep.YEAR, chart.step)
        assertEquals((2024..2026).map { LocalDate.of(it, 1, 1) }, chart.bars.map { it.start })
        assertEquals(listOf(5L, 0, 1), chart.bars.map { it.bytes })
        // Exactly two years of months still reads by month.
        assertEquals(24, freedChart(listOf(Freed(LocalDate.of(2025, 1, 1), FreedKind.DELETED_PHOTOS, 5)), FreedPeriod.ALL, today).bars.size)
    }

    @Test
    fun `all time keeps a record dated after today`() {
        val chart = freedChart(listOf(freed(-40, 9)), FreedPeriod.ALL, today)

        assertEquals(LocalDate.of(2027, 1, 1), chart.bars.last().start)
        assertEquals(9, chart.bytes)
    }
}

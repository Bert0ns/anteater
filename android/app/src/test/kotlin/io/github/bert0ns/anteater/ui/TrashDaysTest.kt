package io.github.bert0ns.anteater.ui

import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.trash.TrashedImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class TrashDaysTest {
    private val retention = Duration.ofDays(30)

    private fun item(
        name: String,
        trashedAt: Instant,
        size: Long = 1_000,
        mediaType: MediaType = MediaType.IMAGE,
        folder: String = "/sdcard/DCIM/Camera",
    ) = TrashedImage(
        MediaRef("$folder/$name", size, 0, mediaType),
        trashedAt,
        File("/sdcard/.anteater-trash/$name/$name"),
        trashedAt + retention,
    )

    @Test
    fun `groups follow the phone time zone across a day boundary`() {
        val rome = ZoneId.of("Europe/Rome")
        val utc = ZoneId.of("UTC")
        // 2026-12-18 23:30 UTC is already 2026-12-19 00:30 in Europe/Rome (CET, UTC+1).
        val lateUtc = Instant.parse("2026-12-18T23:30:00Z")
        val earlierUtc = Instant.parse("2026-12-18T22:30:00Z")
        val items = listOf(item("a.jpg", earlierUtc), item("b.jpg", lateUtc))

        val inUtc = groupTrashByDay(items, now = lateUtc, zone = utc)
        assertEquals(listOf(LocalDate.of(2026, 12, 18)), inUtc.map { it.date })
        assertEquals(2, inUtc.single().items.size)

        val inRome = groupTrashByDay(items, now = lateUtc, zone = rome)
        assertEquals(listOf(LocalDate.of(2026, 12, 19), LocalDate.of(2026, 12, 18)), inRome.map { it.date })
        assertEquals(listOf("b.jpg"), inRome[0].items.map { it.file.name })
        assertEquals(listOf("a.jpg"), inRome[1].items.map { it.file.name })
    }

    @Test
    fun `spring-forward daylight saving time keeps the day boundary intact`() {
        val rome = ZoneId.of("Europe/Rome")
        // In Europe/Rome, 2026-03-29 springs forward from 02:00 CET (+01:00) to 03:00 CEST (+02:00).
        val beforeMidnight = ZonedDateTime.of(2026, 3, 28, 23, 30, 0, 0, rome).toInstant()
        val beforeJump = ZonedDateTime.of(2026, 3, 29, 1, 30, 0, 0, rome).toInstant()
        val afterJump = ZonedDateTime.of(2026, 3, 29, 3, 30, 0, 0, rome).toInstant()
        val items = listOf(item("prev.jpg", beforeMidnight), item("early.jpg", beforeJump), item("late.jpg", afterJump))

        val days = groupTrashByDay(items, now = afterJump, zone = rome)

        assertEquals(listOf(LocalDate.of(2026, 3, 29), LocalDate.of(2026, 3, 28)), days.map { it.date })
        assertEquals(listOf("late.jpg", "early.jpg"), days[0].items.map { it.file.name })
        assertEquals(listOf("prev.jpg"), days[1].items.map { it.file.name })
        assertEquals(30L, days[0].daysLeft)
    }

    @Test
    fun `fall-back daylight saving time groups both 02-30 instants into the same day`() {
        val rome = ZoneId.of("Europe/Rome")
        // In Europe/Rome, 2026-10-25 falls back from 03:00 CEST (+02:00) to 02:00 CET (+01:00).
        val first0230 = Instant.parse("2026-10-25T00:30:00Z") // 02:30+02:00
        val second0230 = Instant.parse("2026-10-25T01:30:00Z") // 02:30+01:00
        val prevNight = Instant.parse("2026-10-24T21:30:00Z") // 23:30+02:00 on Oct 24
        val items = listOf(item("prev.jpg", prevNight), item("first.jpg", first0230), item("second.jpg", second0230))

        val days = groupTrashByDay(items, now = second0230, zone = rome)

        assertEquals(listOf(LocalDate.of(2026, 10, 25), LocalDate.of(2026, 10, 24)), days.map { it.date })
        assertEquals(listOf("second.jpg", "first.jpg"), days[0].items.map { it.file.name })
        assertEquals(listOf("prev.jpg"), days[1].items.map { it.file.name })
    }

    @Test
    fun `stickers stay apart from photos and available tabs include only present types`() {
        val now = Instant.parse("2026-12-18T12:00:00Z")
        val photo = item("a.jpg", now)
        val sticker = item("s.webp", now, folder = "/sdcard/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Stickers")
        val audio = item("voice.opus", now, mediaType = MediaType.AUDIO, folder = "/sdcard/Recordings")

        val day = groupTrashByDay(listOf(photo, sticker, audio), now = now, zone = ZoneId.of("UTC")).single()

        assertEquals(listOf(TrashDayTab.ALL, TrashDayTab.PHOTOS, TrashDayTab.STICKERS, TrashDayTab.AUDIO), day.availableTabs)
        assertEquals(listOf(photo), day.itemsFor(TrashDayTab.PHOTOS))
        assertEquals(listOf(sticker), day.itemsFor(TrashDayTab.STICKERS))
        assertEquals(listOf(audio), day.itemsFor(TrashDayTab.AUDIO))
        assertEquals(3, day.itemsFor(TrashDayTab.ALL).size)
    }

    @Test
    fun `earliest expiry counts every item expiring on the first day`() {
        val utc = ZoneId.of("UTC")
        assertNull(earliestExpiry(emptyList(), utc))

        val old1 = item("old1.jpg", Instant.parse("2026-12-02T08:00:00Z"))
        val old2 = item("old2.jpg", Instant.parse("2026-12-02T19:00:00Z"))
        val recent = item("new.jpg", Instant.parse("2026-12-18T10:00:00Z"))

        val expiry = earliestExpiry(listOf(recent, old1, old2), utc)
        assertEquals(EarliestExpiry(2, LocalDate.of(2027, 1, 1)), expiry)
    }
}

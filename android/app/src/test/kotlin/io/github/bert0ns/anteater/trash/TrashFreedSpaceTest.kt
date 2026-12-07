package io.github.bert0ns.anteater.trash

import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.toMediaRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** What the trash tells the history of freed space (docs/design.md §9). */
@RunWith(RobolectricTestRunner::class)
class TrashFreedSpaceTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val volume by lazy { folder.newFolder("storage") }
    private var now = Instant.parse("2026-10-19T12:00:00Z")
    private val clock = object : Clock() {
        override fun instant() = now
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: ZoneId) = this
    }
    private val first = LocalDate.of(2026, 10, 19)

    /** The history as [SpaceFreed] would end up, without its clamp: every change the trash told, in order. */
    private val told = mutableListOf<Freed>()
    private val trash by lazy { AppTrash({ listOf(volume) }, clock, freed = { told += it }, zone = { ZoneOffset.UTC }) }

    private fun file(name: String, size: Int, mediaType: MediaType = MediaType.IMAGE): MediaRef {
        val file = File(volume, "DCIM/$name").apply {
            parentFile!!.mkdirs()
            writeBytes(ByteArray(size))
            setLastModified(1_700_000_000_000)
        }
        return file.toMediaRef(mediaType)
    }

    private fun copyOf(original: MediaRef, size: Int): File = copyFileFor(File(original.path), original.mediaType).apply { writeBytes(ByteArray(size)) }

    private fun total() = told.sumOf { it.bytes }

    private fun test(block: suspend AppTrash.() -> Unit) = runBlocking { trash.block() }

    @Test
    fun `moving to the trash and restoring free nothing`() = test {
        val photo = file("a.jpg", 100)
        moveToTrash(listOf(photo))
        restore(listOf(photo))

        assertEquals(emptyList<Freed>(), told)
    }

    @Test
    fun `a purge counts each file it deleted, by media type, on the day it deleted it`() = test {
        val photo = file("a.jpg", 100)
        val video = file("b.mp4", 300, MediaType.VIDEO)
        moveToTrash(listOf(photo, video))
        now += Duration.ofDays(2)

        purge(listOf(photo, video, file("never-trashed.jpg", 7)))

        assertEquals(
            setOf(Freed(first.plusDays(2), FreedKind.DELETED_PHOTOS, 100), Freed(first.plusDays(2), FreedKind.DELETED_VIDEOS, 300)),
            told.toSet(),
        )
    }

    @Test
    fun `a purged file counts as a deleted file`() = test {
        val pdf = file("a.pdf", 50, MediaType.FILE)
        moveToTrash(listOf(pdf))

        purge(listOf(pdf))

        assertEquals(listOf(Freed(first, FreedKind.DELETED_FILES, 50)), told)
    }

    @Test
    fun `purging named items and expired ones count too, each once`() = test {
        val (named, expired) = moveToTrash(listOf(file("a.jpg", 100), file("b.jpg", 20)))

        purgeItems(listOf(named.file, named.file))
        assertEquals(100, total())
        now += Duration.ofDays(31)
        purgeExpired()
        purgeExpired()
        purgeItems(listOf(expired.file))

        assertEquals(120, total())
    }

    @Test
    fun `a file the system would not delete counts nothing`() = test {
        moveToTrash(listOf(file("a.jpg", 100)))
        val stuck = trashed().single().file.parentFile!!
        assumeTrue("the folder is still deletable (running as root?)", stuck.setWritable(false) && !stuck.canWrite())

        try {
            purge(trashed().map { it.original })
        } finally {
            stuck.setWritable(true)
        }

        assertEquals(emptyList<Freed>(), told)
    }

    @Test
    fun `a swap counts what the copy saves, and purging the original adds nothing`() = test {
        val video = file("a.mp4", 100, MediaType.VIDEO)

        replaceWithCopy(video, copyOf(video, 30))
        assertEquals(listOf(Freed(first, FreedKind.COMPRESSED_VIDEOS, 70)), told)
        now += Duration.ofDays(31)
        purgeExpired()

        assertEquals(70, total())
    }

    @Test
    fun `purging the copy of a purged original counts the copy, so the whole file adds up`() = test {
        val photo = file("a.jpg", 100)
        val copy = (replaceWithCopy(photo, copyOf(photo, 30)) as Swap.Swapped).copy
        purge(listOf(photo))

        moveToTrash(listOf(copy))
        purge(listOf(copy))

        assertEquals(100, total())
    }

    @Test
    fun `restoring a compressed original takes the saving back from its day, and purging the copy adds nothing`() = test {
        val photo = file("a.jpg", 100)
        val copy = (replaceWithCopy(photo, copyOf(photo, 30)) as Swap.Swapped).copy
        now += Duration.ofDays(5)

        assertEquals(listOf(photo), restore(listOf(photo)))

        assertEquals(listOf(Freed(first, FreedKind.COMPRESSED_PHOTOS, 70), Freed(first, FreedKind.COMPRESSED_PHOTOS, -70)), told)
        assertEquals(listOf(copy), trashed().map { it.original })
        purge(listOf(copy))
        assertEquals(0, total())
    }

    @Test
    fun `a copy that was in the trash before its original came back frees nothing either`() = test {
        val photo = file("a.jpg", 100)
        val copy = (replaceWithCopy(photo, copyOf(photo, 30)) as Swap.Swapped).copy
        moveToTrash(listOf(copy))

        assertEquals(listOf(photo), restore(listOf(photo)))
        purge(listOf(copy))

        assertEquals(0, total())
    }

    @Test
    fun `a restore that fails takes nothing back`() = test {
        val photo = file("a.jpg", 100)
        replaceWithCopy(photo, copyOf(photo, 30))
        File(photo.path).writeText("edited since")

        assertEquals(emptyList<MediaRef>(), restore(listOf(photo)))

        assertEquals(70, total())
    }

    @Test
    fun `a swap that fails counts nothing, and purging what it left counts the whole original`() = test {
        val photo = file("a.jpg", 100)
        mover = { _, _ -> throw IOException("simulated") }

        assertEquals(Swap.LeftInTrash, replaceWithCopy(photo, copyOf(photo, 30)))
        assertEquals(emptyList<Freed>(), told)
        purge(listOf(photo))

        assertEquals(listOf(Freed(first, FreedKind.DELETED_PHOTOS, 100)), told)
    }

    @Test
    fun `an original compressed before the history counts what its copy saved when it is purged`() = test {
        val photo = file("a.jpg", 100)
        replaceWithCopy(photo, copyOf(photo, 30))
        // As a build without the history left it: no mark in the item's folder.
        Files.delete(File(trashed().single().file.parentFile, "space-counted").toPath())
        told.clear()
        now += Duration.ofDays(3)

        purge(listOf(photo))

        assertEquals(listOf(Freed(first, FreedKind.COMPRESSED_PHOTOS, 70)), told)
    }

    @Test
    fun `restoring an original compressed before the history takes nothing back, and its copy frees nothing`() = test {
        val photo = file("a.jpg", 100)
        val copy = (replaceWithCopy(photo, copyOf(photo, 30)) as Swap.Swapped).copy
        Files.delete(File(trashed().single().file.parentFile, "space-counted").toPath())
        told.clear()

        restore(listOf(photo))
        purge(listOf(copy))

        assertEquals(emptyList<Freed>(), told)
    }

    @Test
    fun `a history that cannot be written stops no deletion`() = runBlocking {
        val broken = AppTrash({ listOf(volume) }, clock, freed = { throw IOException("simulated disk full") })
        val photo = file("a.jpg", 100)
        broken.moveToTrash(listOf(photo))

        assertEquals(listOf(photo), broken.purge(listOf(photo)))
    }

    @Test
    fun `a purge racing with a restore does not count the restored file`() = runBlocking {
        val photo = file("a.jpg", 100)
        trash.moveToTrash(listOf(photo))
        val moving = CountDownLatch(1)
        val allowFinish = CountDownLatch(1)
        val realMover = trash.mover
        trash.mover = { from, to ->
            realMover(from, to)
            moving.countDown()
            assertTrue(allowFinish.await(5, TimeUnit.SECONDS))
        }

        val restoring = async(Dispatchers.Default) { trash.restore(listOf(photo)) }
        assertTrue(moving.await(5, TimeUnit.SECONDS))
        val purging = async(Dispatchers.Default) { trash.purge(listOf(photo)) }
        // Let purge reach the lock while restore still holds it after moving the file back.
        Thread.sleep(50)
        allowFinish.countDown()

        assertEquals(listOf(photo), restoring.await())
        purging.await()
        assertEquals(emptyList<Freed>(), told)
    }
}

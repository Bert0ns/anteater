package io.github.bert0ns.anteater.files

import androidx.test.core.app.ApplicationProvider
import io.github.bert0ns.anteater.index.memoryIndex
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.ReviewState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

private val JPEG = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xe0.toByte()) + ByteArray(60)
private val MP4 = byteArrayOf(0, 0, 0, 0x18) + "ftypisom".toByteArray() + ByteArray(12)
private const val NOW = 1_800_000_000_000L
private const val OLD = NOW - 3_600_000L

@RunWith(RobolectricTestRunner::class)
class DownloadsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val index = memoryIndex()

    @After
    fun close() = index.close()

    private fun volume() = folder.root.also { File(it, "Download").mkdirs() }

    private fun download(name: String, bytes: ByteArray = "text".toByteArray(), modified: Long = OLD) = File(volume(), "Download/$name").apply {
        parentFile!!.mkdirs()
        writeBytes(bytes)
        setLastModified(modified)
    }

    private fun movable() = movableDownloads(listOf(folder.root.path), NOW)

    @Test
    fun `photos, videos, audio and documents are listed with the scan's type, by name`() {
        download("photo.jpg", JPEG)
        download("clip.mp4", MP4)
        download("song.mp3")
        download("report.pdf")
        // The head decides, not the extension.
        download("photo.pdf", JPEG)
        assertEquals(
            listOf("clip.mp4" to MediaType.VIDEO, "photo.jpg" to MediaType.IMAGE, "photo.pdf" to MediaType.IMAGE, "report.pdf" to MediaType.FILE, "song.mp3" to MediaType.AUDIO),
            movable().map { File(it.path).name to it.mediaType },
        )
    }

    @Test
    fun `folders, empty, temporary, recent, archive, apk and other files are left out`() {
        download("sub/inner.pdf")
        download("empty.pdf", ByteArray(0))
        download("photo.jpg.part", JPEG)
        download("new.pdf", modified = NOW - 60_000)
        download("backup.zip")
        download("app.apk")
        download("notes.xyz")
        download("raw.arw", ByteArray(64) { 1 })
        download(".nomedia")
        assertEquals(emptyList<MediaRef>(), movable())
    }

    @Test
    fun `each type moves to its folder on the same volume, which is made only when a file moves there`() {
        download("photo.jpg", JPEG)
        download("song.mp3")
        download("report.pdf")
        val moved = runBlocking { organizeDownloads(ApplicationProvider.getApplicationContext(), index, movable(), { emptySet() }, {}) }
        assertEquals(3, moved.moved.size)
        assertEquals(0, moved.collisions)
        assertTrue(File(folder.root, "Pictures/photo.jpg").isFile)
        assertTrue(File(folder.root, "Music/song.mp3").isFile)
        assertTrue(File(folder.root, "Documents/report.pdf").isFile)
        assertFalse(File(folder.root, "Movies").exists())
        assertEquals(emptyList<String>(), File(folder.root, "Download").list()!!.toList())
    }

    @Test
    fun `a file whose name is taken stays in Download and nothing is overwritten`() {
        download("report.pdf", "new".toByteArray())
        File(folder.root, "Documents").mkdirs()
        File(folder.root, "Documents/report.pdf").writeText("old")
        val moved = runBlocking { organizeDownloads(ApplicationProvider.getApplicationContext(), index, movable(), { emptySet() }, {}) }
        assertEquals(0, moved.moved.size)
        assertEquals(1, moved.collisions)
        assertEquals("new", File(folder.root, "Download/report.pdf").readText())
        assertEquals("old", File(folder.root, "Documents/report.pdf").readText())
    }

    @Test
    fun `a file gone before the move makes no folder`() {
        val report = download("report.pdf")
        val listed = movable()
        report.delete()
        val moved = runBlocking { organizeDownloads(ApplicationProvider.getApplicationContext(), index, listed, { emptySet() }, {}) }
        assertEquals(0, moved.moved.size)
        assertFalse(File(folder.root, "Documents").exists())
    }

    @Test
    fun `favourites are asked back for their new paths`() {
        val favorite = download("liked.jpg", JPEG)
        download("other.jpg", JPEG)
        var asked: Collection<String>? = null
        runBlocking { organizeDownloads(ApplicationProvider.getApplicationContext(), index, movable(), { paths -> paths.filter { it == favorite.path }.toSet() }, { asked = it }) }
        assertEquals(listOf(File(folder.root, "Pictures/liked.jpg").path), asked)
    }

    @Test
    fun `the index follows a moved file it holds, with its review state and kind, and records no other`() = runBlocking {
        val report = download("report.pdf")
        download("song.mp3")
        index.record(MediaRef(report.path, report.length(), report.lastModified() * 1_000_000, MediaType.FILE))
        index.setReviewState(report.path, ReviewState.KEPT)
        organizeDownloads(ApplicationProvider.getApplicationContext(), index, movable(), { emptySet() }, {})
        val moved = File(folder.root, "Documents/report.pdf").path
        assertEquals(ReviewState.KEPT, index.reviewState(moved))
        assertEquals(FileKind.DOCUMENT, index.fileKind(moved))
        assertNull(index.media(report.path))
        assertNull(index.media(File(folder.root, "Music/song.mp3").path))
    }
}

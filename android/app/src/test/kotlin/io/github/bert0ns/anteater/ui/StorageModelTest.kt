package io.github.bert0ns.anteater.ui

import io.github.bert0ns.anteater.folders.AudioSource
import io.github.bert0ns.anteater.index.StorageItem
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.review.ReviewOrder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

/** A read of the files that ends late, after the user has chosen something else. */
class StorageModelTest {
    private var files = listOf(
        audio("a.m4a", 30, AudioSource.CHAT, LocalDate.of(2026, 1, 5), kept = false),
        audio("b.m4a", 20, AudioSource.OTHER, LocalDate.of(2026, 3, 9), kept = false),
        audio("c.m4a", 10, AudioSource.CHAT, LocalDate.of(2026, 2, 2), kept = false),
    )

    /** Holds the next read until it completes. */
    private var gate: CompletableDeferred<Unit>? = null

    private var held = emptySet<String>()
    private var loads = 0

    private val model = StorageModel({ files.also { gate?.await() } }, { null }, { loads++ }, { held }).apply { open(StorageTab.AUDIO, ReviewOrder.SIZE, DayOfWeek.MONDAY) }

    private fun audio(name: String, size: Long, source: AudioSource, day: LocalDate, kept: Boolean) = storageFile("/sdcard/$name", size, MediaType.AUDIO, kept = kept, source = source, day = day)

    private fun names(items: List<StorageItem>) = items.map { it.file.path.substringAfterLast('/') }

    private val state get() = model.state.value

    /** Starts a read, runs [meanwhile] while it waits, then lets it end. */
    private fun lateRead(acted: Set<String> = emptySet(), meanwhile: () -> Unit) = runBlocking {
        val gate = CompletableDeferred<Unit>()
        this@StorageModelTest.gate = gate
        val read = async(start = CoroutineStart.UNDISPATCHED) { model.reload(acted) }
        meanwhile()
        gate.complete(Unit)
        read.await()
    }

    @Test
    fun `a late read keeps the source, the order and the selection chosen while it ran`() {
        runBlocking { model.reload() }
        model.toggle("/sdcard/b.m4a")

        lateRead {
            model.setSource(AudioSource.CHAT)
            model.setOrder(ReviewOrder.MONTH)
            model.toggle("/sdcard/c.m4a")
        }

        assertEquals(AudioSource.CHAT, state.source)
        assertEquals(ReviewOrder.MONTH, state.order)
        assertEquals(listOf("c.m4a", "a.m4a"), names(state.listed))
        assertEquals(setOf("/sdcard/c.m4a"), state.selected)
    }

    @Test
    fun `a late read after a trash takes only what was trashed out of the selection`() {
        runBlocking { model.reload() }
        model.toggle("/sdcard/a.m4a")
        files = files.drop(1)

        lateRead(acted = setOf("/sdcard/a.m4a")) { model.toggle("/sdcard/c.m4a") }

        assertEquals(setOf("/sdcard/c.m4a"), state.selected)
        assertEquals(listOf("c.m4a"), names(state.chosen))
    }

    @Test
    fun `a read that was stopped changes nothing`() {
        runBlocking { model.reload() }
        model.toggle("/sdcard/a.m4a")
        val before = state
        files = emptyList()
        runBlocking {
            gate = CompletableDeferred()
            val read = launch(start = CoroutineStart.UNDISPATCHED) { model.reload() }
            read.cancelAndJoin()
        }

        assertEquals(before, state)
    }

    private val compressible get() = names(state.listed) to names(state.compressible)

    /** A batch changed what is held, and the model was told. */
    private suspend fun hold(vararg paths: String) {
        held = paths.toSet()
        model.hold()
    }

    private fun openCompressible() {
        files = listOf("a.mp4", "b.mp4").map { storageFile("/sdcard/$it", 10, MediaType.VIDEO, saving = 5) }
        model.open(StorageTab.VIDEOS, ReviewOrder.SIZE, DayOfWeek.MONDAY)
        runBlocking { model.reload() }
        model.setFilter(MediaFilter.COMPRESSIBLE)
        model.selectPage()
    }

    @Test
    fun `a video a batch takes leaves what can be compressed before the files are read again`() {
        openCompressible()

        runBlocking { hold("/sdcard/a.mp4") }

        assertEquals(listOf("b.mp4") to listOf("b.mp4"), compressible)
        model.setFilter(MediaFilter.ALL)
        assertEquals(listOf("a.mp4", "b.mp4"), names(state.listed))
    }

    @Test
    fun `a read that began before the batch does not offer its video again`() {
        openCompressible()

        lateRead { runBlocking { hold("/sdcard/a.mp4") } }

        assertEquals(listOf("b.mp4") to listOf("b.mp4"), compressible)
    }

    @Test
    fun `a read after a cancelled batch offers its video, before the model is told of the cancellation`() {
        openCompressible()
        runBlocking { hold("/sdcard/a.mp4") }
        val before = loads

        held = emptySet()
        runBlocking { model.reload() }

        assertEquals(listOf("a.mp4", "b.mp4"), names(state.listed))
        assertEquals(before + 1, loads)
    }

    @Test
    fun `a video a batch is done with is offered again only by a new read`() {
        openCompressible()
        runBlocking { hold("/sdcard/a.mp4") }

        runBlocking { hold() }
        assertEquals(listOf("b.mp4"), names(state.listed))

        runBlocking { model.reload() }
        assertEquals(listOf("a.mp4", "b.mp4"), names(state.listed))
    }

    @Test
    fun `a heart shows on the tile and on the selection, and a new read says what the gallery says`() {
        runBlocking { model.reload() }
        model.toggle("/sdcard/a.m4a")

        model.setFavorite("/sdcard/a.m4a", true)

        assertEquals(listOf(true, false, false), state.shown.map { it.favorite })
        assertEquals(listOf(true), state.chosen.map { it.favorite })

        runBlocking { model.reload() }
        assertEquals(listOf(false, false, false), state.shown.map { it.favorite })
    }
}

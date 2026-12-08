package io.github.bert0ns.anteater.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AudioPlaybackTest {
    private val players = mutableListOf<FakePlayer>()
    private val list = AudioPlayback(advance = true) { FakePlayer().also(players::add) }
    private val single = AudioPlayback(advance = false) { FakePlayer().also(players::add) }
    private val one = "/sdcard/Music/one.mp3"
    private val two = "/sdcard/WhatsApp/Media/WhatsApp Voice Notes/two.opus"
    private val three = "/sdcard/Music/three.m4a"
    private val midi = "/sdcard/Music/song.mid"

    private fun idle() = shadowOf(android.os.Looper.getMainLooper()).idle()

    @Test
    fun `a new file, a seek and a stop reset what the spectrum has heard, and a pause keeps it`() {
        var resets = 0
        val playback = AudioPlayback(advance = false, onReset = { resets++ }) { FakePlayer().also(players::add) }

        playback.play(one)
        assertEquals(1, resets)
        playback.seekTo(one, 5_000)
        assertEquals(2, resets)
        playback.toggle(one)
        assertEquals(2, resets)
        playback.play(two)
        assertEquals(3, resets)
        playback.stop()
        assertEquals(4, resets)
    }

    @Test
    fun `nothing makes a player until a file plays`() {
        list.setQueue(listOf(one, two))
        list.cycleSpeed()
        list.pause()
        list.stop()

        assertTrue(players.isEmpty())
    }

    @Test
    fun `a file plays with audio focus and without looping, and a toggle pauses it and plays it again`() {
        list.play(one)

        val player = players.single()
        assertEquals(listOf(one), player.paths)
        assertTrue(player.playing)
        assertTrue(player.focus)
        assertFalse(player.repeating)
        assertEquals(one, list.loaded)
        assertTrue(list.playing)

        list.toggle(one)
        assertFalse(player.playing)
        assertFalse(list.playing)
        assertEquals(one, list.loaded)

        list.toggle(one)
        assertTrue(player.playing)
    }

    @Test
    fun `switching rows plays the other file on the same player`() {
        list.play(one)
        list.toggle(two)

        assertEquals(1, players.size)
        assertEquals(listOf(two), players.single().paths)
        assertEquals(two, list.loaded)
        assertTrue(list.playing)
    }

    @Test
    fun `a seek moves the loaded file, and starts another one there`() {
        list.play(one)
        list.seekTo(one, 12_000)
        assertEquals(12_000, players.single().positionMs)

        list.seekTo(two, 5_000)
        assertEquals(listOf(two), players.single().paths)
        assertEquals(5_000, players.single().positionMs)
        assertTrue(list.playing)
    }

    @Test
    fun `the speed goes 1x, 1,5x, 2x and back, and stays across files`() {
        list.play(one)
        val player = players.single()
        assertEquals(1f, player.playbackSpeed)

        list.cycleSpeed()
        assertEquals(1.5f, list.speed)
        assertEquals(1.5f, player.playbackSpeed)
        list.cycleSpeed()
        assertEquals(2f, player.playbackSpeed)

        list.stop()
        list.play(two)
        assertEquals(2f, player.playbackSpeed)

        list.cycleSpeed()
        assertEquals(1f, list.speed)
        assertEquals(1f, player.playbackSpeed)
    }

    @Test
    fun `a file that ends starts the next playable one of the list, and the last one stays at its end`() {
        list.setQueue(listOf(one, midi, two))
        list.play(one)
        val player = players.single()

        player.ended()
        idle()
        assertEquals(listOf(two), player.paths)
        assertEquals(two, list.loaded)
        assertTrue(player.playing)

        player.ended()
        idle()
        assertEquals(two, list.loaded)
        assertFalse(list.playing)

        list.toggle(two) // plays it again from the start
        assertEquals(0, player.positionMs)
        assertTrue(list.playing)
    }

    @Test
    fun `a paused file that reaches its end, as a seek to the end does, does not start the next one`() {
        list.setQueue(listOf(one, two))
        list.play(one)
        list.pause()

        players.single().ended()
        idle()

        assertEquals(one, list.loaded)
        assertEquals(listOf(one), players.single().paths)
        assertFalse(players.single().playing)
    }

    @Test
    fun `without advance a file that ends stays at its end`() {
        single.setQueue(listOf(one, two))
        single.play(one)

        players.single().ended()
        idle()

        assertEquals(one, single.loaded)
        assertFalse(single.playing)
    }

    @Test
    fun `a list that no longer shows the file stops it, as a page, filter or tab change or a trash does`() {
        list.setQueue(listOf(one, two))
        list.play(one)

        list.setQueue(listOf(one, two, three))
        assertEquals(one, list.loaded)

        list.setQueue(listOf(two, three))
        assertNull(list.loaded)
        assertNull(list.current)
        assertEquals(emptyList<String>(), players.single().paths)
    }

    @Test
    fun `a format the player cannot play says so without trying, and stops what played`() {
        list.play(one)
        list.play(midi)

        assertEquals(midi, list.failed)
        assertEquals(midi, list.current)
        assertNull(list.loaded)
        assertEquals(emptyList<String>(), players.single().paths)
        assertFalse(canPlayAudio("/sdcard/Music/a.WMA"))
        assertTrue(canPlayAudio("/sdcard/Music/a.opus"))

        list.play(one)
        assertNull(list.failed)
    }

    @Test
    fun `a file the player fails on is a can't play, and stops`() {
        list.play(two)
        players.single().fail()
        idle()

        assertEquals(two, list.failed)
        assertNull(list.loaded)
        assertFalse(list.playing)
    }

    @Test
    fun `a pause keeps the file where it was, a stop lets it go, and a release lets the player go and the speed back to 1x`() {
        list.play(one)
        list.seekTo(one, 3_000)
        list.cycleSpeed()

        list.pause()
        assertFalse(players.single().playing)
        assertEquals(one, list.loaded)
        assertEquals(3_000, list.positionMs)

        list.stop()
        assertNull(list.loaded)
        assertFalse(players.single().released)

        list.release()
        assertTrue(players.single().released)
        assertEquals(1f, list.speed)
    }
}

package io.github.bert0ns.anteater.ui

import android.content.Intent
import android.media.AudioManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.lifecycle.Lifecycle
import androidx.media3.common.C
import io.github.bert0ns.anteater.files.FileKind
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36]) // Compose tests reach InputManager.getInstance, which SDK 37 removed
class AudioControlsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val players = Players()
    private val one = MediaRef("/storage/emulated/0/Music/one.mp3", 3_000_000, 0, MediaType.AUDIO)
    private val two = MediaRef("/storage/emulated/0/Music/two.opus", 40_000, 0, MediaType.AUDIO)
    private val song = MediaRef("/storage/emulated/0/Music/song.wma", 1_000_000, 0, MediaType.AUDIO)

    private fun list(selected: Boolean = false, onToggle: () -> Unit = {}, onHold: () -> Unit = {}): AudioPlayback {
        lateinit var playback: AudioPlayback
        compose.setContent {
            CompositionLocalProvider(LocalPlayerFactory provides players.factory) {
                playback = rememberAudioPlayback(advance = true)
                Column {
                    AudioRow(one, 65_000, selected, playback, onToggle = onToggle, onHold = onHold)
                    AudioRow(song, null, false, playback, onToggle = {}, onHold = {})
                    AudioMiniPlayer(playback)
                }
            }
        }
        compose.waitForIdle()
        return playback
    }

    @Test
    fun `a tap on the row selects it and plays nothing, and the play button plays the file and shows the mini-player`() {
        var toggles = 0
        val playback = list(onToggle = { toggles++ })
        compose.onNodeWithContentDescription(STOP).assertDoesNotExist()

        compose.onNodeWithText("one.mp3").performClick()
        assertEquals(1, toggles)
        assertTrue(players.made.isEmpty())

        compose.onNodeWithContentDescription("Play one.mp3, 01:05").performClick()
        compose.waitForIdle()
        assertEquals(1, toggles)
        assertEquals(one.path, playback.loaded)
        assertTrue(players.made.single().playing)
        compose.onNodeWithContentDescription("Pause one.mp3").assertIsDisplayed()
        compose.onNodeWithContentDescription(STOP).assertIsDisplayed()

        compose.onNodeWithContentDescription("Pause one.mp3").performClick()
        compose.waitForIdle()
        assertFalse(players.made.single().playing)
    }

    @Test
    fun `the row is a checkbox with open full size as a custom action, and the play button is a stop of its own`() {
        var holds = 0
        list(selected = true, onHold = { holds++ })

        val row = compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox) and hasText("one.mp3")).fetchSemanticsNode()
        val said = row.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        assertTrue("the play button is not merged into the row", said.none { it.startsWith("Play") })
        val open = row.config[SemanticsActions.CustomActions].single()
        assertEquals("Open full size", open.label)
        open.action()
        assertEquals(1, holds)

        compose.onNodeWithContentDescription("Play one.mp3, 01:05").assertIsDisplayed()
        compose.onNodeWithContentDescription("Play song.wma").assertIsDisplayed()
    }

    @Test
    fun `the mini-player cycles the speed and stops`() {
        val playback = list()
        compose.onNodeWithContentDescription("Play one.mp3, 01:05").performClick()
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Speed 1x").performClick()
        compose.waitForIdle()
        assertEquals(1.5f, players.made.single().playbackSpeed)
        compose.onNodeWithContentDescription("Speed 1.5x").assertIsDisplayed()

        compose.onNodeWithContentDescription(STOP).performClick()
        compose.waitForIdle()
        assertNull(playback.current)
        compose.onNodeWithContentDescription(STOP).assertDoesNotExist()
    }

    @Test
    fun `a file the player cannot play shows can't play with open with in the mini-player`() {
        list()
        compose.onNodeWithContentDescription("Play song.wma").performClick()
        compose.waitForIdle()

        compose.onNodeWithText(CANT_PLAY).assertIsDisplayed()
        compose.onNodeWithText("Open with").assertIsDisplayed()
        assertTrue(players.made.isEmpty())
    }

    @Test
    fun `headphones coming out and the app leaving the screen pause, and leaving the screen releases the player`() {
        var shown by mutableStateOf(true)
        lateinit var playback: AudioPlayback
        compose.setContent {
            CompositionLocalProvider(LocalPlayerFactory provides players.factory) {
                if (shown) playback = rememberAudioPlayback(advance = true) else Text("gone")
            }
        }
        compose.runOnUiThread { playback.play(one.path) }
        compose.waitForIdle()
        val player = players.made.single()

        compose.activity.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        compose.waitForIdle()
        assertFalse(player.playing)
        assertEquals(one.path, playback.loaded)

        compose.runOnUiThread { playback.toggle(one.path) }
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.waitForIdle()
        assertFalse(player.playing)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)

        shown = false
        compose.waitForIdle()
        assertTrue(player.released)
    }

    private fun fullSize(files: List<FileView>, start: String, onClose: () -> Unit = {}) {
        compose.setContent {
            CompositionLocalProvider(LocalPlayerFactory provides players.factory) {
                AudioFullSize(files, start, emptySet(), onToggle = {}, onClose = onClose, durationMs = { if (it == one.path) 65_000 else null }) { Text("action ${it.original.path.substringAfterLast('/')}") }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `the full size view plays nothing until a tap, keeps the speed across a swipe, and the swipe stops the file`() {
        fullSize(listOf(FileView(one.path, one, FileKind.OTHER), FileView(two.path, two, FileKind.OTHER)), one.path)
        assertTrue(players.made.isEmpty())
        compose.onNodeWithText("action one.mp3").assertIsDisplayed()
        compose.onNodeWithText("00:00 / 01:05").assertIsDisplayed()

        compose.onNodeWithContentDescription("Play audio").performClick()
        compose.waitForIdle()
        val player = players.made.single()
        assertEquals(listOf(one.path), player.paths)
        assertTrue(player.playing)
        compose.onNodeWithContentDescription("Speed 1x").performClick()
        compose.onNodeWithContentDescription("Speed 1.5x").performClick()
        compose.waitForIdle()

        compose.onNodeWithTag("fullSize").performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertEquals(emptyList<String>(), player.paths)
        assertFalse(player.playing)
        compose.onNodeWithText("action two.opus").assertIsDisplayed()

        compose.onNodeWithContentDescription("Speed 2x").assertIsDisplayed()
        compose.onNodeWithContentDescription("Play audio").performClick()
        compose.waitForIdle()
        assertEquals(listOf(two.path), player.paths)
        assertEquals(2f, player.playbackSpeed)
        assertFalse(player.repeating)
    }

    @Test
    fun `closing the full size view releases its player`() {
        var open by mutableStateOf(true)
        compose.setContent {
            CompositionLocalProvider(LocalPlayerFactory provides players.factory) {
                if (open) AudioFullSize(listOf(FileView(one.path, one, FileKind.OTHER)), one.path, emptySet(), onToggle = {}, onClose = { open = false }) {}
            }
        }
        compose.onNodeWithContentDescription("Play audio").performClick()
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Close").performClick()
        compose.waitForIdle()

        assertTrue(players.made.single().released)
    }

    @Test
    fun `a row shows the duration beside the size when it is known, and the size alone when not`() {
        list()

        compose.onNodeWithText("01:05 · 3.0 MB").assertIsDisplayed()
        compose.onNodeWithText("1.0 MB").assertIsDisplayed()
    }

    @Test
    fun `an audio shorter than a second reads one second, never 00 00`() {
        assertEquals("00:01", audioLength(700))
        assertEquals("01:05", audioLength(65_000))
    }

    @Test
    fun `the full size view shows the duration beside the size and the date when it is known`() {
        fullSize(listOf(FileView(one.path, one, FileKind.OTHER), FileView(two.path, two, FileKind.OTHER)), one.path)

        compose.onNodeWithText("01:05 · 3.0 MB · ", substring = true).assertIsDisplayed()
    }

    @Test
    fun `a format the player cannot play says can't play in the full size view, with the screen's actions`() {
        fullSize(listOf(FileView(song.path, song, FileKind.OTHER)), song.path)

        compose.onNodeWithText(CANT_PLAY).assertIsDisplayed()
        compose.onNodeWithText("action song.wma").assertIsDisplayed()
        compose.onNodeWithContentDescription("Play audio").assertDoesNotExist()
    }

    @Test
    fun `the full size view shows the spectrum while the file plays and the icon while it is paused or can't play`() {
        fullSize(listOf(FileView(one.path, one, FileKind.OTHER)), one.path)
        compose.onNodeWithTag(ICON, useUnmergedTree = true).assertExists()
        compose.onNodeWithTag(SPECTRUM, useUnmergedTree = true).assertDoesNotExist()

        compose.onNodeWithContentDescription("Play audio").performClick()
        compose.waitForIdle()
        assertTrue(players.sinks.single() != null)
        compose.onNodeWithTag(SPECTRUM, useUnmergedTree = true).assertExists()
        compose.onNodeWithTag(ICON, useUnmergedTree = true).assertDoesNotExist()

        compose.onNodeWithContentDescription("Pause audio").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(ICON, useUnmergedTree = true).assertExists()
        compose.onNodeWithTag(SPECTRUM, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `a file that can't play shows the icon`() {
        fullSize(listOf(FileView(song.path, song, FileKind.OTHER)), song.path)

        compose.onNodeWithTag(ICON, useUnmergedTree = true).assertExists()
        compose.onNodeWithTag(SPECTRUM, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `the spectrum plays the sound it is given and says nothing to TalkBack`() {
        val spectrum = AudioSpectrum()
        spectrum.flush(44_100, 1, C.ENCODING_PCM_16BIT)
        val tone = ByteBuffer.allocate(SPECTRUM_SAMPLES * 2).order(ByteOrder.nativeOrder())
        repeat(SPECTRUM_SAMPLES) { tone.putShort((sin(2 * PI * 1_000 * it / 44_100) * 16_000).toInt().toShort()) }
        tone.flip()
        spectrum.handleBuffer(tone)
        compose.setContent { AudioPicture(playing = true, spectrum, speed = 1f) }
        compose.waitForIdle()

        compose.onNodeWithTag(SPECTRUM, useUnmergedTree = true).assertExists().assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription))
        assertNull(spectrum.next()) // the screen took the window
    }

    @Test
    fun `with animations removed the full size view plays without a spectrum and shows the icon`() {
        Settings.Global.putFloat(compose.activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        fullSize(listOf(FileView(one.path, one, FileKind.OTHER)), one.path)

        compose.onNodeWithContentDescription("Play audio").performClick()
        compose.waitForIdle()

        assertTrue(players.made.single().playing)
        assertNull(players.sinks.single()) // no tee, so no FFT runs
        compose.onNodeWithTag(ICON, useUnmergedTree = true).assertExists()
        compose.onNodeWithTag(SPECTRUM, useUnmergedTree = true).assertDoesNotExist()
    }

    private companion object {
        const val ICON = "audioIcon"
        const val SPECTRUM = "audioSpectrum"
        const val STOP = "Stop playing"
        const val CANT_PLAY = "Can't play this audio file."
    }
}

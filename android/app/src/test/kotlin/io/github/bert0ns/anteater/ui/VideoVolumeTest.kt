package io.github.bert0ns.anteater.ui

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36]) // Compose tests reach InputManager.getInstance, which SDK 37 removed
class VideoVolumeTest {
    @get:Rule
    val compose = createComposeRule()

    private val file = File("/sdcard/Movies/clip.mp4")
    private val players = Players()
    private lateinit var playback: VideoPlayback

    private fun show() {
        compose.setContent {
            CompositionLocalProvider(LocalPlayerFactory provides players.factory, LocalPageSettled provides true) {
                playback = rememberVideoPlayback()
                VideoPage(file, "Test.fullSize", playback, unreadable = false, onClose = {})
            }
        }
        compose.waitForIdle()
    }

    private fun volume(from: Int, to: Int, stream: Int = AudioManager.STREAM_MUSIC) {
        ApplicationProvider.getApplicationContext<Context>().sendBroadcast(
            Intent(VOLUME_CHANGED).putExtra(EXTRA_VOLUME_STREAM, stream).putExtra(EXTRA_PREVIOUS_VOLUME, from).putExtra(EXTRA_VOLUME, to),
        )
        compose.waitForIdle()
    }

    @Test
    fun `turning the media volume up or down unmutes a playing video, with its audio focus`() {
        show()

        volume(5, 6)

        assertFalse(playback.muted)
        assertFalse(players.made.single().muted)
        assertTrue(players.made.single().focus)

        compose.runOnIdle { playback.toggleMute() }
        volume(6, 5)

        assertFalse(playback.muted)
    }

    @Test
    fun `another stream, no change and a volume turned down to nothing leave the video muted`() {
        show()

        volume(5, 6, AudioManager.STREAM_RING)
        volume(5, 5)
        volume(1, 0)

        assertTrue(playback.muted)
    }

    @Test
    fun `a paused video stays muted`() {
        show()
        compose.runOnIdle { playback.toggle(file) }

        volume(5, 6)

        assertTrue(playback.muted)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `the volume up key unmutes a playing video even when the volume cannot go higher`() {
        show()

        compose.onNode(isFocused()).performKeyInput { pressKey(Key.VolumeUp) }

        compose.runOnIdle { assertFalse(playback.muted) }
    }
}

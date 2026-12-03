package io.github.bert0ns.anteater.ui

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Looper
import android.view.InputEvent
import android.view.KeyEvent
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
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
    private lateinit var view: View
    private val audio = ApplicationProvider.getApplicationContext<Context>().getSystemService(AudioManager::class.java)

    private fun show() {
        compose.setContent {
            CompositionLocalProvider(LocalPlayerFactory provides players.factory) {
                playback = rememberVideoPlayback()
                val page: @Composable (Int) -> Unit = {
                    view = LocalView.current
                    VideoPage(file, "Test.fullSize", playback, unreadable = false, onClose = {})
                }
                FullSizeViewer(listOf(file.path), file.path, onClose = {}, image = page, shareable = false) {}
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

    @Test
    fun `at the highest volume the volume up key unmutes a playing video, with nothing focused`() {
        show()
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC), 0)

        pressVolumeUp()

        assertFalse(playback.muted)
    }

    @Test
    fun `below the highest volume the key alone leaves the video muted, as the broadcast tells of the change`() {
        show()
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, 1, 0)

        pressVolumeUp()

        assertTrue(playback.muted)
    }

    /**
     * Sends the key down the full size view's own window as Android does, through its `ViewRootImpl`, which has no public way
     * in. Robolectric gives a dialog's window no focus, and without it the key would be dropped.
     */
    private fun pressVolumeUp() {
        compose.runOnIdle { root().call("windowFocusChanged", Boolean::class.javaPrimitiveType!!, true) }
        shadowOf(Looper.getMainLooper()).idle()
        compose.runOnIdle { root().call("dispatchInputEvent", InputEvent::class.java, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP)) }
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
    }

    private fun root(): Any = View::class.java.getMethod("getViewRootImpl").invoke(view)!!

    private fun Any.call(name: String, type: Class<*>, argument: Any) {
        javaClass.getMethod(name, type).invoke(this, argument)
    }
}

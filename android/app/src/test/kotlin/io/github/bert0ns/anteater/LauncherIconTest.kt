package io.github.bert0ns.anteater

import android.content.Context
import android.graphics.drawable.AdaptiveIconDrawable
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LauncherIconTest {
    @Test
    fun `launcher icon inflates with foreground, background and monochrome layers`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val icon = context.getDrawable(R.mipmap.ic_launcher) as AdaptiveIconDrawable
        assertNotNull(icon.foreground)
        assertNotNull(icon.background)
        assertNotNull(icon.monochrome)
    }

    @Test
    @Config(sdk = [30])
    fun `launcher icon inflates on the oldest supported Android, which has no monochrome layer`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val icon = context.getDrawable(R.mipmap.ic_launcher) as AdaptiveIconDrawable
        assertNotNull(icon.foreground)
        assertNotNull(icon.background)
    }

    @Test
    fun `the notification icon inflates`() {
        assertNotNull(ApplicationProvider.getApplicationContext<Context>().getDrawable(R.drawable.ic_notification))
    }

    @Test
    fun `the in-app mark inflates as trimmed artwork`() {
        val mark = ApplicationProvider.getApplicationContext<Context>().getDrawable(R.drawable.ic_app_mark)
        assertNotNull(mark)
        assertEquals(233, mark!!.intrinsicWidth)
        assertEquals(223, mark.intrinsicHeight)
    }
}

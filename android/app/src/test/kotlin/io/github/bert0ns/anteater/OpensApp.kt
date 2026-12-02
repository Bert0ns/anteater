package io.github.bert0ns.anteater

import android.app.PendingIntent
import android.content.Intent
import io.github.bert0ns.anteater.ui.Destination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.robolectric.Shadows.shadowOf

/** [tap] starts the app's activity on [destination], reusing the one already open. */
fun assertOpensApp(destination: Destination, tap: PendingIntent?) {
    val pending = shadowOf(checkNotNull(tap))
    assertTrue(pending.isActivityIntent)
    assertTrue(pending.flags and PendingIntent.FLAG_IMMUTABLE != 0)
    val intent = pending.savedIntent
    assertEquals(MainActivity::class.java.name, intent.component?.className)
    assertEquals(destination.name, intent.getStringExtra(MainActivity.EXTRA_DESTINATION))
    val reuse = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
    assertEquals(reuse, intent.flags and reuse)
}

package io.github.bert0ns.anteater.ui

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/** Short duration (ms) for tile marks, selection rings, and toggle transitions. */
internal const val SHORT_MOTION_MS = 120

/** Lightweight duration (ms) for destination and screen transitions. */
internal const val SCREEN_MOTION_MS = 150

/** True when the user has disabled animations in system accessibility settings. */
fun isReducedMotion(context: Context): Boolean = try {
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
} catch (_: SecurityException) {
    false
}

/** Whether the system has animations disabled. Read once per context. */
@Composable
fun isReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) { isReducedMotion(context) }
}

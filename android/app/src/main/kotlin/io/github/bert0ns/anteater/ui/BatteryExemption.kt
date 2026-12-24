package io.github.bert0ns.anteater.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect

private fun isBatteryExempt(context: Context) = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

/**
 * Whether the user let the app out of battery optimization. Only then does a job that starts with the app closed get its
 * foreground service, without which the system can stop it (docs/design.md §9). Read again when the user comes back from
 * the system's dialog or settings.
 */
@Composable
internal fun batteryExempt(): Boolean {
    val context = LocalContext.current
    var exempt by remember { mutableStateOf(isBatteryExempt(context)) }
    LifecycleResumeEffect(context) {
        exempt = isBatteryExempt(context)
        onPauseOrDispose {}
    }
    return exempt
}

/** Opens the system's dialog that asks the user for the exemption. Lint warns of Google Play's rules, and the app is not on it (docs/design.md D7). */
@SuppressLint("BatteryLife")
internal fun askBatteryExemption(context: Context) {
    try {
        context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.fromParts("package", context.packageName, null)))
    } catch (e: ActivityNotFoundException) {
        Log.w("Anteater", "The phone has no dialog for the battery exemption", e)
    }
}

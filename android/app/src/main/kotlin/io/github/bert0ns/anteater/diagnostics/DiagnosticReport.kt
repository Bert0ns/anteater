// The text of the diagnostic report the user shares by hand (docs/design.md §8).
package io.github.bert0ns.anteater.diagnostics

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.pipeline.ScanReport
import io.github.bert0ns.anteater.review.CategorySummary
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val MAX_EXITS = 10

/** The app's version name and code, such as "5.0.1 (50001)". */
fun appVersion(context: Context): String = context.packageManager.getPackageInfo(context.packageName, 0).let { "${it.versionName} (${it.longVersionCode})" }

/** The last times Android ended the app's process, newest first, with the reason. */
fun processExits(context: Context): List<ApplicationExitInfo> = context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, MAX_EXITS)

/**
 * The report, in English on every phone since the developer reads it. It is an allowlist: each line is a number, a date or
 * a name from the code. The free text of [exits] (`description` and the trace) and the file names in [scan] are left out.
 * Dates are in UTC, as the phone's time zone says where it is.
 */
fun diagnosticReport(
    version: String,
    counts: Map<MediaType, List<CategorySummary>>,
    scan: ScanReport?,
    exits: List<ApplicationExitInfo>,
    crashes: List<Crash>,
    now: Long = System.currentTimeMillis(),
): String = buildString {
    appendLine("Anteater diagnostic report")
    appendLine("Created: ${utc(now)}")
    appendLine("App: $version")
    appendLine("Phone: ${Build.MANUFACTURER} ${Build.MODEL}")
    appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")

    appendLine("\nLast scan")
    if (scan == null) {
        appendLine("none")
    } else {
        appendLine("finished: ${utc(scan.finishedAt)}")
        appendLine("scanned: ${listOfNotNull("photos".takeIf { scan.images }, "videos".takeIf { scan.videos }).joinToString(" and ")}")
        scan.durationMs?.let { appendLine("total: ${seconds(it)}") }
        scan.phaseMs.forEach { (phase, ms) -> appendLine("$phase: ${seconds(ms)}") }
    }

    appendLine("\nSuggestions per category")
    for ((type, categories) in counts) {
        for (summary in categories) appendLine("${type.value} ${summary.category.value}: ${summary.count}")
    }

    appendLine("\nLast process exits")
    if (exits.isEmpty()) appendLine("none")
    for (exit in exits) appendLine("${utc(exit.timestamp)}: ${reasonName(exit.reason)}, status ${exit.status}, importance ${exit.importance}, ${exit.pss / 1024} MB")

    appendLine("\nLast crashes")
    if (crashes.isEmpty()) appendLine("none")
    append(crashes.joinToString("\n\n") { "${utc(it.at)}, app ${it.version}\n${it.trace}" })
}.trimEnd()

private val UTC = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'", Locale.ROOT).withZone(ZoneOffset.UTC)

private fun utc(millis: Long) = UTC.format(Instant.ofEpochMilli(millis))

private fun seconds(ms: Long) = String.format(Locale.ROOT, "%.1f s", ms / 1000.0)

private fun reasonName(reason: Int) = when (reason) {
    ApplicationExitInfo.REASON_ANR -> "not responding (ANR)"
    ApplicationExitInfo.REASON_CRASH -> "crash"
    ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"
    ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "dependency died"
    ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "excessive resource usage"
    ApplicationExitInfo.REASON_EXIT_SELF -> "exited by itself"
    ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "initialization failure"
    ApplicationExitInfo.REASON_LOW_MEMORY -> "low memory"
    ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "permission change"
    ApplicationExitInfo.REASON_SIGNALED -> "signal"
    ApplicationExitInfo.REASON_USER_REQUESTED -> "user requested"
    ApplicationExitInfo.REASON_USER_STOPPED -> "user stopped"
    else -> "reason $reason"
}

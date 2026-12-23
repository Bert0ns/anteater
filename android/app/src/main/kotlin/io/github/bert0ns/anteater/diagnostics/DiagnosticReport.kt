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

/** The last times Android ended the app's process, newest first, with the reason. Null when it cannot say, so the rest of the report still opens. */
fun processExits(context: Context): List<ApplicationExitInfo>? = runCatching { context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, MAX_EXITS) }.getOrNull()

/**
 * The report, in English on every phone since the developer reads it. It is an allowlist: each line is a number, a date or
 * a name from the code. The free text of [exits] (`description` and the trace) and the file names in [scan] are left out.
 * [lastScanFailed] is about the last attempt, which [scan], the last scan that finished, can be older than.
 * Dates are in UTC, as the phone's time zone says where it is.
 */
fun diagnosticReport(
    counts: Map<MediaType, List<CategorySummary>>,
    scan: ScanReport?,
    lastScanFailed: Boolean,
    exits: List<ApplicationExitInfo>?,
    crashes: List<Crash>,
    now: Long = System.currentTimeMillis(),
): String = buildString {
    appendLine("Anteater diagnostic report")
    appendLine("Created: ${utc(now)}")
    appendLine("App: $APP_VERSION")
    appendLine("Phone: ${Build.MANUFACTURER} ${Build.MODEL}")
    appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")

    appendLine("\nLast scan")
    appendLine("last attempt failed: ${if (lastScanFailed) "yes" else "no"}")
    if (scan == null) {
        appendLine("finished: none")
    } else {
        appendLine("finished: ${utc(scan.finishedAt)}")
        appendLine("scanned: ${listOfNotNull("photos".takeIf { scan.images }, "videos".takeIf { scan.videos }).joinToString(" and ")}")
        appendLine("unreadable files: ${scan.unreadable}")
        scan.failures.forEach { (step, count) -> appendLine("failures in $step: $count") }
        scan.durationMs?.let { appendLine("total: ${seconds(it)}") }
        scan.phaseMs.forEach { (phase, ms) -> appendLine("$phase: ${seconds(ms)}") }
    }

    appendLine("\nSuggestions per category")
    for ((type, categories) in counts) {
        for (summary in categories) appendLine("${type.value} ${summary.category.value}: ${summary.count}")
    }

    appendLine("\nLast process exits")
    if (exits == null) appendLine("not available")
    if (exits?.isEmpty() == true) appendLine("none")
    for (exit in exits.orEmpty()) appendLine("${utc(exit.timestamp)}: ${reasonName(exit.reason)}, status ${exit.status}, importance ${exit.importance}, ${exit.pss / 1024} MB")

    val (jobs, closing) = crashes.partition { it.failedJob }
    for ((title, entries) in listOf("Last crashes, which closed the app" to closing, "Last failed background jobs, which left the app open" to jobs)) {
        appendLine("\n$title")
        appendLine(entries.joinToString("\n\n") { "${utc(it.at)}, app ${it.version}\n${it.trace}" }.ifEmpty { "none" })
    }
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
    ApplicationExitInfo.REASON_FREEZER -> "frozen in the background"
    ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "initialization failure"
    ApplicationExitInfo.REASON_LOW_MEMORY -> "low memory"
    ApplicationExitInfo.REASON_OTHER -> "other"
    ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE -> "package state change"
    ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "package updated"
    ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "permission change"
    ApplicationExitInfo.REASON_SIGNALED -> "signal"
    ApplicationExitInfo.REASON_USER_REQUESTED -> "user requested"
    ApplicationExitInfo.REASON_USER_STOPPED -> "user stopped"
    else -> "reason $reason"
}

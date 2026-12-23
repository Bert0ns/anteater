// The crashes the diagnostic report shows (docs/design.md §8). Android keeps no class or stack of a Java crash for the app to
// read: ApplicationExitInfo has only the reason, and its trace is for ANRs and native crashes.
package io.github.bert0ns.anteater.diagnostics

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.bert0ns.anteater.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.CancellationException

/** The app's version name and code, such as "5.0.1 (50001)". */
internal const val APP_VERSION = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"

/**
 * A crash at [at] in the app's [version], with the [trace] that [cleanTrace] made of it. With [failedJob] it is the failure
 * of a background job, such as a scan, which leaves the app open.
 */
data class Crash(val at: Long, val version: String, val trace: String, val failedJob: Boolean = false)

/** The last [MAX_CRASHES] crashes and as many failed jobs, newest first, in preferences of their own. */
class Crashes(private val preferences: SharedPreferences) {
    fun recent(): List<Crash> = runCatching {
        val json = JSONArray(preferences.getString(KEY, null) ?: "[]")
        List(json.length()) { json.getJSONObject(it) }.map { Crash(it.getLong("at"), it.getString("version"), it.getString("trace"), it.getBoolean("failed_job")) }
    }.getOrDefault(emptyList())

    /** Keeps the failure [error] of a background job. A job that was cancelled did not fail, and a failure to store is not one more. */
    fun addFailedJob(error: Throwable) {
        if (error !is CancellationException) runCatching { add(error, failedJob = true) }
    }

    fun add(error: Throwable, version: String = APP_VERSION, at: Long = System.currentTimeMillis(), failedJob: Boolean = false): Unit = synchronized(lock) {
        // Three of each, so a scan that fails every night does not push out a crash.
        val (jobs, crashes) = (listOf(Crash(at, version, cleanTrace(error), failedJob)) + recent()).partition { it.failedJob }
        val json = JSONArray()
        for (crash in (jobs.take(MAX_CRASHES) + crashes.take(MAX_CRASHES)).sortedByDescending { it.at }) {
            json.put(JSONObject().put("at", crash.at).put("version", crash.version).put("trace", crash.trace).put("failed_job", crash.failedJob))
        }
        // Committed: the process dies right after.
        preferences.edit(commit = true) { putString(KEY, json.toString()) }
    }

    companion object {
        const val MAX_CRASHES = 3
        private const val KEY = "crashes"
        private val lock = Any()

        fun forDevice(context: Context) = Crashes(context.getSharedPreferences("crashes", Context.MODE_PRIVATE))
    }
}

/** Calls [record] with each uncaught exception, then always hands it to [previous], which shows Android's dialog and ends the process. */
class CrashHandler(private val previous: Thread.UncaughtExceptionHandler?, private val record: (Throwable) -> Unit) : Thread.UncaughtExceptionHandler {
    override fun uncaughtException(thread: Thread, error: Throwable) {
        try {
            record(error)
        } catch (_: Throwable) {
            // Out of memory or a full disk: the crash goes on without a record.
        } finally {
            previous?.uncaughtException(thread, error)
        }
    }

    companion object {
        fun install(record: (Throwable) -> Unit) {
            val current = Thread.getDefaultUncaughtExceptionHandler()
            // One is enough: the unit tests make many applications in one process.
            Thread.setDefaultUncaughtExceptionHandler(CrashHandler(if (current is CrashHandler) current.previous else current, record))
        }
    }
}

private const val MAX_THROWABLES = 6
private const val MAX_FRAMES = 20

/**
 * [error] with its causes and suppressed exceptions, as class names and stack frames only. Those come from the code, while a
 * message can hold a path, a URI or a file name, so no message is read at all. The frames keep the form `retrace` reads.
 */
internal fun cleanTrace(error: Throwable): String {
    val lines = mutableListOf<String>()
    val seen = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())

    fun add(label: String, throwable: Throwable) {
        if (seen.size == MAX_THROWABLES || !seen.add(throwable)) return
        lines += label + throwable.javaClass.name
        val frames = throwable.stackTrace
        frames.take(MAX_FRAMES).mapTo(lines) { "    at ${it.className}.${it.methodName}(${if (it.isNativeMethod) "Native Method" else "SourceFile:${it.lineNumber}"})" }
        if (frames.size > MAX_FRAMES) lines += "    ... ${frames.size - MAX_FRAMES} more"
        throwable.cause?.let { add("Caused by: ", it) }
        throwable.suppressed.forEach { add("Suppressed: ", it) }
    }
    add("", error)
    return lines.joinToString("\n")
}

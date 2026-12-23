package io.github.bert0ns.anteater.diagnostics

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.bert0ns.anteater.AnteaterApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.CancellationException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CrashesTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val crashes = Crashes.forDevice(context)

    @Test
    fun `a crash keeps its classes and frames and none of its messages`() {
        val error = IllegalStateException("content://media/external/images/media/42", FileNotFoundException("/storage/emulated/0/DCIM/Holiday/IMG_1.jpg (No such file)"))
        error.addSuppressed(IOException("Holiday/IMG_2.jpg", SecurityException("content://media/43")))
        error.stackTrace = arrayOf(StackTraceElement("a.b.Scan", "read", "Scan.kt", 12), StackTraceElement("a.b.Native", "run", null, -2))
        error.cause!!.stackTrace = arrayOf(StackTraceElement("a.b.Open", "open", null, 7))
        error.suppressed[0].stackTrace = emptyArray()
        error.suppressed[0].cause!!.stackTrace = emptyArray()

        crashes.add(error, "5.0.1 (50001)", at = 5)

        val trace = """
            java.lang.IllegalStateException
                at a.b.Scan.read(SourceFile:12)
                at a.b.Native.run(Native Method)
            Caused by: java.io.FileNotFoundException
                at a.b.Open.open(SourceFile:7)
            Suppressed: java.io.IOException
            Caused by: java.lang.SecurityException
        """.trimIndent()
        assertEquals(listOf(Crash(5, "5.0.1 (50001)", trace)), Crashes.forDevice(context).recent())
        // What is on the phone too, not only what the report shows.
        val stored = context.getSharedPreferences("crashes", Context.MODE_PRIVATE).all.toString()
        for (secret in listOf("content:", "storage", "Holiday", "IMG_", "No such file")) assertFalse(secret, secret in stored)
    }

    @Test
    fun `only the last three crashes stay, newest first`() {
        for (at in 1L..5L) crashes.add(IOException(), "1", at)

        assertEquals(listOf(5L, 4L, 3L), crashes.recent().map { it.at })
    }

    @Test
    fun `a deep stack and a loop of causes stay small`() {
        val error = IOException()
        error.stackTrace = Array(1_000) { StackTraceElement("a.b.C", "loop", null, it) }
        error.initCause(IllegalStateException(error))
        repeat(50) { error.addSuppressed(IOException()) }

        val lines = cleanTrace(error).lines()

        assertTrue("${lines.size} lines", lines.size <= 6 * 22)
        assertTrue("    ... 980 more" in lines)
    }

    @Test
    fun `the previous handler gets every crash, also when storing it fails`() {
        val seen = mutableListOf<Throwable>()
        val previous = Thread.UncaughtExceptionHandler { _, error -> seen += error }
        val recorded = mutableListOf<Throwable>()
        val first = IOException()
        val second = IOException()

        CrashHandler(previous) { recorded += it }.uncaughtException(Thread.currentThread(), first)
        CrashHandler(previous) { throw OutOfMemoryError() }.uncaughtException(Thread.currentThread(), second)

        assertEquals(listOf<Throwable>(first), recorded)
        assertEquals(listOf<Throwable>(first, second), seen)
    }

    @Test
    fun `installing again replaces the handler and keeps the one that was there before`() {
        val installed = Thread.getDefaultUncaughtExceptionHandler()
        assertTrue(installed is CrashHandler) // the app's own
        val passed = mutableListOf<Throwable>()
        val first = mutableListOf<Throwable>()
        val error = IOException("x")
        try {
            Thread.setDefaultUncaughtExceptionHandler { _, e -> passed += e }
            CrashHandler.install { first += it }
            CrashHandler.install { crashes.add(it) }
            Thread.getDefaultUncaughtExceptionHandler()!!.uncaughtException(Thread.currentThread(), error)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(installed)
        }

        assertEquals(emptyList<Throwable>(), first)
        assertEquals(listOf<Throwable>(error), passed)
        assertEquals("java.io.IOException", crashes.recent().single().trace.lines().first())
    }

    @Test
    fun `failed jobs do not push out a crash, and a cancelled one is not kept`() {
        crashes.add(IOException(), "1", at = 1)
        repeat(5) { crashes.addFailedJob(OutOfMemoryError("/sdcard/a.jpg")) }
        crashes.addFailedJob(CancellationException("stopped"))

        assertEquals(listOf(true, true, true, false), crashes.recent().map { it.failedJob })
        assertEquals("java.lang.OutOfMemoryError", crashes.recent().first().trace.lines().first())
    }

    @Test
    fun `damaged stored crashes read as none, and the next one is stored`() {
        val preferences = context.getSharedPreferences("crashes", Context.MODE_PRIVATE)
        for (damaged in listOf("[{\"at\":1", "{}", "[{\"at\":1}]", "[3]")) {
            preferences.edit().putString("crashes", damaged).commit()
            assertEquals(damaged, emptyList<Crash>(), crashes.recent())
            crashes.add(IOException(), "1", at = 9)
            assertEquals(damaged, listOf(9L), crashes.recent().map { it.at })
        }
    }

    @Test
    fun `what a worker throws is kept as a failed job`() {
        val app = context as AnteaterApp
        WorkManagerTestInitHelper.initializeTestWorkManager(app, app.workManagerConfiguration)

        val request = OneTimeWorkRequestBuilder<BrokenWorker>().build()
        WorkManager.getInstance(app).enqueue(request).result.get()
        val deadline = System.nanoTime() + 10_000_000_000
        while (crashes.recent().isEmpty() && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }

        val job = crashes.recent().single()
        assertTrue(job.failedJob)
        assertEquals("java.lang.OutOfMemoryError", job.trace.lines().first())
    }
}

class BrokenWorker(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
    override fun doWork(): Result = throw OutOfMemoryError("/storage/emulated/0/IMG_1.jpg")
}

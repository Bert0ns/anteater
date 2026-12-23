package io.github.bert0ns.anteater.diagnostics

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.FileNotFoundException
import java.io.IOException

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
    fun `the app installs the handler, which stores the crash`() {
        val installed = Thread.getDefaultUncaughtExceptionHandler()
        assertTrue(installed is CrashHandler)
        // Installing again replaces it and keeps the handler that was there before.
        val previous = Thread.UncaughtExceptionHandler { _, _ -> }
        try {
            Thread.setDefaultUncaughtExceptionHandler(previous)
            CrashHandler.install { }
            CrashHandler.install { crashes.add(it, "1") }
            Thread.getDefaultUncaughtExceptionHandler()!!.uncaughtException(Thread.currentThread(), IOException("x"))
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(installed)
        }
        assertEquals("java.io.IOException", crashes.recent().single().trace.lines().first())
    }
}

package io.github.bert0ns.anteater.diagnostics

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.pipeline.FailedFile
import io.github.bert0ns.anteater.pipeline.ScanReport
import io.github.bert0ns.anteater.review.CategorySummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowActivityManager.ApplicationExitInfoBuilder
import org.robolectric.shadows.ShadowBuild
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DiagnosticReportTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun at(time: String) = Instant.parse(time).toEpochMilli()

    @Test
    fun `the report has the versions, the scan, the counts, the exits and the crashes, and no free text`() {
        ShadowBuild.setManufacturer("samsung")
        ShadowBuild.setModel("SM-F966B")
        val exit = ApplicationExitInfoBuilder.newBuilder()
            .setTimestamp(at("2026-12-22T21:14:09Z"))
            .setReason(ApplicationExitInfo.REASON_CRASH_NATIVE)
            .setStatus(11)
            .setImportance(125)
            .setPss(319_488)
            .setDescription("could not open /storage/emulated/0/DCIM/Holiday/IMG_1.jpg")
            .build()
        shadowOf(context.getSystemService(ActivityManager::class.java)).addApplicationExitInfo(exit)
        val scan = ScanReport(
            finishedAt = at("2026-12-23T02:41:00Z"),
            unreadable = 1,
            failures = mapOf("metadata" to 1),
            files = listOf(FailedFile("metadata", "IMG_2.jpg")),
            unreadableFiles = listOf("IMG_3.jpg"),
            durationMs = 95_300,
            phaseMs = linkedMapOf("walk" to 4_120L, "embeddings" to 80_000L),
        )
        val counts = mapOf(MediaType.IMAGE to listOf(CategorySummary(Category.BLURRY, 31)), MediaType.VIDEO to listOf(CategorySummary(Category.TAKES, 4)))
        val job = Crash(at("2026-12-21T03:00:00Z"), "5.0.1 (50001)", "java.lang.OutOfMemoryError", failedJob = true)
        val crash = Crash(at("2026-12-20T08:00:00Z"), "5.0.0 (50000)", "java.io.IOException\n    at a.b.C.d(SourceFile:3)")

        val report = diagnosticReport(counts, scan, lastScanFailed = true, processExits(context), listOf(job, crash), now = at("2026-12-23T10:15:59Z"))

        assertEquals(
            """
            Anteater diagnostic report
            Created: 2026-12-23 10:15 UTC
            App: $APP_VERSION
            Phone: samsung SM-F966B
            Android: ${Build.VERSION.RELEASE} (API 36)

            Last scan
            last attempt failed: yes
            finished: 2026-12-23 02:41 UTC
            scanned: photos
            unreadable files: 1
            failures in metadata: 1
            total: 95.3 s
            walk: 4.1 s
            embeddings: 80.0 s

            Suggestions per category
            image blurry: 31
            video takes: 4

            Last process exits
            2026-12-22 21:14 UTC: native crash, status 11, importance 125, 312 MB

            Last crashes, which closed the app
            2026-12-20 08:00 UTC, app 5.0.0 (50000)
            java.io.IOException
                at a.b.C.d(SourceFile:3)

            Last failed background jobs, which left the app open
            2026-12-21 03:00 UTC, app 5.0.1 (50001)
            java.lang.OutOfMemoryError
            """.trimIndent(),
            report,
        )
        assertFalse("IMG_" in report)
    }

    @Test
    fun `a new install has a report too`() {
        val report = diagnosticReport(emptyMap(), null, false, emptyList(), emptyList())

        assertEquals(3, report.lines().count { it == "none" })
    }

    @Test
    fun `the report opens when Android cannot give the exits`() {
        val broken = object : ContextWrapper(context) {
            override fun getSystemService(name: String): Any? = null
        }

        assertNull(processExits(broken))
        assertTrue("Last process exits\nnot available\n" in diagnosticReport(emptyMap(), null, false, processExits(broken), emptyList()))
    }
}

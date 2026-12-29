package io.github.bert0ns.anteater.ui

import android.content.Context
import android.os.Looper
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.App
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LicensesScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val app = ApplicationProvider.getApplicationContext<AnteaterApp>()

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    @Test
    fun `bundled licenses include all models, ppocr resource license, and key runtime libraries`() {
        val notices = Licenses.load(context)
        val byId = notices.associateBy { it.id }

        val peCore = byId.getValue("pe-core-t16")
        assertEquals(NoticeKind.MODEL, peCore.kind)
        assertTrue(peCore.detail.contains("ONNX"))
        assertEquals("Apache License 2.0", peCore.licenseName)
        assertTrue(peCore.licenseText.contains("Copyright (c) Meta Platforms, Inc. and affiliates."))
        assertTrue(peCore.licenseText.contains("Changed for Anteater"))
        assertTrue(peCore.licenseText.contains("Version 2.0, January 2004"))
        assertEquals(peCore.licenseText.trim(), context.assets.open("pe_core_t16_256.LICENSE").bufferedReader().use { it.readText() }.trim())

        val glance = byId.getValue("androidx.glance:glance-appwidget")
        assertEquals(NoticeKind.LIBRARY, glance.kind)
        assertEquals("Apache License 2.0", glance.licenseName)

        val ppocr = byId.getValue("ppocr-v4")
        assertEquals(NoticeKind.MODEL, ppocr.kind)
        assertEquals("Apache License 2.0", ppocr.licenseName)
        assertTrue(ppocr.licenseText.contains("Copyright (c) 2016 PaddlePaddle Authors"))
        assertTrue(ppocr.licenseText.contains("RapidOCR"))
        assertTrue(ppocr.licenseText.contains("Version 2.0, January 2004"))

        val ppocrResource = LicensesScreenTest::class.java.getResourceAsStream("/ppocr/LICENSE")
        assertNotNull("ppocr/LICENSE resource missing", ppocrResource)
        val ppocrResourceText = ppocrResource!!.bufferedReader().use { it.readText() }
        assertTrue(ppocrResourceText.contains("Copyright (c) 2016 PaddlePaddle Authors"))
        assertTrue(ppocrResourceText.contains("Version 2.0, January 2004"))

        val yunet = byId.getValue("yunet")
        assertEquals(NoticeKind.MODEL, yunet.kind)
        assertEquals("MIT License", yunet.licenseName)
        assertTrue(yunet.licenseText.contains("Shiqi Yu"))
        assertTrue(yunet.licenseText.contains("Permission is hereby granted"))

        val bricolage = byId.getValue("bricolage-grotesque")
        assertEquals(NoticeKind.FONT, bricolage.kind)
        assertTrue(bricolage.licenseText.contains("SIL OPEN FONT LICENSE Version 1.1"))

        val expectedLibraries = listOf(
            "androidx.activity:activity-compose",
            "androidx.compose.material3:material3",
            "androidx.compose.ui:ui",
            "androidx.exifinterface:exifinterface",
            "androidx.lifecycle:lifecycle-runtime-compose",
            "androidx.media3:media3-exoplayer",
            "androidx.media3:media3-transformer",
            "androidx.profileinstaller:profileinstaller",
            "androidx.room:room-runtime",
            "androidx.tracing:tracing",
            "androidx.work:work-runtime-ktx",
            "com.appmattus.crypto:cryptohash",
            "com.microsoft.onnxruntime:onnxruntime-android",
            "io.coil-kt.coil3:coil-compose",
            "io.coil-kt.coil3:coil-video",
            "org.jetbrains.kotlin:kotlin-stdlib",
            "org.jetbrains.kotlinx:kotlinx-coroutines-android",
        )
        for (coord in expectedLibraries) {
            val notice = byId[coord]
            assertNotNull("Missing runtime library notice: $coord", notice)
            assertEquals(NoticeKind.LIBRARY, notice!!.kind)
            assertTrue("Empty version for $coord", notice.detail.isNotBlank())
            assertTrue("Empty license text for $coord", notice.licenseText.isNotBlank())
        }

        val onnx = byId.getValue("com.microsoft.onnxruntime:onnxruntime-android")
        assertEquals("MIT License", onnx.licenseName)
        assertTrue(onnx.licenseText.contains("Microsoft Corporation"))

        val onnxThirdParty = byId.getValue("com.microsoft.onnxruntime:onnxruntime-third-party")
        assertEquals(NoticeKind.LIBRARY, onnxThirdParty.kind)
        assertTrue(onnxThirdParty.licenseText.contains("THIRD PARTY SOFTWARE NOTICES"))
        assertTrue(onnxThirdParty.licenseText.contains("protobuf", ignoreCase = true))

        val cryptohash = byId.getValue("com.appmattus.crypto:cryptohash")
        assertEquals("Apache License 2.0 & BSD 2-Clause", cryptohash.licenseName)
        assertTrue(cryptohash.licenseText.contains("Appmattus Limited"))
        assertTrue(cryptohash.licenseText.contains("Yann Collet"))
        assertTrue(cryptohash.licenseText.contains("BSD 2-Clause"))
    }

    @Test(expected = IllegalStateException::class)
    fun `parse rejects unknown license key`() {
        Licenses.parse(
            """
            {
              "licenses": {},
              "entries": [{"id": "x", "name": "x", "detail": "1.0", "kind": "library", "license": "missing"}]
            }
            """.trimIndent(),
        )
    }

    @Test
    fun `clicking an entry expands and collapses its full license text`() {
        compose.setContent { LicensesScreen() }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("PaddleOCR (PP-OCRv4)").fetchSemanticsNodes().isNotEmpty() }

        compose.onNodeWithText("Models").assertIsDisplayed()
        compose.onNodeWithText("PaddleOCR (PP-OCRv4)")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "License text hidden"))
            .performClick()

        compose.onNodeWithText("PaddleOCR (PP-OCRv4)")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "License text shown"))
        compose.onNodeWithText("Version 2.0, January 2004", substring = true).assertIsDisplayed()

        compose.onNodeWithText("PaddleOCR (PP-OCRv4)").performClick()
        compose.onAllNodesWithText("Version 2.0, January 2004", substring = true).assertCountEquals(0)

        val onnx = "com.microsoft.onnxruntime:onnxruntime-android"
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(onnx))
        compose.onNodeWithText(onnx).performClick()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Microsoft Corporation", substring = true))
        compose.onNodeWithText("Microsoft Corporation", substring = true).assertIsDisplayed()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h891dp")
    fun `settings opens open-source licenses full screen and back returns to settings`() {
        val model = ReviewViewModel(app)
        compose.setContent { App(model) }

        fun await(screen: Screen) = compose.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            !model.state.value.loading && model.state.value.screen == screen
        }
        compose.onNodeWithContentDescription("Settings").performClick()
        await(Screen.Settings)
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("About"))
        compose.onNodeWithText("About").performClick()
        await(Screen.About)
        compose.onNodeWithText("Open-source licenses").performClick()
        await(Screen.Licenses)

        // Full-screen view covers the navigation bar and shows Back in the top bar.
        compose.onAllNodesWithText("Trash").assertCountEquals(0)
        compose.onNodeWithText("Open-source licenses").assertIsDisplayed()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("PE-Core-T16").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("PE-Core-T16").assertIsDisplayed()

        // Back goes to About, then to the list.
        compose.onNodeWithContentDescription("Back").performClick()
        await(Screen.About)
        compose.onNodeWithContentDescription("Back").performClick()
        await(Screen.Settings)
    }
}

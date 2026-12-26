package io.github.bert0ns.anteater.ui.gallery

import android.content.Context
import android.database.SQLException
import android.graphics.Bitmap
import android.os.Build
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.bert0ns.anteater.AnteaterApp
import io.github.bert0ns.anteater.App
import io.github.bert0ns.anteater.MainActivity
import io.github.bert0ns.anteater.Permissions
import io.github.bert0ns.anteater.compress.CompressibleImage
import io.github.bert0ns.anteater.compress.CompressibleVideo
import io.github.bert0ns.anteater.compress.VideoPreview
import io.github.bert0ns.anteater.compress.VideoRefusal
import io.github.bert0ns.anteater.ui.AnteaterTheme
import io.github.bert0ns.anteater.ui.CompressBatches
import io.github.bert0ns.anteater.ui.CompressViewModel
import io.github.bert0ns.anteater.ui.LocalPlayerFactory
import io.github.bert0ns.anteater.ui.MAX_COMPARED
import io.github.bert0ns.anteater.ui.Players
import io.github.bert0ns.anteater.ui.ReviewViewModel
import org.junit.AfterClass
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.RandomAccessFile

/**
 * Renders every screen and key state of the app to PNG files, for a review of the UI by someone who cannot hold the
 * phone (android/README.md, "UI gallery"). It drives the real [App] with the real view models over a drawn library,
 * so the bar, the top bar, the snackbar and the dialogs are the app's own. It runs only with `-PuiGallery`.
 *
 * Gradle runs one class in one JVM, so [UiGallery1] to [UiGallery4] each render a quarter of the images, side by side.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xhdpi", application = AnteaterApp::class)
abstract class UiGallery(private val shot: Shot) {
    private var written = false

    /**
     * WorkManager's own thread can still use its database when Robolectric closes it, at the end of a scene, and the
     * error fails a scene whose image is already written. That one error is ignored then.
     */
    @get:Rule(order = 0)
    val workManagerTeardown = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                try {
                    base.evaluate()
                } catch (e: Throwable) {
                    val closed = generateSequence(e) { it.cause }.any { cause ->
                        cause is SQLException &&
                            cause.message.orEmpty().contains("connection is closed") &&
                            cause.stackTrace.any { it.className.startsWith("androidx.work.") }
                    }
                    if (!written || !closed) throw e
                }
            }
        }
    }

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    @get:Rule(order = 2)
    val folder = TemporaryFolder()

    @Test
    fun render() {
        assumeTrue("set -PuiGallery to write the gallery", outputDir != null)
        RuntimeEnvironment.setQualifiers(shot.variant.qualifiers)
        RuntimeEnvironment.setFontScale(shot.variant.fontScale)
        val app = ApplicationProvider.getApplicationContext<AnteaterApp>()
        WorkManagerTestInitHelper.initializeTestWorkManager(app, Configuration.Builder().setExecutor(SynchronousExecutor()).setWorkerFactory(GalleryWorkerFactory()).build())
        val gallery = Gallery(compose, app, GalleryWorld(app, folder.newFolder("sdcard")))
        try {
            prime(gallery)
            shot.scene.run(gallery)
            val bitmap = gallery.capture()
            val dir = checkNotNull(outputDir).also { it.mkdirs() }
            File(dir, shot.fileName).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            File(File(dir, META).also { it.mkdirs() }, shot.fileName + ".txt").writeText(shot.entry())
            written = true
        } finally {
            gallery.close()
        }
    }

    /**
     * A picture of a window with a dialog over it is the first picture of a JVM, and the native graphics then abort the
     * JVM ("Class not found: java/nio/ShortBuffer"). A plain picture first sets them up, so a single image can be rendered alone.
     */
    private fun prime(gallery: Gallery) {
        gallery.launch { androidx.compose.material3.Text("Anteater") }
        gallery.capture()
        gallery.close()
    }

    companion object {
        private const val META = ".meta"
        private val outputDir = System.getProperty("anteater.gallery.dir")?.let(::File)

        /** Every [PARTS]th image from [part], so the scenes that take long are spread over the parts. */
        fun shots(part: Int): List<Array<Any>> = scenes.flatMap { scene -> scene.variants.map { Shot(scene, it) } }
            .filterIndexed { index, _ -> index % PARTS == part }
            .map { arrayOf(it) }

        /** Runs after each image. The parts share the folder, so the last one to finish writes the index with every entry. */
        @AfterClass
        @JvmStatic
        fun writeIndex() {
            val dir = outputDir?.also { it.mkdirs() } ?: return
            val meta = File(dir, META).also { it.mkdirs() }
            RandomAccessFile(File(meta, "lock"), "rw").use { lock ->
                lock.channel.lock()
                // Another part may be writing an entry right now. It has no line end yet, and that part writes the index again.
                val entries = meta.listFiles { file -> file.extension == "txt" }?.sortedBy { it.name }?.map { it.readText() }?.filter { it.endsWith('\n') }.orEmpty()
                File(dir, "index.md").writeText(indexOf(entries))
            }
        }
    }
}

private const val PARTS = 4

class UiGallery1(shot: Shot) : UiGallery(shot) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun shots() = shots(0)
    }
}

class UiGallery2(shot: Shot) : UiGallery(shot) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun shots() = shots(1)
    }
}

class UiGallery3(shot: Shot) : UiGallery(shot) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun shots() = shots(2)
    }
}

class UiGallery4(shot: Shot) : UiGallery(shot) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun shots() = shots(3)
    }
}

/** What a test needs while it drives a scene: the rule, the app, the pretend phone, and the way to look at the screen. */
class Gallery(val compose: ComposeTestRule, val app: AnteaterApp, val world: GalleryWorld) {
    private var scenario: ActivityScenario<*>? = null

    /** The players the scene's videos play with. Robolectric cannot decode a video, so these only hold what they were asked. */
    internal val players = Players(lengthMs = 612_000)

    fun str(id: Int, vararg args: Any): String = app.getString(id, *args)

    fun plural(id: Int, quantity: Int, vararg args: Any): String = app.resources.getQuantityString(id, quantity, *args)

    /** Opens the real app on [model], with [compress] for the Compress page. */
    fun app(
        model: ReviewViewModel = world.model(),
        compress: CompressSetup = CompressSetup(),
    ): ReviewViewModel {
        launch(compress.owner(app, world)) { App(model) }
        return model
    }

    /** Runs [content] as the app's own activity does: the app's theme, edge to edge, and the view model store of this scene. */
    fun launch(owner: ViewModelStoreOwner? = null, content: @Composable () -> Unit) {
        scenario = ActivityScenario.launch(ComponentActivity::class.java).also { launched ->
            launched.onActivity { activity ->
                activity.enableEdgeToEdge()
                activity.setContent {
                    AnteaterTheme {
                        CompositionLocalProvider(LocalPlayerFactory provides players.factory) {
                            if (owner == null) content() else CompositionLocalProvider(LocalViewModelStoreOwner provides owner, content = content)
                        }
                    }
                }
            }
        }
    }

    /** Starts the app's own activity, which asks for All files access until [allFilesAccess] says it is granted. */
    fun launchMainActivity(allFilesAccess: Boolean) {
        MainActivity.permissions = object : Permissions {
            override fun hasAllFilesAccess() = allFilesAccess

            override fun hasNotificationPermission(context: Context) = true
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    fun close() {
        scenario?.close()
        WorkManager.getInstance(app).cancelAllWork()
        // WorkManager's threads from this scene must end before Robolectric closes its database, or they fail the next scene.
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(300)
        MainActivity.resetPermissions()
    }

    /** Runs the main looper and the Compose clock until [condition] holds. */
    fun await(what: String, condition: () -> Boolean) {
        repeat(600) {
            shadowOf(Looper.getMainLooper()).idle()
            compose.waitForIdle()
            if (condition()) return
            Thread.sleep(15)
        }
        throw AssertionError("never saw: $what")
    }

    fun awaitText(text: String, substring: Boolean = false) = await(text) { compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }

    fun awaitNoText(text: String) = await("no $text") { compose.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty() }

    fun click(text: String) {
        awaitText(text)
        compose.onNodeWithText(text).performClick()
    }

    fun clickDescription(description: String) {
        await(description) { compose.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription(description).performClick()
    }

    /** Scrolls the first vertically scrollable list until [text] is on screen. */
    fun scrollTo(text: String, substring: Boolean = false) = scrollTo(hasText(text, substring = substring))

    /** Scrolls the first vertically scrollable list until a node that matches [node] is on screen. */
    fun scrollTo(node: SemanticsMatcher) {
        val vertical = SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
        compose.onAllNodes(hasScrollAction() and vertical)[0].performScrollToNode(node)
    }

    /** Swipes the first list that scrolls, or the last one with [inDialog] (a dialog's window comes last), up until it stops, as a finger does. */
    fun scrollToEnd(inDialog: Boolean = false) {
        repeat(SWIPES) {
            val lists = compose.onAllNodes(hasScrollAction())
            lists[if (inDialog) lists.fetchSemanticsNodes().size - 1 else 0].performTouchInput { swipeUp(startY = height * 0.85f, endY = height * 0.15f, durationMillis = 120) }
        }
    }

    /** The nodes whose description holds [part], such as the tiles of a grid. */
    fun described(part: String) = compose.onAllNodesWithContentDescription(part, substring = true)

    fun awaitTag(tag: String) = await(tag) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    /** Lets Coil decode the thumbnails and the animations finish. Coil works off the main thread, and Compose does not wait for it. */
    fun settle(frames: Int = 24) {
        compose.mainClock.autoAdvance = false
        repeat(frames) {
            compose.mainClock.advanceTimeBy(64)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(40)
        }
    }

    /**
     * The screen as a user sees it. With a dialog, a sheet or a menu open there are several windows, and Compose then takes
     * the picture of the whole screen, as they lie over each other.
     */
    fun capture(): Bitmap {
        settle()
        try {
            return compose.onNode(isRoot()).captureToImage().asAndroidBitmap()
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }
}

private const val SWIPES = 12

/** What the Compress page reads: the photos it lists, the batch it follows, and the pictures its summary compares. */
class CompressSetup(
    val photos: List<CompressibleImage> = emptyList(),
    /** The videos the page lists, or null before a video scan. */
    val videos: List<CompressibleVideo>? = emptyList(),
    val batches: CompressBatches = GalleryBatches(),
    val favorites: Set<String> = emptySet(),
    val retentionDays: Int = 30,
    /** The lists come from the index, as for "Compress" on Storage, and each video has a clip to play. */
    val indexed: Boolean = false,
    /** Reading the list fails. */
    val unreadable: Boolean = false,
) {
    /** A store that hands the app's `viewModel()` call the Compress view model of this scene, with the batch and photos above. */
    fun owner(app: AnteaterApp, world: GalleryWorld): ViewModelStoreOwner = object : ViewModelStoreOwner, HasDefaultViewModelProviderFactory {
        override val viewModelStore = ViewModelStore()
        override val defaultViewModelProviderFactory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                CompressViewModel(
                    app,
                    batches,
                    photos = {
                        if (unreadable) {
                            error("no index")
                        } else if (indexed) {
                            app.index.compressible(Build.VERSION.SDK_INT, heicEncoder = true)
                        } else {
                            photos
                        }
                    },
                    favorites = { this@CompressSetup.favorites },
                    videos = { if (indexed) app.index.compressibleVideos() else videos },
                    encodesHlg = { true },
                    retentionDays = { retentionDays },
                    preview = { original, _, out ->
                        out.parentFile?.mkdirs()
                        out.writeBytes(GalleryPictures.degraded(original))
                        // The size a real copy has, so the summary's numbers agree with its estimate.
                        RandomAccessFile(out, "rw").use { it.setLength(original.length() * 4 / 10) }
                        null
                    },
                    previewFiles = List(MAX_COMPARED) { File(world.root, ".previews/out$it.jpg") },
                    discard = {},
                    // Robolectric has no codec to encode a clip with: an empty file stands for it.
                    videoPreview = { _, _, _, out ->
                        if (indexed) {
                            out.parentFile?.mkdirs()
                            out.writeBytes(ByteArray(1))
                            VideoPreview.Ready(out, 0, 3_000, 1920, 1080, 30.0, true)
                        } else {
                            VideoPreview.Refused(VideoRefusal.FAILED)
                        }
                    },
                )
            }
        }
        override val defaultViewModelCreationExtras: CreationExtras = CreationExtras.Empty
    }
}

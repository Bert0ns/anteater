package io.github.bert0ns.anteater.ui.gallery

import io.github.bert0ns.anteater.compress.Batch
import io.github.bert0ns.anteater.compress.BatchResult
import io.github.bert0ns.anteater.compress.BatchSchedule
import io.github.bert0ns.anteater.compress.BatchState
import io.github.bert0ns.anteater.compress.CompressionLevel
import io.github.bert0ns.anteater.compress.FrameRateCap
import io.github.bert0ns.anteater.compress.ResolutionCap
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.ui.CompressBatches
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A phone and a language, a theme and a size of text: one way to look at a scene. */
data class Variant(val language: String, val dark: Boolean, val device: String, val width: Int, val height: Int, val fontScale: Float = 1f) {
    val theme get() = if (dark) "dark" else "light"
    val qualifiers get() = "$language-w${width}dp-h${height}dp-${if (dark) "night" else "notnight"}-xhdpi"
    val suffix get() = "${language}_${theme}_$device"

    companion object {
        private fun phone(language: String, dark: Boolean = false, fontScale: Float = 1f, device: String = "phone") = Variant(language, dark, device, 411, 891, fontScale)

        val italian = phone("it")
        val english = phone("en")
        val italianDark = phone("it", dark = true)
        val italianLargeText = phone("it", fontScale = 1.5f, device = "phone-font15")

        /** Measured Fold7 sizes (#714): 750 x 832 dp open, 832 x 750 dp landscape, 411 x 960 dp closed. */
        val italianFold = Variant("it", false, "fold", 750, 832)
        val italianFoldClosed = Variant("it", false, "fold-closed", 411, 960)
        val italianFoldLandscape = Variant("it", false, "fold-landscape", 832, 750)

        /** Italian and English on a phone, in the light theme: every scene. */
        val base = listOf(italian, english)

        /** The base, the larger text and the unfolded Fold: the main screens. */
        val wide = base + italianLargeText + italianFold

        /** The wide set and the dark theme. */
        val full = wide + italianDark

        /** The review pages: the full set, the maintainer's 1.15, the open Fold at every size and a phone on its side. */
        val review = full + listOf(
            Variant("it", false, "fold-closed-font115", 411, 960, 1.15f),
            Variant("it", true, "fold-closed-font115", 411, 960, 1.15f),
            Variant("it", false, "fold-open-font115", 750, 832, 1.15f),
            Variant("it", true, "fold-open-font115", 750, 832, 1.15f),
            Variant("it", false, "fold-open-font15", 750, 832, 1.5f),
            Variant("it", false, "phone-landscape", 891, 411),
        )

        /** A shared part on its own page: both languages, both themes and the larger text. */
        val parts = base + italianDark + italianLargeText

        /** The open Fold at its measured sizes (#714), font scales 1, 1.15 and 1.5, both themes, portrait and landscape. */
        val foldOpen = listOf(
            Variant("it", false, "fold-open", 750, 832),
            Variant("it", true, "fold-open", 750, 832),
            Variant("it", false, "fold-open-font115", 750, 832, 1.15f),
            Variant("it", false, "fold-open-font15", 750, 832, 1.5f),
            Variant("it", true, "fold-open-font15", 750, 832, 1.5f),
            italianFoldLandscape,
            Variant("it", true, "fold-landscape", 832, 750),
            Variant("en", false, "fold-open", 750, 832),
        )
    }
}

/**
 * One screen in one state. [run] drives the app to it, and the test takes the picture. [title] is the screen and state
 * in the index, [canDo] what the user can do from there.
 */
class Scene(val id: String, val title: String, val canDo: String, val variants: List<Variant>, val run: Gallery.() -> Unit)

/** A scene in one variant: one image. */
class Shot(val scene: Scene, val variant: Variant) {
    val fileName get() = "${scene.id}_${variant.suffix}.png"

    fun entry() = "$fileName\t${scene.title}\t${scene.canDo}\n"

    override fun toString() = fileName.removeSuffix(".png")
}

/** One line per image, the way index.md lists them. */
fun indexOf(entries: List<String>): String = buildString {
    appendLine("# Anteater UI gallery")
    appendLine()
    appendLine("${entries.size} images. Each line gives the file, the screen and its state, and what the user can do from there.")
    appendLine()
    appendLine(NOTES)
    appendLine()
    for (entry in entries) {
        val (file, title, canDo) = entry.trimEnd('\n').split('\t')
        appendLine("- `$file`: $title. $canDo")
    }
}

/** Stands in for the queue of batches: it holds the batches the scene wants and does nothing else. */
class GalleryBatches(
    vararg initial: BatchState,
    mediaType: MediaType = MediaType.IMAGE,
    /** What an Undo leaves in the trash. */
    private val stayed: List<MediaRef> = emptyList(),
    /** What an Undo waits for, as for a running scan. */
    private val scan: CompletableDeferred<Unit>? = null,
) : CompressBatches {
    private val list = MutableStateFlow(initial.mapIndexed { index, it -> Batch(index + 1L, (it as? BatchState.Finished)?.result?.mediaType ?: mediaType, it) })
    override val state: StateFlow<List<Batch>> = list

    override fun start(paths: List<String>, level: CompressionLevel, schedule: BatchSchedule?) = false

    override fun startVideos(paths: List<String>, resolution: ResolutionCap, frameRate: FrameRateCap, schedule: BatchSchedule?) = false

    override fun schedule(id: Long, schedule: BatchSchedule) = Unit

    override fun startNow(id: Long) = Unit

    override fun cancelSchedule(id: Long) = Unit

    override fun pause(id: Long) = Unit

    override fun resume(id: Long) = Unit

    override fun end(id: Long) = Unit

    override fun dismiss(id: Long) = Unit

    override suspend fun undo(result: BatchResult): List<MediaRef> {
        scan?.await()
        list.value = list.value.filterNot { (it.state as? BatchState.Finished)?.result == result }
        return stayed
    }

    override fun held() = emptySet<String>()
}

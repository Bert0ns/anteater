// EMPTY_TEMPORARY: empty files, and temporary or unfinished ones (docs/design.md §5). Mirrors
// lab/src/anteater_lab/detectors/empty_temporary.py.
package io.github.bert0ns.anteater.detectors

import io.github.bert0ns.anteater.files.extension
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.Signal
import java.io.File

/** Reads the name and the size alone, so age plays no part (D5). */
class EmptyTemporaryDetector : Detector {
    override val id = "empty_temporary"
    override val version = 1
    override val category = Category.EMPTY_TEMPORARY
    override val mediaTypes = setOf(MediaType.FILE)
    override val readsFileOnly = true

    override fun accepts(media: MediaRef): Boolean {
        val name = File(media.path).name
        // The walk skips .nomedia already. Trashing one would let MediaStore index its folder.
        if (name.equals(".nomedia", ignoreCase = true)) return false
        return media.size == 0L || extension(name) in EXTENSIONS
    }

    override suspend fun analyze(image: MediaRef, context: AnalysisContext): List<Signal> {
        if (!accepts(image)) return emptyList()
        val evidence = if (image.size == 0L) mapOf(EMPTY_KEY to "yes") else mapOf("extension" to extension(File(image.path).name))
        return listOf(Signal(id, version, Category.EMPTY_TEMPORARY, 1f, evidence))
    }

    companion object {
        const val EMPTY_KEY = "empty"

        /** Lowercase. `cache`, `bak`, `old` and `log` are left out: they can be an app's live data or a backup the user wants. */
        const val TEMPORARY_EXTENSIONS = "tmp temp part crdownload partial download swp swo aria2 !ut !qb"
        private val EXTENSIONS = TEMPORARY_EXTENSIONS.split(" ").toSet()
    }
}

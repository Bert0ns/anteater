package io.github.bert0ns.anteater.pipeline

import io.github.bert0ns.anteater.detectors.Detector
import io.github.bert0ns.anteater.detectors.GroupDetector
import io.github.bert0ns.anteater.folders.isStickerFolder
import io.github.bert0ns.anteater.index.ImageIndex
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.pecore.MODEL_ID
import io.github.bert0ns.anteater.pecore.MODEL_VERSION

/** The [Failure.step] of an image the model could not embed, and the id of its row. */
const val EMBEDDING_STEP = "embedding"

/** How many of the images that need [id] have its result at [version]. For the embedding, that is the model's version (docs/design.md §8). */
data class Coverage(val id: String, val version: Int, val analysed: Int, val needed: Int)

/**
 * The embedding first, then each detector. Images in the trash are left out, since the scan no longer
 * looks at them. A sticker needs neither the embedding nor the detectors that skip it (§5), so an
 * embedding or a result it still has from an earlier scan counts for nothing. Group detectors see
 * every image the scan finds, unreadable ones too, and one that looks at videos only, such as the takes, has no row.
 */
suspend fun ImageIndex.coverage(
    detectors: List<Detector> = DETECTORS,
    groupDetectors: List<GroupDetector> = GROUP_DETECTORS,
    model: String = MODEL_ID,
    modelVersion: Int = MODEL_VERSION,
): List<Coverage> {
    val readable = readableNotTrashed().toSet()
    val embeddable = readable.filterNotTo(HashSet(), ::isStickerFolder)
    val everything = notTrashed().mapTo(HashSet()) { it.path }
    val imageGroupDetectors = groupDetectors.filter { MediaType.IMAGE in it.mediaTypes }
    val analyzed = analyzedPaths(
        buildMap(detectors.size + imageGroupDetectors.size) {
            for (detector in detectors) put(detector.id, detector.version)
            for (detector in imageGroupDetectors) put(detector.id, detector.version)
        },
    )

    fun row(id: String, version: Int, needed: Set<String>, done: Set<String>) = Coverage(id, version, needed.count { it in done }, needed.size)
    return listOf(row(EMBEDDING_STEP, modelVersion, embeddable, embeddedPaths(model, modelVersion))) +
        detectors.map { row(it.id, it.version, if (runsOnStickers(it)) readable else embeddable, analyzed[it.id].orEmpty()) } +
        imageGroupDetectors.map { row(it.id, it.version, everything, analyzed[it.id].orEmpty()) }
}

// NEAR_DUPLICATE: resized, recompressed and edited copies (docs/design.md §5). Mirrors
// lab/src/anteater_lab/detectors/near_duplicate.py.
package io.github.bert0ns.anteater.detectors

import io.github.bert0ns.anteater.folders.isCameraFolder
import io.github.bert0ns.anteater.folders.isMessagingFolder
import io.github.bert0ns.anteater.hashing.isFlatHash
import io.github.bert0ns.anteater.metadata.ImageMetadata
import io.github.bert0ns.anteater.metadata.VideoMetadata
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.GROUP_KEY
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.ROLE_KEY
import io.github.bert0ns.anteater.model.Role
import io.github.bert0ns.anteater.model.Signal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.Locale

const val MAX_DISTANCE = 10

/**
 * Embedding similarity that still links two images. 45 of 50 photos cropped to 75% of their
 * area are above it. It links as many pairs of a phone's photos as 0.90 did with MobileCLIP2-S0
 * (docs/design.md, section 5).
 */
const val NEAR_DUPLICATE_MIN_COSINE = 0.94f

/**
 * Two videos further apart in length are not compared. A WhatsApp copy and its original had the same length on the labeled videos, and a
 * re-encode moves it by an audio frame or two at most (docs/design.md §5).
 */
const val VIDEO_MAX_DURATION_GAP_MS = 100

/** Frame similarity that still links two videos of about one length. Copies of 60 test clips re-encoded as WhatsApp does score 0.894 or more, and 0.34% of the pairs of different clips reach it, before the length gap (docs/design.md §5). */
const val VIDEO_MIN_FRAME_COSINE = 0.89f

/**
 * Hamming distance between the pHashes of two videos' first frames that still links them. 24 copies on the maintainer's phone were 0 to 10
 * apart, and 22 pairs of other videos that passed the length and the cosine 26 to 38 (docs/design.md §5).
 */
const val VIDEO_MAX_FIRST_FRAME_DISTANCE = 16

/**
 * Two images are linked when their perceptual hashes are within a Hamming distance, which catches
 * resized and recompressed copies such as WhatsApp's, or when their embeddings are close, which
 * also catches crops and edits. Linked images form a group. Recall first: both thresholds start loose.
 *
 * Two videos are linked when their lengths match, their frames look alike and they start on the same frame: a copy WhatsApp
 * re-encoded, such as the one in `Sent`, never matches its original by content hash (#396). Each
 * copy is linked to the best one of its group, so no chain puts two unlike videos together (#678).
 */
class NearDuplicateDetector : GroupDetector {
    override val id = "near_duplicate"
    override val version = 6
    override val category = Category.NEAR_DUPLICATE
    override val mediaTypes = setOf(MediaType.IMAGE, MediaType.VIDEO)

    override suspend fun analyze(images: List<MediaRef>, context: AnalysisContext): Map<MediaRef, List<Signal>> {
        if (images.firstOrNull()?.mediaType == MediaType.VIDEO) return videos(images, context) // a group run has one media type
        val members = mutableListOf<MediaRef>()
        val hashes = mutableListOf<ULong>()
        val vectors = mutableListOf<FloatArray?>()
        for (image in images) {
            val hash = try {
                context.perceptualHash(image)
            } catch (error: Exception) { // undecodable pixels: BitmapFactory returns null, files can vanish
                if (error is CancellationException) throw error
                continue
            }
            val vector = try {
                context.embedding(image)
            } catch (_: MissingEmbedding) { // a run without embeddings: hashes alone
                null
            }
            hashes += hash
            vectors += vector
            members += image
        }

        val links = hashLinks(hashes) + embeddingLinks(vectors)
        val result = LinkedHashMap<MediaRef, List<Signal>>()
        for (component in components(members.size, links)) {
            val prefs = component.map { preference(it, members[it], context) }
            val bestIdx = prefs.minWith(PREFERENCE_COMPARATOR).index
            val groupId = groupId(members[bestIdx].path)

            for (i in component) {
                val distance = (hashes[i] xor hashes[bestIdx]).countOneBits()
                val isBest = i == bestIdx
                val role = if (isBest) Role.BEST else Role.INFERIOR
                val evidence = mutableMapOf(
                    GROUP_KEY to groupId,
                    ROLE_KEY to role.value,
                    "distance" to distance.toString(),
                )
                if (isFlatHash(hashes[i])) evidence["flat"] = "true"
                // Each measure scores 1 for an identical copy and 0.5 at its linking threshold.
                val scores = mutableListOf(1.0 - distance / (2.0 * (MAX_DISTANCE + 1)))
                val vi = vectors[i]
                val vBest = vectors[bestIdx]
                if (vi != null && vBest != null) {
                    val cosine = dot(vi, vBest)
                    evidence["cosine"] = "%.3f".format(Locale.ROOT, cosine)
                    val margin = (cosine - NEAR_DUPLICATE_MIN_COSINE) / (1.0 - NEAR_DUPLICATE_MIN_COSINE)
                    scores += 0.5 + 0.5 * margin
                }
                val score = if (isBest) 0f else scores.max().toFloat().coerceIn(0f, 1f)
                result[members[i]] = listOf(Signal(id, version, Category.NEAR_DUPLICATE, score, evidence))
            }
        }
        return result
    }

    private class Clip(val video: MediaRef, val meta: VideoMetadata, val lengthMs: Long, val frames: List<FloatArray>)

    /**
     * A video with no length or no frames is linked to none: a length alone is no evidence, since many clips share one. Two camera videos captured
     * at different instants are takes of a moment, not copies (docs/design.md §5).
     */
    private suspend fun videos(videos: List<MediaRef>, context: AnalysisContext): Map<MediaRef, List<Signal>> {
        val members = mutableListOf<Clip>()
        for (video in videos) {
            val meta = try {
                context.videoMetadata(video)
            } catch (error: Exception) { // unreadable header: no length to compare
                if (error is CancellationException) throw error
                continue
            }
            val frames = context.frames(video)
            if (meta.durationMs != null && frames.isNotEmpty()) members += Clip(video, meta, meta.durationMs, frames)
        }
        members.sortWith(compareBy({ folderRank(it.video.path) }, { -it.meta.width.toLong() * it.meta.height }, { -(it.meta.bitrate ?: 0) }, { it.video.path }))
        val links = videoLinks(members, context)
        // From the most preferred video down, each joins the best copy it looks most like, or starts a group of its own when it is linked to none.
        val groups = LinkedHashMap<Int, MutableList<Int>>()
        for (i in members.indices) {
            val best = links[i].keys.filter { it in groups }.sorted().maxByOrNull { links[i].getValue(it) }
            if (best == null) groups[i] = mutableListOf() else groups.getValue(best) += i
        }
        val result = LinkedHashMap<MediaRef, List<Signal>>()
        for ((best, copies) in groups) {
            if (copies.isEmpty()) continue
            val group = GROUP_KEY to groupId(members[best].video.path)
            result[members[best].video] = listOf(Signal(id, version, Category.NEAR_DUPLICATE, 0f, mapOf(group, ROLE_KEY to Role.BEST.value)))
            for (i in copies) {
                val cosine = links[i].getValue(best)
                // 1 for identical frames and 0.5 at the linking bar, as for images.
                val score = (0.5f + 0.5f * (cosine - VIDEO_MIN_FRAME_COSINE) / (1f - VIDEO_MIN_FRAME_COSINE)).coerceAtMost(1f)
                val evidence = mapOf(group, ROLE_KEY to Role.INFERIOR.value, "cosine" to "%.3f".format(Locale.ROOT, cosine))
                result[members[i].video] = listOf(Signal(id, version, Category.NEAR_DUPLICATE, score, evidence))
            }
        }
        return result
    }

    /** For each video, the ones it is linked to and how much their frames look alike. */
    private suspend fun videoLinks(members: List<Clip>, context: AnalysisContext): List<Map<Int, Float>> {
        val links = List(members.size) { mutableMapOf<Int, Float>() }
        val byLength = members.indices.sortedBy { members[it].lengthMs }
        for ((position, i) in byLength.withIndex()) {
            currentCoroutineContext().ensureActive()
            for (j in byLength.subList(position + 1, byLength.size)) {
                if (members[j].lengthMs - members[i].lengthMs > VIDEO_MAX_DURATION_GAP_MS) break
                if (takes(members[i], members[j])) continue
                val similarity = frameSimilarity(members[i].frames, members[j].frames)
                // False for the NaN of a broken vector. The first frames last: only a pair that passes the rest needs them decoded.
                if (similarity >= VIDEO_MIN_FRAME_COSINE && startAlike(members[i].video, members[j].video, context)) {
                    links[i][j] = similarity
                    links[j][i] = similarity
                }
            }
        }
        return links
    }

    /**
     * The mean, over the frames of both videos, of each frame's closest cosine in the other one. Closest and not
     * same-time frames, since each video's frames are keyframes, fewer on a short or long-GOP clip and landing at
     * different moments in a copy.
     */
    private fun frameSimilarity(a: List<FloatArray>, b: List<FloatArray>): Float {
        val cosines = Array(a.size) { i -> FloatArray(b.size) { j -> dot(a[i], b[j]) } }
        val rows = cosines.sumOf { row -> row.max().toDouble() }
        val columns = b.indices.sumOf { j -> cosines.maxOf { it[j] }.toDouble() }
        return ((rows + columns) / (a.size + b.size)).toFloat()
    }

    /**
     * A copy starts on its original's frame, at any size and quality. A first frame that does not read, or a flat one, such as
     * black, says nothing: the lengths and the cosine decide alone.
     */
    private suspend fun startAlike(a: MediaRef, b: MediaRef, context: AnalysisContext): Boolean {
        val hashA = context.firstFrameHash(a)?.takeUnless(::isFlatHash) ?: return true
        val hashB = context.firstFrameHash(b)?.takeUnless(::isFlatHash) ?: return true
        return (hashA xor hashB).countOneBits() <= VIDEO_MAX_FIRST_FRAME_DISTANCE
    }

    /** Two camera videos with capture instants that differ were filmed apart. A copy saved to the camera folder keeps its original's instant or has none. */
    private fun takes(a: Clip, b: Clip): Boolean {
        val instantA = a.meta.capturedInstant ?: return false
        val instantB = b.meta.capturedInstant ?: return false
        return isCameraFolder(a.video.path) && isCameraFolder(b.video.path) && instantA != instantB
    }

    /** A copy in the camera folder is kept first and one in a messaging folder last. */
    private fun folderRank(path: String): Int = when {
        isMessagingFolder(path) -> 2
        isCameraFolder(path) -> 0
        else -> 1
    }

    private suspend fun hashLinks(hashes: List<ULong>): List<Pair<Int, Int>> {
        // flat images share a hash, whatever they show
        val linkable = hashes.indices.filter { !isFlatHash(hashes[it]) }
        val values = LongArray(linkable.size) { hashes[linkable[it]].toLong() }
        return pairs(values.size) { a, b -> (values[a] xor values[b]).countOneBits() <= MAX_DISTANCE }
            .map { (a, b) -> linkable[a] to linkable[b] }
    }

    private suspend fun embeddingLinks(vectors: List<FloatArray?>): List<Pair<Int, Int>> {
        val present = vectors.indices.filter { vectors[it] != null }
        val values = present.map { vectors[it]!! }
        return pairs(values.size) { a, b -> dot(values[a], values[b]) >= NEAR_DUPLICATE_MIN_COSINE }
            .map { (a, b) -> present[a] to present[b] }
    }

    /**
     * The pairs (i, j), i < j < [count], that are [linked], in the order a loop over i then j finds them.
     * Blocks of rows run on every core: 50 million pairs took seconds on one.
     */
    private suspend inline fun pairs(count: Int, crossinline linked: (Int, Int) -> Boolean): List<Pair<Int, Int>> = coroutineScope {
        (0 until count step ROWS_PER_TASK).map { start ->
            async(Dispatchers.Default) {
                val links = mutableListOf<Pair<Int, Int>>()
                for (i in start until minOf(start + ROWS_PER_TASK, count)) {
                    ensureActive() // the pair loops run for seconds on a large library
                    for (j in (i + 1) until count) {
                        if (linked(i, j)) links += i to j
                    }
                }
                links
            }
        }.awaitAll().flatten()
    }

    private fun components(count: Int, links: List<Pair<Int, Int>>): List<List<Int>> {
        val parent = IntArray(count) { it }
        fun root(i: Int): Int {
            var curr = i
            while (parent[curr] != curr) {
                parent[curr] = parent[parent[curr]]
                curr = parent[curr]
            }
            return curr
        }

        for ((a, b) in links) {
            val ra = root(a)
            val rb = root(b)
            if (ra != rb) {
                parent[ra] = rb
            }
        }

        val groups = LinkedHashMap<Int, MutableList<Int>>()
        for (i in 0 until count) {
            groups.getOrPut(root(i)) { mutableListOf() } += i
        }
        return groups.values.filter { it.size > 1 }
    }

    private class CandidatePreference(
        val index: Int,
        val pixels: Long,
        val bytesPerPixel: Double,
        val hasCameraExif: Boolean,
        val folder: Int,
        val path: String,
    )

    private suspend fun preference(index: Int, image: MediaRef, context: AnalysisContext): CandidatePreference {
        val meta = try {
            context.metadata(image)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            ImageMetadata(0, 0, null)
        }
        val pixels = (meta.width.toLong() * meta.height).coerceAtLeast(1L)
        val folder = folderRank(image.path)
        return CandidatePreference(
            index = index,
            pixels = meta.width.toLong() * meta.height,
            bytesPerPixel = image.size.toDouble() / pixels,
            hasCameraExif = meta.hasCameraExif,
            folder = folder,
            path = image.path,
        )
    }

    private companion object {
        /** Rows of the pair loops in one task: small, so the triangle's long first rows spread over the cores. */
        const val ROWS_PER_TASK = 32

        val PREFERENCE_COMPARATOR = compareBy<CandidatePreference>(
            { -it.pixels },
            { -it.bytesPerPixel },
            { !it.hasCameraExif },
            { it.folder },
            { it.path },
        )
    }
}

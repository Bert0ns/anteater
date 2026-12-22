// PE-Core-T16 image embeddings (docs/design.md §5). Mirrors lab/src/anteater_lab/pe_core.py
// without the text encoder: the app ships the prompts' embeddings instead.
package io.github.bert0ns.anteater.pecore

import androidx.tracing.trace
import io.github.bert0ns.anteater.imaging.Argb
import io.github.bert0ns.anteater.imaging.decode
import io.github.bert0ns.anteater.imaging.orientation
import io.github.bert0ns.anteater.imaging.resampleChannels
import io.github.bert0ns.anteater.pipeline.Embedder
import io.github.bert0ns.anteater.runtime.ModelRuntime
import io.github.bert0ns.anteater.runtime.Tensor
import io.github.bert0ns.anteater.runtime.floatBuffer
import java.io.File
import kotlin.math.exp
import kotlin.math.sqrt

const val MODEL_ID = "pe_core_t16_256"
const val MODEL_VERSION = 1
const val DIMENSIONS = 512
const val INPUT_SIDE = 256

/** CLIP's learned temperature (`logit_scale.exp()` of the checkpoint): turns cosine similarities into softmax logits. */
const val LOGIT_SCALE = 100f
private const val PIXELS = 3 * INPUT_SIDE * INPUT_SIDE

/** Where the build puts the image encoder among the APK's assets (downloadPeCore in build.gradle.kts). */
const val VISION_MODEL_ASSET = "pe_core_t16_256.onnx"

/**
 * Probability of each prompt for an image embedding: softmax over the scaled cosine similarities.
 * Prompts and image embeddings are L2-normalized, so their dot product is the cosine similarity.
 */
fun zeroShot(imageEmbedding: FloatArray, promptEmbeddings: List<FloatArray>): FloatArray {
    val logits = promptEmbeddings.map { prompt ->
        val dot = prompt.indices.fold(0f) { sum, i -> sum + imageEmbedding[i] * prompt[i] }
        LOGIT_SCALE * dot
    }
    val maxLogit = logits.max()
    val weights = logits.map { exp(it - maxLogit) }
    val total = weights.sum()
    return FloatArray(weights.size) { weights[it] / total }
}

/**
 * RGB in [0, 1], CHW: the whole image resized to 256x256 (Pillow's bilinear), as the model was trained, so nothing at the
 * borders is lost. The model normalizes its input itself. Each channel goes through Pillow's steps on its own, which gives
 * the same numbers.
 */
fun preprocess(file: File): FloatArray = trace("PeCore.preprocess") { modelInput(decode(file, INPUT_SIDE), orientation(file)) }

/** [preprocess] for pixels already decoded, turned by the EXIF [orientation], such as a video frame, which comes upright. */
internal fun modelInput(decoded: Argb, orientation: Int = 1): FloatArray {
    val out = FloatArray(PIXELS)
    for ((c, resized) in resampleChannels(decoded, orientation, INPUT_SIDE, INPUT_SIDE).withIndex()) {
        for (y in 0 until INPUT_SIDE) {
            for (x in 0 until INPUT_SIDE) {
                out[(c * INPUT_SIDE + y) * INPUT_SIDE + x] = resized[x, y] / 255f
            }
        }
    }
    return out
}

/** Embeddings are L2-normalized, so a dot product is the cosine similarity. */
class PeCore(loadVision: () -> ModelRuntime) :
    Embedder,
    AutoCloseable {
    override val id = MODEL_ID
    override val version = MODEL_VERSION

    private val vision = lazy(loadVision)

    override fun load() {
        vision.value
    }

    /** Closes the model if it was loaded. */
    override fun close() {
        if (vision.isInitialized()) vision.value.close()
    }

    /** [pixels] are [preprocess] outputs, copied into the one direct buffer ONNX Runtime reads. */
    override fun embedPixels(pixels: List<FloatArray>): List<FloatArray> {
        val batch = floatBuffer(pixels.size * PIXELS)
        val writer = batch.duplicate()
        for (image in pixels) writer.put(image)
        val shape = longArrayOf(pixels.size.toLong(), 3, INPUT_SIDE.toLong(), INPUT_SIDE.toLong())
        val embeds = vision.value.run(mapOf("pixel_values" to Tensor(shape, batch))).getValue("image_embeds").values
        return List(pixels.size) { i -> normalize(FloatArray(DIMENSIONS) { embeds[i * DIMENSIONS + it] }) }
    }

    fun embedImages(files: List<File>): List<FloatArray> = embedPixels(files.map(::preprocess))
}

private fun normalize(vector: FloatArray): FloatArray {
    val norm = sqrt(vector.fold(0f) { sum, x -> sum + x * x })
    return FloatArray(vector.size) { vector[it] / norm }
}

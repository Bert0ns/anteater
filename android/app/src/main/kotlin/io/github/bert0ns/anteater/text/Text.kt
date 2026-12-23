// Text coverage: the share of an image covered by text (docs/design.md §5). Mirrors
// lab/src/anteater_lab/text.py.
//
// PP-OCRv4's text detector (Apache-2.0, 4.7 MB ONNX) gives a probability of text for every pixel;
// the coverage is the share of pixels above TEXT_PROBABILITY. Only detection runs, not
// recognition: whether there is a lot of text matters, not what it says.
package io.github.bert0ns.anteater.text

import androidx.tracing.trace
import io.github.bert0ns.anteater.imaging.decode
import io.github.bert0ns.anteater.imaging.orientation
import io.github.bert0ns.anteater.imaging.resampleChannels
import io.github.bert0ns.anteater.imaging.turnedSize
import io.github.bert0ns.anteater.runtime.ModelRuntime
import io.github.bert0ns.anteater.runtime.OnnxRuntime
import io.github.bert0ns.anteater.runtime.ReopeningRuntime
import io.github.bert0ns.anteater.runtime.Tensor
import io.github.bert0ns.anteater.runtime.floatBuffer
import java.io.File
import kotlin.math.max

/** Longest side fed to the detector, rounded to a multiple of 32 like each side. */
const val INPUT_SIDE = 640
const val TEXT_PROBABILITY = 0.3f
private val MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
private val STD = floatArrayOf(0.229f, 0.224f, 0.225f)

/** Where the build puts the detector among the APK's resources (downloadPpocr in build.gradle.kts). */
const val DETECTOR_RESOURCE = "/ppocr/ch_PP-OCRv4_det_infer.onnx"

/**
 * RGB normalized with ImageNet mean and deviation, shape (1, 3, H, W), H and W multiples of 32
 * with the longest near [INPUT_SIDE]. The channels go through Pillow's steps, the three at once, as in
 * [io.github.bert0ns.anteater.pecore.preprocess]. Each is normalized in its own plane and copied into
 * the direct buffer ONNX Runtime reads, so no other array of the whole input is made.
 */
fun preprocess(file: File): Tensor = trace("Text.preprocess") {
    val decoded = decode(file, INPUT_SIDE)
    val orientation = orientation(file)
    val (width, height) = turnedSize(decoded, orientation)
    val scale = INPUT_SIDE.toDouble() / max(width, height)

    // Math.rint rounds halves to even, as Python's round does.
    fun side(pixels: Int) = max(32, Math.rint(pixels * scale / 32).toInt() * 32)
    val (outW, outH) = side(width) to side(height)
    val out = floatBuffer(3 * outW * outH)
    val writer = out.duplicate()
    for ((c, resized) in resampleChannels(decoded, orientation, outW, outH).withIndex()) {
        val plane = resized.pixels
        for (i in plane.indices) plane[i] = (plane[i] / 255f - MEAN[c]) / STD[c]
        writer.put(plane)
    }
    Tensor(longArrayOf(1, 3, outH.toLong(), outW.toLong()), out)
}

/** The share of pixels above [TEXT_PROBABILITY], counted on the model's output buffer. */
fun textCoverage(file: File, runtime: ModelRuntime = textRuntime): Float {
    val probability = runtime.run(mapOf("x" to preprocess(file))).values.single().values
    val size = probability.limit()
    var text = 0
    for (i in 0 until size) if (probability[i] > TEXT_PROBABILITY) text++
    return text / size.toFloat()
}

/** Shared by every pipeline worker. The scan closes it when it ends, and the next one opens it again. */
internal val textRuntime: ModelRuntime = ReopeningRuntime {
    val stream = object {}.javaClass.getResourceAsStream(DETECTOR_RESOURCE) ?: error("Resource $DETECTOR_RESOURCE not found on classpath")
    // One thread: every pipeline worker runs it at once.
    OnnxRuntime(stream.use { it.readBytes() }, threads = 1, name = "ppocr")
}

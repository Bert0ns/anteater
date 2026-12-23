// FACES protection: images with faces are more likely memories (docs/design.md §6.2). Mirrors
// lab/src/anteater_lab/detectors/faces.py.
//
// YuNet (OpenCV Zoo, MIT license) is a 230 KB ONNX face detector. The build copies the lab's file
// into the app, so both run the same model on ONNX Runtime, like PE-Core. The decoding below
// follows OpenCV's FaceDetectorYN and gives the same boxes.
package io.github.bert0ns.anteater.detectors

import io.github.bert0ns.anteater.imaging.Argb
import io.github.bert0ns.anteater.imaging.Pixels
import io.github.bert0ns.anteater.imaging.resampleChannels
import io.github.bert0ns.anteater.imaging.turnedSize
import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.FrameMeasures
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.Protection
import io.github.bert0ns.anteater.model.Signal
import io.github.bert0ns.anteater.runtime.ModelRuntime
import io.github.bert0ns.anteater.runtime.OnnxRuntime
import io.github.bert0ns.anteater.runtime.ReopeningRuntime
import io.github.bert0ns.anteater.runtime.Tensor
import io.github.bert0ns.anteater.runtime.floatBuffer
import java.nio.FloatBuffer
import java.util.Locale
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Where the build puts the model among the app's resources (copyYuNet in build.gradle.kts). From opencv/opencv_zoo at f12e12798e8314f7c074a6656816c048dcc95b7a. */
private const val MODEL = "/face_detection_yunet_2023mar.onnx"

class FaceDetector(private val injected: ModelRuntime? = null) : Detector {
    override val id = "faces"
    override val version = 1

    /** It emits a protection signal, which is no category to review. */
    override val category: Category? = null

    override val decodeSide = YuNet.INPUT_SIDE
    override val mediaTypes = setOf(MediaType.IMAGE, MediaType.VIDEO)

    /** Of a video. */
    override val usesFrames = true

    private val runtime by lazy { injected ?: faceRuntime }

    override suspend fun analyze(image: MediaRef, context: AnalysisContext): List<Signal> {
        if (image.mediaType == MediaType.VIDEO) return video(context.frameMeasures(image))
        val boxed = YuNet.letterbox(context.pixels(image))
        val faces = YuNet.detect(runtime, boxed.pixels)
        val evidence = mutableMapOf("faces" to faces.size.toString())
        var score = 0f
        if (faces.isNotEmpty()) {
            score = faces.maxOf { it.confidence }
            val area = faces.maxOf { it.width * it.height }
            evidence["largest_face"] = "%.4f".format(Locale.ROOT, area / (boxed.width.toDouble() * boxed.height)) // fraction of the image
        }
        return listOf(Signal(id, version, Protection.FACES, score, evidence))
    }

    /**
     * The mean over the frames of each one's most confident face, 0 for a frame with none: a person in some of the frames protects
     * the video, in all of them protects it more (docs/design.md §5).
     */
    private fun video(frames: List<FrameMeasures>): List<Signal> {
        if (frames.isEmpty()) return emptyList()
        val score = (frames.sumOf { it.faceConfidence } / frames.size).toFloat()
        val evidence = mapOf(
            "faces" to frames.maxOf { it.faces }.toString(),
            "frames_with_faces" to frames.count { it.faces > 0 }.toString(),
            "largest_face" to "%.4f".format(Locale.ROOT, frames.maxOf { it.faceArea }),
        )
        return listOf(Signal(id, version, Protection.FACES, score, evidence))
    }
}

/** YuNet's input and output handling. Boxes use doubles, as the lab's do. */
internal object YuNet {
    const val INPUT_SIDE = 640
    val STRIDES = intArrayOf(8, 16, 32)

    /** Lower than OpenCV's 0.9: a missed face costs more than a protected landscape. */
    private const val MIN_CONFIDENCE = 0.6f
    private const val NMS_OVERLAP = 0.3

    /** BGR float pixels in [0, 255], CHW with a batch of 1, in the direct buffer ONNX Runtime reads, and the image's size in them. */
    class Letterbox(val pixels: FloatBuffer, val width: Int, val height: Int)

    /**
     * The image is scaled so its longest side is 640 px (Pillow's bilinear), then padded with black
     * at the bottom and right.
     */
    fun letterbox(pixels: Pixels): Letterbox = letterbox(pixels.decode(INPUT_SIDE), pixels.orientation)

    /** The letterbox of pixels already decoded, before their EXIF [orientation]. */
    fun letterbox(decoded: Argb, orientation: Int): Letterbox {
        val (turnedW, turnedH) = turnedSize(decoded, orientation)
        val scale = INPUT_SIDE.toDouble() / max(turnedW, turnedH)
        // Math.rint rounds halves to even, as Python's round does.
        val width = max(1, Math.rint(turnedW * scale).toInt())
        val height = max(1, Math.rint(turnedH * scale).toInt())
        val (red, green, blue) = resampleChannels(decoded, orientation, width, height)
        val canvas = floatBuffer(3 * INPUT_SIDE * INPUT_SIDE)
        // Written in order, row by row: the black padding is written too, since the writer cannot skip it.
        val writer = canvas.duplicate()
        val black = FloatArray(INPUT_SIDE)
        for (plane in listOf(blue, green, red)) {
            for (y in 0 until height) writer.put(plane.pixels, y * width, width).put(black, 0, INPUT_SIDE - width)
            repeat(INPUT_SIDE - height) { writer.put(black) }
        }
        return Letterbox(canvas, width, height)
    }

    /** A face in input pixels. */
    class Face(val confidence: Float, val x: Double, val y: Double, val width: Double, val height: Double)

    /** Faces above [MIN_CONFIDENCE] after non-maximum suppression, most confident first. */
    fun detect(runtime: ModelRuntime, pixels: FloatBuffer): List<Face> {
        val shape = longArrayOf(1, 3, INPUT_SIDE.toLong(), INPUT_SIDE.toLong())
        val outputs = runtime.run(mapOf("input" to Tensor(shape, pixels)))
        val candidates = mutableListOf<Face>()
        for (stride in STRIDES) {
            val cells = INPUT_SIDE / stride
            val cls = outputs.getValue("cls_$stride").values
            val obj = outputs.getValue("obj_$stride").values
            val bbox = outputs.getValue("bbox_$stride").values
            for (i in 0 until cells * cells) {
                val score = sqrt(cls[i].coerceIn(0f, 1f) * obj[i].coerceIn(0f, 1f))
                if (score < MIN_CONFIDENCE) continue
                val cx = (i % cells + bbox[i * 4].toDouble()) * stride
                val cy = (i / cells + bbox[i * 4 + 1].toDouble()) * stride
                val w = (exp(bbox[i * 4 + 2]) * stride).toDouble()
                val h = (exp(bbox[i * 4 + 3]) * stride).toDouble()
                candidates += Face(score, cx - w / 2, cy - h / 2, w, h)
            }
        }
        val kept = mutableListOf<Face>()
        for (face in candidates.sortedByDescending { it.confidence }) {
            if (kept.all { overlap(face, it) <= NMS_OVERLAP }) kept += face
        }
        return kept
    }

    /** Intersection over union of two boxes. */
    private fun overlap(a: Face, b: Face): Double {
        val w = min(a.x + a.width, b.x + b.width) - max(a.x, b.x)
        val h = min(a.y + a.height, b.y + b.height) - max(a.y, b.y)
        val intersection = max(0.0, w) * max(0.0, h)
        return intersection / (a.width * a.height + b.width * b.height - intersection)
    }
}

/**
 * Shared by every pipeline worker. The scan closes it when it ends, and the next one opens it again. One thread, as the
 * lab's: they all run the detector at once.
 */
internal val faceRuntime: ModelRuntime = ReopeningRuntime {
    val stream = object {}.javaClass.getResourceAsStream(MODEL) ?: error("Resource $MODEL not found on classpath")
    OnnxRuntime(stream.use { it.readBytes() }, threads = 1, name = "yunet")
}

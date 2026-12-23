// ModelRuntime: on-device ML models behind one interface (docs/design.md §7). Mirrors
// lab/src/anteater_lab/runtime.py: both run the same ONNX files, so both compute the same outputs.
package io.github.bert0ns.anteater.runtime

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtLoggingLevel
import ai.onnxruntime.OrtSession
import androidx.tracing.trace
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Float values in row-major order, from index 0 to the buffer's limit, with their shape. ONNX Runtime reads
 * an input from a [floatBuffer] in place, and copies any other buffer into one first.
 */
class Tensor(val shape: LongArray, val values: FloatBuffer) {
    constructor(shape: LongArray, values: FloatArray) : this(shape, FloatBuffer.wrap(values))
}

/**
 * A direct buffer of [size] floats in native order, all 0, which ONNX Runtime reads without a copy. A
 * preprocessing step writes into it with bulk puts on a [FloatBuffer.duplicate], so the tensor's own buffer
 * stays at position 0, where ONNX Runtime starts reading. The bulk puts at an index need API 35.
 */
fun floatBuffer(size: Int): FloatBuffer = ByteBuffer.allocateDirect(size * Float.SIZE_BYTES).order(ByteOrder.nativeOrder()).asFloatBuffer()

interface ModelRuntime : AutoCloseable {
    fun run(inputs: Map<String, Tensor>): Map<String, Tensor>

    /** Frees what the model holds. A runtime with nothing to free keeps this empty one. */
    override fun close() {}
}

/**
 * Runs [current] until one of its runs fails, then the runtime [fallback] builds, for that run and every
 * later one. A GPU can fail after its session was created: shaders compile, buffers are allocated and a
 * device can be lost during a run, and without this every later batch of the scan would fail the same way.
 * Not thread-safe: the scan runs one batch at a time.
 */
class FallbackRuntime(private var current: ModelRuntime, private var fallback: (() -> ModelRuntime)?) : ModelRuntime {
    override fun run(inputs: Map<String, Tensor>): Map<String, Tensor> = try {
        current.run(inputs)
    } catch (error: OrtException) {
        val build = fallback ?: throw error
        fallback = null
        // Built before the failed runtime is closed, so a fallback that cannot be built leaves an open runtime to fail and close.
        val next = build()
        runCatching { current.close() } // a lost device may fail to close as well
        current = next
        current.run(inputs)
    }

    override fun close() = current.close()
}

/**
 * Opens the runtime [open] builds on the first run, and again on the first one after a [close], so a model shared by the
 * whole process gives its memory back between two scans (docs/design.md §5). Runs can go on in parallel. [close] does
 * not wait for them, so call it only once they have ended: a session closed under a run crashes the process.
 */
class ReopeningRuntime(private val open: () -> ModelRuntime) : ModelRuntime {
    private var current: ModelRuntime? = null

    internal val isOpen: Boolean @Synchronized get() = current != null

    override fun run(inputs: Map<String, Tensor>): Map<String, Tensor> = opened().run(inputs)

    @Synchronized
    private fun opened() = current ?: open().also { current = it }

    @Synchronized
    override fun close() {
        current?.close()
        current = null
    }
}

/**
 * ONNX Runtime on the CPU, with ONNX Runtime's default thread count unless [threads] says otherwise.
 * With [gpu] it runs on the GPU through WebGPU, or on the CPU when the build or the phone has no WebGPU.
 * [name] is the model's short name, for the trace section of each run (`Onnx.run.<name>`).
 */
class OnnxRuntime(model: ByteArray, threads: Int? = null, gpu: Boolean = false, name: String = "model") : ModelRuntime {
    private val section = "Onnx.run.$name"

    // ONNX Runtime's own telemetry is on by default. The manifest already leaves it no network and no HTTP client.
    private val environment = OrtEnvironment.getEnvironment().apply { setTelemetry(false) }
    private val session = if (gpu) {
        try {
            createSession(model, threads, gpu = true)
        } catch (_: OrtException) {
            createSession(model, threads, gpu = false)
        }
    } else {
        createSession(model, threads, gpu = false)
    }

    private fun createSession(model: ByteArray, threads: Int?, gpu: Boolean) = OrtSession.SessionOptions().use { options ->
        options.setSessionLogLevel(OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR) // warnings about unused initializers are noise
        threads?.let(options::setIntraOpNumThreads)
        if (gpu) options.addWebGPU(emptyMap())
        environment.createSession(model, options)
    }

    override fun run(inputs: Map<String, Tensor>): Map<String, Tensor> = trace(section) {
        val tensors = LinkedHashMap<String, OnnxTensor>()
        try {
            for ((name, tensor) in inputs) tensors[name] = OnnxTensor.createTensor(environment, tensor.values, tensor.shape)
            session.run(tensors).use { result ->
                result.associate { (name, value) ->
                    val tensor = value as OnnxTensor
                    // floatBuffer is already a copy on the Java heap, so it outlives the result and needs no copy of its own.
                    name to Tensor(tensor.info.shape, tensor.floatBuffer)
                }
            }
        } finally {
            tensors.values.forEach { it.close() }
        }
    }

    /** The session holds the model in native memory, so it is closed and not left to the garbage collector. */
    override fun close() = session.close()
}

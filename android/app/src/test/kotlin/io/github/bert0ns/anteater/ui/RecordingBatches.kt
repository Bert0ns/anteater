package io.github.bert0ns.anteater.ui

import io.github.bert0ns.anteater.compress.Batch
import io.github.bert0ns.anteater.compress.BatchResult
import io.github.bert0ns.anteater.compress.BatchSchedule
import io.github.bert0ns.anteater.compress.BatchState
import io.github.bert0ns.anteater.compress.CompressionLevel
import io.github.bert0ns.anteater.compress.FrameRateCap
import io.github.bert0ns.anteater.compress.ResolutionCap
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Keeps what the screen asks of the queue of batches. Most tests show one batch, through [mutableState]. */
class RecordingBatches(initial: BatchState? = null) : CompressBatches {
    val list = MutableStateFlow<List<Batch>>(emptyList())
    override val state: StateFlow<List<Batch>> = list

    /** The one batch's state, or null for an empty queue: setting it shows that one batch. */
    inner class One {
        var value: BatchState?
            get() = list.value.singleOrNull()?.state
            set(state) {
                list.value = listOfNotNull(state?.let { Batch(1, (it as? BatchState.Finished)?.result?.mediaType ?: MediaType.IMAGE, it) })
            }
    }

    val mutableState = One()

    init {
        mutableState.value = initial
    }

    val started = mutableListOf<Pair<List<String>, CompressionLevel>>()
    val startedVideos = mutableListOf<Triple<List<String>, ResolutionCap, FrameRateCap>>()
    var pauses = 0
    var resumes = 0
    var ends = 0
    var startNows = 0
    var cancels = 0
    val dismissed = mutableListOf<Long>()

    /** The paths the batches hold, which the list leaves out. */
    var held: Set<String> = emptySet()

    /** The schedule of each batch started for later, and of each paused one scheduled to resume. */
    val scheduled = mutableListOf<BatchSchedule>()
    val scheduledResumes = mutableListOf<BatchSchedule>()
    val undone = mutableListOf<BatchResult>()
    var stayed: List<MediaRef> = emptyList()

    /** Holds an undo until the test lets it go, as a running scan does. */
    var undoGate: CompletableDeferred<Unit>? = null

    override fun start(paths: List<String>, level: CompressionLevel, schedule: BatchSchedule?): Boolean {
        started += paths to level
        schedule?.let { scheduled += it }
        return true
    }

    override fun startVideos(paths: List<String>, resolution: ResolutionCap, frameRate: FrameRateCap, schedule: BatchSchedule?): Boolean {
        startedVideos += Triple(paths, resolution, frameRate)
        schedule?.let { scheduled += it }
        return true
    }

    override fun schedule(id: Long, schedule: BatchSchedule) {
        scheduledResumes += schedule
    }

    override fun startNow(id: Long) {
        startNows++
    }

    override fun cancelSchedule(id: Long) {
        cancels++
    }

    override fun pause(id: Long) {
        pauses++
    }

    override fun resume(id: Long) {
        resumes++
    }

    override fun end(id: Long) {
        ends++
    }

    override fun dismiss(id: Long) {
        dismissed += id
        list.value = list.value.filterNot { it.id == id }
    }

    override suspend fun undo(result: BatchResult): List<MediaRef> {
        undone += result
        undoGate?.await()
        list.value = list.value.filterNot { (it.state as? BatchState.Finished)?.result == result }
        return stayed
    }

    override fun held() = held
}

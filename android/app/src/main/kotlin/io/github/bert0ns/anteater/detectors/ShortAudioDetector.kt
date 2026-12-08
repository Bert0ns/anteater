// SHORT_AUDIO: voice notes and other audio too short to say much (docs/design.md §5). Mirrors
// lab/src/anteater_lab/detectors/short_audio.py.
package io.github.bert0ns.anteater.detectors

import io.github.bert0ns.anteater.model.Category
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import io.github.bert0ns.anteater.model.Signal
import java.io.File

/** Reads the duration the scan stored and the path alone, so age plays no part (D5). */
class ShortAudioDetector : Detector {
    override val id = "short_audio"
    override val version = 1
    override val category = Category.SHORT_AUDIO
    override val mediaTypes = setOf(MediaType.AUDIO)
    override val readsFileOnly = true

    // lowercase() ignores the phone's locale, so RINGTONES matches on a Turkish phone too.
    override fun accepts(media: MediaRef): Boolean = generateSequence(File(media.path).parentFile) { it.parentFile }.none { it.name.lowercase() in FOLDERS }

    override suspend fun analyze(image: MediaRef, context: AnalysisContext): List<Signal> {
        if (!accepts(image)) return emptyList()
        val duration = context.duration(image)
        if (duration == null || duration !in 1L until SHORT_AUDIO_MAX_MS) return emptyList()
        val score = 1f - duration.toFloat() / SHORT_AUDIO_FADE_MS
        return listOf(Signal(id, version, Category.SHORT_AUDIO, score, mapOf("duration_ms" to duration.toString())))
    }

    companion object {
        /**
         * Audio this long or longer gets no signal: the maintainer's cut, picked over the duration bands of the phone's 24,021 audio
         * files instead of from labels (docs/design.md §5).
         */
        const val SHORT_AUDIO_MAX_MS = 4500

        /**
         * The score is 1 - duration / this, so it falls from 1 to 0.5 just before the cut and the default threshold of 0.5 keeps every
         * signal. A preset that asks for more takes only the shorter ones.
         */
        const val SHORT_AUDIO_FADE_MS = 9000

        /** Lowercase. A folder of any of these names, wherever it is, holds the phone's own sounds. */
        const val EXCLUDED_FOLDERS = "ringtones notifications alarms"
        private val FOLDERS = EXCLUDED_FOLDERS.split(" ").toSet()
    }
}

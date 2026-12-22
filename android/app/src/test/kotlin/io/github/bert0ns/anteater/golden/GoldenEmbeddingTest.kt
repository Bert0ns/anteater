package io.github.bert0ns.anteater.golden

import io.github.bert0ns.anteater.pecore.PeCore
import io.github.bert0ns.anteater.pecore.VISION_MODEL_ASSET
import io.github.bert0ns.anteater.runtime.OnnxRuntime
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** PE-Core-T16 embeddings of the golden fixtures, decoded by Android, against the lab's. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GoldenEmbeddingTest {
    @Test
    fun `embeddings match the lab's`() {
        val model = PeCore { OnnxRuntime(File("build/generated/pecore", VISION_MODEL_ASSET).readBytes(), gpu = true) }
        val embeddings = model.embedImages(Golden.images.map { File(it.image.path) })

        for ((expected, got) in Golden.images.zip(embeddings)) {
            val cosine = expected.embedding.zip(got) { a, b -> a * b }.sum()
            assertTrue("${expected.relative}: cosine $cosine", cosine >= MIN_COSINE)
        }
    }

    private companion object {
        const val MIN_COSINE = 0.999f
    }
}

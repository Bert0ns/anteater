package io.github.bert0ns.anteater.hashing

import android.graphics.Bitmap
import io.github.bert0ns.anteater.imaging.Gray
import io.github.bert0ns.anteater.imaging.TestImage
import io.github.bert0ns.anteater.model.toMediaRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HashingTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun distance(a: ULong, b: ULong): Int = (a xor b).countOneBits()

    private fun phash(image: TestImage, name: String, format: Bitmap.CompressFormat = Bitmap.CompressFormat.JPEG): ULong {
        val file = File(folder.root, name)
        image.save(file, format)
        return perceptualHash(file.toMediaRef())
    }

    @Test
    fun `content hash depends on every byte`() {
        val a = File(folder.root, "a").apply { writeBytes(ByteArray(3_000_000) { 'x'.code.toByte() }) }
        val b = File(folder.root, "b").apply { writeBytes(ByteArray(3_000_000) { 'x'.code.toByte() }) }
        val c = File(folder.root, "c").apply {
            val bytes = ByteArray(3_000_000) { 'x'.code.toByte() }
            bytes[bytes.lastIndex] = 'y'.code.toByte()
            writeBytes(bytes)
        }

        val ha = contentHash(a.toMediaRef())
        val hb = contentHash(b.toMediaRef())
        val hc = contentHash(c.toMediaRef())

        assertEquals(ha, hb)
        assertNotEquals(ha, hc)
    }

    // Digests from the lab (xxhash.xxh3_64_hexdigest): stored hashes must survive a library update. The
    // lengths take each of XXH3's code paths, and the last one is read in three chunks.
    @Test
    fun `content hash is the lab's xxh3`() {
        val expected = mapOf(
            0 to "2d06800538d394c2",
            3 to "3698b80191e625f9",
            8 to "60e1baa91347a1f2",
            16 to "f9fbd0260ba978df",
            128 to "31ccf8dec850d035",
            240 to "e315d53d5129eede",
            241 to "18773c512b008a63",
            1024 to "f1c18c411ad4114c",
            3_000_000 to "a286ac6e7459d3d4",
        )
        for ((size, hash) in expected) {
            val file = File(folder.root, "$size").apply { writeBytes(ByteArray(size) { (it * 31 + it / 251).toByte() }) }
            assertEquals("$size bytes", hash, contentHash(file.toMediaRef()))
        }
    }

    @Test
    fun `perceptual hash survives recompression and light blur`() {
        val scene = TestImage.texture(800, 600, seed = 1)
        val original = phash(scene, "a.jpg", Bitmap.CompressFormat.JPEG)
        val png = phash(scene, "a.png", Bitmap.CompressFormat.PNG)
        val blur = phash(scene.blurred(2), "blur.jpg", Bitmap.CompressFormat.JPEG)

        assertTrue(distance(original, png) <= 4)
        assertTrue(distance(original, blur) <= 4)
    }

    @Test
    fun `perceptual hash tells different images apart`() {
        val hashes = (0 until 5).map { seed ->
            phash(TestImage.texture(800, 600, seed = seed), "$seed.jpg")
        }

        val minDistance = hashes.indices.flatMap { i ->
            ((i + 1) until hashes.size).map { j -> distance(hashes[i], hashes[j]) }
        }.minOrNull() ?: 0

        assertTrue("min distance was $minDistance", minDistance > 16)
    }

    @Test
    fun `a first frame with little contrast hashes as a flat one`() {
        // Halves a gray level apart by twice the contrast, at the hash's own size, so its resize leaves them as they are.
        fun frame(contrast: Double) = Gray(PHASH_SIZE, PHASH_SIZE, FloatArray(PHASH_SIZE * PHASH_SIZE) { i -> (100 + if (i % PHASH_SIZE < PHASH_SIZE / 2) contrast else -contrast).toFloat() })

        assertFalse(isFlatHash(firstFrameHash(frame(FIRST_FRAME_MIN_CONTRAST + 0.5))))
        assertEquals(0uL, firstFrameHash(frame(FIRST_FRAME_MIN_CONTRAST - 0.5)))
    }
}

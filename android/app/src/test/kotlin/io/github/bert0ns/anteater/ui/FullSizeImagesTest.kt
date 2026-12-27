package io.github.bert0ns.anteater.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import coil3.BitmapImage
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.memory.MemoryCache
import coil3.request.SuccessResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class FullSizeImagesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val tiles get() = SingletonImageLoader.get(context).memoryCache!!

    @Before
    fun emptyCache() = tiles.clear()

    @Test
    fun `a scaled off-center crop aligns after decoding the JPEG thumbnails`() {
        val random = kotlin.random.Random(718)
        val texture = Bitmap.createBitmap(IntArray(40 * 32) { Color.rgb(random.nextInt(256), random.nextInt(256), random.nextInt(256)) }, 40, 32, Bitmap.Config.ARGB_8888)
        val full = Bitmap.createScaledBitmap(texture, 1000, 800, true)
        val crop = Bitmap.createScaledBitmap(Bitmap.createBitmap(full, 155, 40, 720, 740), 360, 370, true)
        fun save(name: String, bitmap: Bitmap) = File(folder.root, name).apply {
            outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        }
        val geometry = photoGeometry(save("copy.jpg", crop), save("best.jpg", full))
        val box = geometry.second.box
        assertEquals(.155f, box.left, .02f)
        assertEquals(.05f, box.top, .02f)
        assertEquals(.72f, box.width, .02f)
        assertEquals(.925f, box.height, .02f)
    }

    private fun photo(name: String, width: Int = 400, height: Int = 300): File {
        val bitmap = Bitmap.createBitmap(IntArray(width * height) { Color.rgb(it % 256, it / 256 % 256, 7) }, width, height, Bitmap.Config.ARGB_8888)
        return File(folder.root, name).apply { outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
    }

    private fun store(file: File) = tiles.set(tileMemoryKey(file), MemoryCache.Value(Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888).asImage()))

    @Test
    fun `a tile's key is its path, length and time, so an edited or compressed file is another tile`() {
        val file = photo("a.jpg")
        val key = tileMemoryKey(file)
        assertNotEquals(key, tileMemoryKey(photo("b.jpg")))
        file.setLastModified(file.lastModified() + 5000)
        assertNotEquals(key, tileMemoryKey(file))
        // A compressed copy keeps the path and the time (Compressor) and only its length changes.
        val time = file.lastModified()
        val before = tileMemoryKey(file)
        file.appendBytes(ByteArray(10))
        file.setLastModified(time)
        assertNotEquals(before, tileMemoryKey(file))
    }

    @Test
    fun `a grid tile is stored in the memory cache under its key, and a full size image is not`() {
        val file = photo("a.jpg")
        val loader = ImageLoader.Builder(context).build()
        runBlocking { loader.execute(fileRequest(context, file, "Storage.tile", tile = true)) }
        assertNotNull(loader.memoryCache!![tileMemoryKey(file)])
        loader.memoryCache!!.clear()
        runBlocking { loader.execute(fileRequest(context, file, "FullSize.image", tile = false)) }
        assertNull(loader.memoryCache!![tileMemoryKey(file)])
    }

    @Test
    fun `the placeholder is the tile the memory cache holds, and none once the file changed or the tile is gone`() {
        val file = photo("a.jpg")
        assertNull(tilePlaceholder(context, file))
        store(file)
        assertNotNull(tilePlaceholder(context, file))
        assertNull(tilePlaceholder(context, photo("other.jpg")))
        file.setLastModified(file.lastModified() + 5000)
        assertNull(tilePlaceholder(context, file))
        file.setLastModified(file.lastModified() - 5000)
        tiles.clear()
        assertNull(tilePlaceholder(context, file))
        assertEquals(0, tiles.size)
    }

    @Test
    fun `a full size image goes to the cache of its own loader and leaves the grid's tiles alone`() {
        val file = photo("a.jpg")
        store(file)
        val before = tiles.keys.toSet()
        val loader = FullSizeLoader.get(context)
        assertNotSame(tiles, loader.memoryCache)
        assertEquals(FullSizeLoader.MAX_BYTES, loader.memoryCache!!.maxSize)
        runBlocking { loader.execute(baseRequest(context, file, previewCacheKey(file), "TiledImage.base")) }
        runBlocking { loader.execute(fileRequest(context, file, "FullSize.image", tile = false)) }
        assertEquals(before, tiles.keys)
        assertNotNull(loader.memoryCache!![MemoryCache.Key(previewCacheKey(file))])
        FullSizeLoader.clear()
        assertEquals(0, loader.memoryCache!!.size)
        assertEquals(before, tiles.keys)
    }

    @Test
    fun `a prefetched base image is the one the view finds in the cache`() {
        val file = photo("next.jpg", 3000, 2000)
        val loader = FullSizeLoader.get(context)
        FullSizeLoader.clear()
        runBlocking { loader.execute(prefetchRequest(context, file)) }
        val result = runBlocking { loader.execute(baseRequest(context, file, previewCacheKey(file), "TiledImage.base")) } as SuccessResult
        assertEquals(DataSource.MEMORY_CACHE, result.dataSource)
        assertEquals(2048, (result.image as BitmapImage).bitmap.width)
    }

    @Test
    fun `a prefetch still loading is not started again, and closing the view stops it`() {
        val file = photo("next.jpg", 3000, 2000)
        FullSizeLoader.clear()
        val first = FullSizeLoader.prefetch(context, file)
        assertTrue(FullSizeLoader.prefetching(file))
        assertSame(first, FullSizeLoader.prefetch(context, file))
        FullSizeLoader.clear()
        assertFalse(FullSizeLoader.prefetching(file))
        assertTrue(first.isDisposed)
    }
}

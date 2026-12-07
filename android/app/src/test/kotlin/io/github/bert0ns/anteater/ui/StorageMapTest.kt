package io.github.bert0ns.anteater.ui

import io.github.bert0ns.anteater.files.FileKind
import io.github.bert0ns.anteater.index.FileTotal
import io.github.bert0ns.anteater.model.MediaRef
import io.github.bert0ns.anteater.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageMapTest {
    private val bounds = MapRect(0.0, 0.0, 100.0, 100.0)

    private fun ref(path: String, size: Long) = MediaRef(path, size, 0L)

    @Test
    fun `a folder counts its videos with the images and keeps their size apart`() {
        val tree = buildFolderTree(
            listOf(
                ref("/sd/DCIM/a.jpg", 1000L),
                MediaRef("/sd/DCIM/v.mp4", 9000L, 0L, MediaType.VIDEO),
                MediaRef("/sd/DCIM/Trips/w.mp4", 5000L, 0L, MediaType.VIDEO),
                ref("/sd/DCIM/Trips/b.jpg", 2000L),
            ),
        )

        assertEquals(17_000L, tree.size)
        assertEquals(4, tree.count)
        assertEquals(14_000L, tree.videoSize)
        assertEquals(2, tree.videoCount)
        assertEquals(10_000L, tree.directSize)
        assertEquals(9_000L, tree.directVideoSize)
        assertEquals(1, tree.directVideoCount)
        val trips = tree.children.single()
        assertEquals(5_000L, trips.videoSize)
        assertEquals(1, trips.videoCount)
    }

    @Test
    fun `a folder counts its other files with the images and keeps their size apart`() {
        val tree = buildFolderTree(
            listOf(ref("/sd/DCIM/a.jpg", 1000L)),
            listOf(
                FileTotal("/sd/DCIM", FileKind.DOCUMENT, 2, 300L),
                FileTotal("/sd/DCIM", FileKind.ARCHIVE, 1, 200L),
                FileTotal("/sd/DCIM/Trips", FileKind.AUDIO, 3, 50L),
            ),
        )

        assertEquals(1_550L, tree.size)
        assertEquals(7, tree.count)
        assertEquals(550L, tree.fileSize)
        assertEquals(6, tree.fileCount)
        assertEquals(500L, tree.directFileSize)
        assertEquals(3, tree.directFileCount)
        val trips = tree.children.single()
        assertEquals(50L, trips.fileSize)
        assertEquals(3, trips.fileCount)
    }

    @Test
    fun `a map of other files alone is not empty`() {
        val tree = buildFolderTree(emptyList(), listOf(FileTotal("/sd/Download", FileKind.DOCUMENT, 2, 300L)))

        assertEquals("/sd/Download", tree.path)
        assertEquals(2, tree.count)
    }

    @Test
    fun `squarify empty weights returns empty list`() {
        assertEquals(emptyList<MapRect>(), squarify(emptyList(), bounds))
    }

    @Test
    fun `squarify single weight fills bounds`() {
        val rects = squarify(listOf(10.0), bounds)
        assertEquals(1, rects.size)
        assertEquals(0.0, rects[0].left, 1e-6)
        assertEquals(0.0, rects[0].top, 1e-6)
        assertEquals(100.0, rects[0].width, 1e-6)
        assertEquals(100.0, rects[0].height, 1e-6)
    }

    @Test
    fun `squarify areas are proportional to weights`() {
        val weights = listOf(6.0, 6.0, 4.0, 3.0, 2.0, 2.0, 1.0)
        val rects = squarify(weights, bounds)
        assertEquals(weights.size, rects.size)

        val totalWeight = weights.sum()
        val totalArea = bounds.area
        for (i in weights.indices) {
            val expectedArea = totalArea * (weights[i] / totalWeight)
            assertEquals(expectedArea, rects[i].area, 1e-4)
        }
    }

    @Test
    fun `squarify rectangles stay inside bounds`() {
        val weights = listOf(10.0, 20.0, 30.0, 40.0)
        val rects = squarify(weights, bounds)
        for (r in rects) {
            assertTrue(r.left >= bounds.left - 1e-6)
            assertTrue(r.top >= bounds.top - 1e-6)
            assertTrue(r.right <= bounds.right + 1e-6)
            assertTrue(r.bottom <= bounds.bottom + 1e-6)
        }
    }

    @Test
    fun `squarify rectangles do not overlap`() {
        val weights = listOf(10.0, 20.0, 30.0, 40.0)
        val rects = squarify(weights, bounds)
        for (i in 0 until rects.size) {
            for (j in i + 1 until rects.size) {
                val a = rects[i]
                val b = rects[j]
                val horizontalOverlap = maxOf(0.0, minOf(a.right, b.right) - maxOf(a.left, b.left))
                val verticalOverlap = maxOf(0.0, minOf(a.bottom, b.bottom) - maxOf(a.top, b.top))
                val overlapArea = horizontalOverlap * verticalOverlap
                assertTrue(overlapArea < 1e-4)
            }
        }
    }

    @Test
    fun `squarify zero and positive weights`() {
        val weights = listOf(10.0, 0.0, 20.0, 0.0)
        val rects = squarify(weights, bounds)
        assertEquals(4, rects.size)
        assertEquals(0.0, rects[1].area, 1e-6)
        assertEquals(0.0, rects[3].area, 1e-6)
        assertEquals(10000.0 * (10.0 / 30.0), rects[0].area, 1e-4)
        assertEquals(10000.0 * (20.0 / 30.0), rects[2].area, 1e-4)
    }

    @Test
    fun `folder tree sums sizes and counts`() {
        val images = listOf(
            ref("/storage/emulated/0/DCIM/Camera/IMG_001.jpg", 1000L),
            ref("/storage/emulated/0/DCIM/Camera/IMG_002.jpg", 2000L),
            ref("/storage/emulated/0/DCIM/Screenshots/Screenshot_1.png", 500L),
            ref("/storage/emulated/0/Pictures/vacation.jpg", 4000L),
            ref("/storage/emulated/0/Pictures/Sub/photo.jpg", 1500L),
        )
        val tree = buildFolderTree(images)

        assertEquals("0", tree.name)
        assertEquals("/storage/emulated/0", tree.path)
        assertEquals(9000L, tree.size)
        assertEquals(5, tree.count)
        assertEquals(2, tree.children.size)

        val pictures = tree.children[0]
        val dcim = tree.children[1]

        assertEquals("Pictures", pictures.name)
        assertEquals(5500L, pictures.size)
        assertEquals(2, pictures.count)
        assertEquals(4000L, pictures.directSize)
        assertEquals(1, pictures.directCount)
        assertEquals(1, pictures.children.size)
        assertEquals("Sub", pictures.children[0].name)
        assertEquals(1500L, pictures.children[0].size)
        assertEquals(1, pictures.children[0].count)

        assertEquals("DCIM", dcim.name)
        assertEquals(3500L, dcim.size)
        assertEquals(3, dcim.count)
        assertEquals(0L, dcim.directSize)
        assertEquals(0, dcim.directCount)
        assertEquals(2, dcim.children.size)
        assertEquals("Camera", dcim.children[0].name)
        assertEquals(3000L, dcim.children[0].size)
        assertEquals(2, dcim.children[0].count)
        assertEquals("Screenshots", dcim.children[1].name)
        assertEquals(500L, dcim.children[1].size)
        assertEquals(1, dcim.children[1].count)
    }

    @Test
    fun `folder tree with empty image list`() {
        val tree = buildFolderTree(emptyList())
        assertEquals(0L, tree.size)
        assertEquals(0, tree.count)
        assertTrue(tree.children.isEmpty())
    }

    @Test
    fun `rect contains point`() {
        val r = MapRect(10.0, 20.0, 50.0, 40.0)
        assertTrue(r.contains(10.0, 20.0))
        assertTrue(r.contains(30.0, 40.0))
        assertTrue(r.contains(60.0, 60.0))
        assertFalse(r.contains(9.9, 20.0))
        assertFalse(r.contains(60.1, 40.0))
    }

    @Test
    fun `layoutTreemap recursive blocks and hues`() {
        val images = listOf(
            ref("/DCIM/Camera/IMG_001.jpg", 3000L),
            ref("/DCIM/Screenshots/scr.png", 1000L),
            ref("/Pictures/vacation.jpg", 6000L),
        )
        val tree = buildFolderTree(images)
        val blocks = layoutTreemap(tree, bounds, gap = 1.0, minSize = 2.0)
        assertTrue(blocks.isNotEmpty())

        val dcimBlocks = blocks.filter { it.folder.name == "DCIM" || it.folder.path.contains("DCIM") }
        val picBlocks = blocks.filter { it.folder.name == "Pictures" || it.folder.path.contains("Pictures") }

        assertTrue(dcimBlocks.isNotEmpty())
        assertTrue(picBlocks.isNotEmpty())
        // Top level folders have different hues
        val dcimHue = dcimBlocks.first().hue
        val picHue = picBlocks.first().hue
        assertTrue(dcimHue != picHue)
    }

    @Test
    fun `largest child inherits the hue of its parent`() {
        assertEquals(200f, childHue(200f, rank = 0), 0.001f)
    }

    @Test
    fun `other children get other hues around the parent`() {
        val hues = (0..5).map { childHue(350f, it) }
        assertEquals(hues.size, hues.toSet().size)
        assertTrue(hues.all { it in 0f..360f })
    }

    @Test
    fun `largest top-level block takes the base hue`() {
        val tree = buildFolderTree(
            listOf(
                ref("/Big/a.jpg", 9000L),
                ref("/Small/b.jpg", 1000L),
            ),
        )
        val blocks = layoutTreemap(tree, bounds, gap = 1.0, minSize = 2.0, baseHue = 123f)
        assertEquals(123f, blocks.first { it.folder.name == "Big" }.hue, 0.001f)
        assertTrue(blocks.first { it.folder.name == "Small" }.hue != 123f)
    }

    @Test
    fun `a folder keeps its hue when zooming into it`() {
        val tree = buildFolderTree(
            listOf(
                ref("/A/x.jpg", 9000L),
                ref("/B/Big/y.jpg", 3000L),
                ref("/B/Small/z.jpg", 1000L),
            ),
        )
        val b = tree.children.first { it.name == "B" }
        val hueOfBInRoot = layoutTreemap(tree, bounds, gap = 1.0, minSize = 2.0)
            .first { it.folder == b }.hue

        val inB = layoutTreemap(b, bounds, gap = 1.0, minSize = 2.0, baseHue = trailHue(listOf(tree, b)))
        assertEquals(hueOfBInRoot, inB.first { it.folder.name == "Big" }.hue, 0.001f)
    }

    @Test
    fun `a folder keeps its hue through three levels of zoom`() {
        val tree = buildFolderTree(
            listOf(
                ref("/A/x.jpg", 20_000L),
                ref("/B/D/d.jpg", 5000L),
                ref("/B/C/Big/y.jpg", 3000L),
                ref("/B/C/Small/z.jpg", 1000L),
            ),
        )
        val b = tree.children.first { it.name == "B" }
        val c = b.children.first { it.name == "C" }
        // B is the second child of the root and C the second child of B.
        val hueOfB = childHue(ROOT_HUE, 1)
        val hueOfC = childHue(hueOfB, 1)
        assertEquals(hueOfB, trailHue(listOf(tree, b)), 0.001f)
        assertEquals(hueOfC, trailHue(listOf(tree, b, c)), 0.001f)

        val inB = layoutTreemap(b, bounds, gap = 1.0, minSize = 2.0, baseHue = trailHue(listOf(tree, b)))
        assertEquals(hueOfC, inB.first { it.folder == c }.hue, 0.001f)

        val inC = layoutTreemap(c, bounds, gap = 1.0, minSize = 2.0, baseHue = trailHue(listOf(tree, b, c)))
        val big = inC.first { it.folder.name == "Big" }
        val small = inC.first { it.folder.name == "Small" }
        assertEquals(hueOfC, big.hue, 0.001f)
        assertEquals(childHue(hueOfC, 1), small.hue, 0.001f)
        assertTrue(small.hue != big.hue)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `a trail with a folder that is not a child of the previous one fails`() {
        val tree = buildFolderTree(listOf(ref("/A/x.jpg", 1L), ref("/B/y.jpg", 1L)))
        trailHue(listOf(tree, Folder(name = "Z", path = "/Z", size = 1L, count = 1)))
    }

    @Test
    fun `a block is the same block after the map is laid out in other bounds`() {
        val tree = buildFolderTree(listOf(ref("/A/x.jpg", 9000L), ref("/B/y.jpg", 1000L)))
        val before = layoutTreemap(tree, bounds, gap = 1.0, minSize = 2.0)
        val after = layoutTreemap(tree, MapRect(0.0, 0.0, 100.0, 80.0), gap = 1.0, minSize = 2.0)
        val a = before.first { it.folder.name == "A" }
        assertTrue(a.rect != after.first { it.folder.name == "A" }.rect)
        assertTrue(after.first { it.folder.name == "A" }.isSameBlockAs(a))
        assertFalse(after.first { it.folder.name == "B" }.isSameBlockAs(a))
        assertFalse(a.isSameBlockAs(null))
    }

    @Test
    fun `trail hue of the root is the root hue`() {
        val tree = buildFolderTree(listOf(ref("/A/x.jpg", 1L), ref("/B/y.jpg", 1L)))
        assertEquals(ROOT_HUE, trailHue(listOf(tree)), 0.001f)
    }

    @Test
    fun `a rect encloses itself and rects inside it but not its neighbours`() {
        val r = MapRect(0.0, 0.0, 50.0, 100.0)
        assertTrue(r.encloses(r))
        assertTrue(r.encloses(MapRect(1.0, 1.0, 10.0, 10.0)))
        assertFalse(r.encloses(MapRect(50.0, 0.0, 50.0, 100.0)))
    }

    @Test
    fun `layoutTreemap skips tiny rectangles`() {
        val images = listOf(
            ref("/Huge/huge.jpg", 1_000_000L),
            ref("/Tiny/tiny.jpg", 1L),
        )
        val tree = buildFolderTree(images)
        // With minSize = 2.0 on 100x100 bounds, Tiny gets 1e-4 width which is < 2.0
        val blocks = layoutTreemap(tree, bounds, gap = 0.0, minSize = 2.0)
        assertFalse(blocks.any { it.folder.name == "Tiny" })
    }

    @Test
    fun `layoutTreemap assigns non-negative hue to direct files when folder has subfolders`() {
        val folder = Folder(
            name = "DCIM",
            path = "/DCIM",
            size = 5000L,
            count = 5,
            children = listOf(
                Folder(name = "Camera", path = "/DCIM/Camera", size = 3000L, count = 3),
            ),
        )
        val blocks = layoutTreemap(folder, bounds, gap = 1.0, minSize = 2.0)
        val directFilesBlock = blocks.first { it.isDirectFiles }
        // Camera is rank 0, so the direct files are rank 1.
        assertEquals(childHue(ROOT_HUE, 1), directFilesBlock.hue, 0.001f)
    }

    @Test
    fun `leaf folder is not marked as direct files`() {
        val folder = Folder(
            name = "DCIM",
            path = "/DCIM",
            size = 3000L,
            count = 3,
            children = listOf(
                Folder(name = "Camera", path = "/DCIM/Camera", size = 3000L, count = 3),
            ),
        )
        val blocks = layoutTreemap(folder, bounds, gap = 1.0, minSize = 2.0)
        val cameraBlock = blocks.first { it.folder.name == "Camera" }
        assertFalse("Leaf folder must not be marked as direct files", cameraBlock.isDirectFiles)
    }

    @Test
    fun `tap inside a nested folder hits its top-level folder`() {
        val tree = buildFolderTree(
            listOf(
                ref("/DCIM/Camera/IMG_001.jpg", 3000L),
                ref("/DCIM/Screenshots/scr.png", 1000L),
                ref("/Pictures/vacation.jpg", 6000L),
            ),
        )
        val blocks = layoutTreemap(tree, bounds, gap = 1.0, minSize = 2.0)
        val camera = blocks.first { it.folder.name == "Camera" }
        val hit = topLevelBlockAt(blocks, camera.rect.left + 1.0, camera.rect.top + 1.0)
        assertEquals("DCIM", hit?.folder?.name)
        assertFalse(hit!!.isDirectFiles)
    }
}

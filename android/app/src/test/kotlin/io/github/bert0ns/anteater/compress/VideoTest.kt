package io.github.bert0ns.anteater.compress

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoTest {
    private fun read(bytes: ByteArray, name: String = "a.mp4") = readVideo(bytes.asBytes(), name)

    @Test
    fun `a camera video with one video and one audio track is eligible`() {
        val info = read(cameraVideo())

        assertEquals(VideoStatus.ELIGIBLE, info.status)
        assertEquals(Tracks(video = 1, audio = 1, other = 0), info.tracks)
        assertNull(info.slowMotion)
    }

    @Test
    fun `the movie box may come after the movie data or before it`() {
        val moovFirst = concat(listOf(ftyp(), moov(videoTrack(), audioTrack()), box("free", ByteArray(16)), mdat()))

        assertEquals(VideoStatus.ELIGIBLE, read(moovFirst).status)
        assertEquals(VideoStatus.ELIGIBLE, read(cameraVideo()).status)
    }

    @Test
    fun `a video with no audio track is eligible`() {
        val info = read(concat(listOf(ftyp(), mdat(), moov(videoTrack()))))

        assertEquals(VideoStatus.ELIGIBLE, info.status)
        assertEquals(Tracks(video = 1, audio = 0, other = 0), info.tracks)
    }

    @Test
    fun `a box with a 64-bit size is read like any other`() {
        assertEquals(VideoStatus.ELIGIBLE, read(concat(listOf(ftyp(), largeBox("mdat", ByteArray(64)), moov(videoTrack(), audioTrack())))).status)
    }

    @Test
    fun `an extra track excludes the video, and the count says which`() {
        val timed = read(concat(listOf(ftyp(), mdat(), moov(videoTrack(), audioTrack(), otherTrack("meta")))))
        val second = read(concat(listOf(ftyp(), mdat(), moov(videoTrack(), videoTrack(), audioTrack()))))
        val twoAudio = read(concat(listOf(ftyp(), mdat(), moov(videoTrack(), audioTrack(), audioTrack()))))
        val none = read(concat(listOf(ftyp(), mdat(), moov(audioTrack()))))

        assertEquals(VideoStatus.TRACKS to Tracks(1, 1, 1), timed.status to timed.tracks)
        assertEquals(VideoStatus.TRACKS to Tracks(2, 1, 0), second.status to second.tracks)
        assertEquals(VideoStatus.TRACKS to Tracks(1, 2, 0), twoAudio.status to twoAudio.tracks)
        assertEquals(VideoStatus.TRACKS to Tracks(0, 1, 0), none.status to none.tracks)
    }

    @Test
    fun `a file with no movie box has no tracks`() {
        assertEquals(VideoStatus.TRACKS, read(concat(listOf(ftyp(), mdat()))).status)
    }

    @Test
    fun `a movie box that does not walk to its end excludes the video, since it may hide a track`() {
        val broken = box("moov", box("mvhd", ByteArray(100)), videoTrack(), ByteArray(3) { 0x7F })

        assertEquals(VideoStatus.TRACKS, read(concat(listOf(ftyp(), mdat(), broken))).status)
    }

    @Test
    fun `a last box with a size of 0 runs to the end of the file`() {
        val toEnd = box("mdat", ByteArray(16)).also { it[3] = 0 }

        assertEquals(VideoStatus.ELIGIBLE, read(concat(listOf(ftyp(), moov(videoTrack(), audioTrack()), toEnd))).status)
    }

    @Test
    fun `an unknown box excludes the video, such as the one WhatsApp writes`() {
        val whatsApp = concat(listOf(ftyp(), box("beam", ByteArray(12)), moov(videoTrack(), audioTrack()), mdat()))

        assertEquals(VideoStatus.UNKNOWN_BOX, read(whatsApp).status)
    }

    @Test
    fun `every known box is accepted, in any order`() {
        val boxes = listOf(box("skip", ByteArray(4)), box("free", ByteArray(4)), box("udta", ByteArray(4)), box("meta", ByteArray(8)))

        assertEquals(VideoStatus.ELIGIBLE, read(concat(listOf(ftyp()) + boxes + listOf(moov(videoTrack(), audioTrack()), mdat()))).status)
    }

    @Test
    fun `bytes after the last box exclude the video`() {
        assertEquals(VideoStatus.TRAILING_DATA, read(cameraVideo(ascii("tail"))).status)
        assertEquals(VideoStatus.TRAILING_DATA, read(cameraVideo(ByteArray(40) { 0x7F })).status)
    }

    @Test
    fun `a box longer than the file excludes the video`() {
        val cut = concat(listOf(ftyp(), moov(videoTrack(), audioTrack()), mdat())).let { it.copyOf(it.size - 10) }

        assertEquals(VideoStatus.TRAILING_DATA, read(cut).status)
    }

    @Test
    fun `a sefd box with only slow motion is eligible, and the segment and mode are recorded`() {
        val info = read(cameraVideo(sefd(sefEntry("SlowMotion_Data", "268:18900:3"))))

        assertEquals(VideoStatus.ELIGIBLE, info.status)
        assertEquals(SlowMotion(startMs = 268, endMs = 18_900, mode = 3), info.slowMotion)
    }

    @Test
    fun `a sefd box with an editor entry excludes the video, even next to slow motion`() {
        val editor = sefEntry("VideoEditor_Re_Edit_Data", "edit", type = 0x0BA1)
        val hash = sefEntry("Original_Path_Hash_Key", "hash", type = 0x0BA0)

        assertEquals(VideoStatus.SEF_ENTRY, read(cameraVideo(sefd(editor))).status)
        assertEquals(VideoStatus.SEF_ENTRY, read(cameraVideo(sefd(hash, editor))).status)
        assertEquals(VideoStatus.SEF_ENTRY, read(cameraVideo(sefd(sefEntry("SlowMotion_Data", "268:18900:3"), editor))).status)
        assertEquals(VideoStatus.SEF_ENTRY, read(cameraVideo(sefd(sefEntry("Something_Else", "x")))).status)
    }

    @Test
    fun `two slow motion entries, or a long one, exclude the video`() {
        val slow = sefEntry("SlowMotion_Data", "268:18900:3")

        assertEquals(VideoStatus.SEF_ENTRY, read(cameraVideo(sefd(slow, slow))).status)
        assertEquals(VideoStatus.SEF_ENTRY, read(cameraVideo(sefd(sefEntry("SlowMotion_Data", "268:18900:3" + " ".repeat(80))))).status)
    }

    @Test
    fun `a sefd box that does not parse, or has a slow motion that does not, excludes the video`() {
        assertEquals(VideoStatus.SEF_ENTRY, read(cameraVideo(box("sefd", ByteArray(40)))).status)
        assertEquals(VideoStatus.SEF_ENTRY, read(cameraVideo(sefd(sefEntry("SlowMotion_Data", "fast")))).status)
    }

    @Test
    fun `the first rule a video fails is the status`() {
        // Not an MP4 before the tracks, the tracks before the boxes.
        val both = concat(listOf(ftyp(), box("beam", ByteArray(4)), moov(videoTrack(), videoTrack())))

        assertEquals(VideoStatus.TRACKS, read(both).status)
        assertEquals(VideoStatus.NOT_MP4, read(both, "a.mov").status)
    }

    @Test
    fun `a QuickTime brand or a name that is not mp4 excludes the video`() {
        assertEquals(VideoStatus.NOT_MP4, read(concat(listOf(ftyp("qt  "), mdat(), moov(videoTrack(), audioTrack())))).status)
        assertEquals(VideoStatus.NOT_MP4, read(cameraVideo(), "a.mov").status)
        assertEquals(VideoStatus.NOT_MP4, read(cameraVideo(), "a.mkv").status)
        assertEquals(VideoStatus.NOT_MP4, read(ascii("not a video at all")).status)
        assertEquals(VideoStatus.NOT_MP4, read(ByteArray(0)).status)
    }

    @Test
    fun `the extension is compared without its case`() {
        assertEquals(VideoStatus.ELIGIBLE, read(cameraVideo(), "A.MP4").status)
    }

    @Test
    fun `the HDR transfer is read from the video track, with SDR when there is none`() {
        assertEquals(HdrTransfer.HLG, read(cameraVideo(transfer = HLG)).transfer)
        assertEquals(HdrTransfer.PQ, read(cameraVideo(transfer = PQ)).transfer)
        assertEquals(HdrTransfer.SDR, read(cameraVideo(transfer = BT709)).transfer)
        assertEquals(HdrTransfer.SDR, read(cameraVideo(transfer = null)).transfer)
    }

    @Test
    fun `an ICC colour box before the nclx one does not hide the transfer`() {
        val icc = box("colr", ascii("prof"), ByteArray(4))
        val nclx = box("colr", ascii("nclx"), ByteArray(7).also { it[3] = HLG.toByte() })
        val entry = box("hvc1", ByteArray(78), icc, nclx)
        val track = otherTrackWith("vide", box("stsd", ByteArray(4), ByteArray(3) + byteArrayOf(1), entry))

        assertEquals(HdrTransfer.HLG, read(concat(listOf(ftyp(), mdat(), moov(track, audioTrack())))).transfer)
    }

    @Test
    fun `the HDR transfer is read of an excluded video too`() {
        val info = read(concat(listOf(ftyp(), box("beam", ByteArray(4)), moov(videoTrack(HLG), audioTrack()), mdat())))

        assertEquals(VideoStatus.UNKNOWN_BOX to HdrTransfer.HLG, info.status to info.transfer)
    }
}

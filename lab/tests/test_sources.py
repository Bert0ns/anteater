import os
from dataclasses import replace
from pathlib import Path

import pytest

from anteater_lab.model import PHOTOS_AND_VIDEOS, MediaRef, MediaType
from anteater_lab.sources import FilesystemMediaSource

JPEG = b"\xff\xd8\xff\xe0" + b"\x00" * 16
PNG = b"\x89PNG\r\n\x1a\n" + b"\x00" * 16
GIF = b"GIF89a" + b"\x00" * 16
WEBP = b"RIFF\x00\x00\x00\x00WEBPVP8 " + b"\x00" * 8
HEIC = b"\x00\x00\x00\x18ftypheic" + b"\x00" * 12
# MIAF profile: the HEIF brand appears only among the compatible brands
MIAF_HEIC = b"\x00\x00\x00\x1cftypmiaf\x00\x00\x00\x00mif1heic" + b"\x00" * 8
AVIF = b"\x00\x00\x00\x1cftypavif\x00\x00\x00\x00mif1miaf" + b"\x00" * 8
MP4 = b"\x00\x00\x00\x18ftypisom" + b"\x00" * 12


def ftyp(major: bytes, *compatible: bytes) -> bytes:
    """The head of an ISO base media file: its ftyp box, then the start of the next box."""
    body = major + b"\x00\x00\x02\x00" + b"".join(compatible)
    return (8 + len(body)).to_bytes(4) + b"ftyp" + body + b"\x00\x00\x00\x08free"


# The EBML header, then the DocType element of each.
MKV = b"\x1a\x45\xdf\xa3\x9f\x42\x86\x81\x01\x42\xf7\x81\x01\x42\x82\x88matroska"
WEBM = b"\x1a\x45\xdf\xa3\x9f\x42\x86\x81\x01\x42\xf7\x81\x01\x42\x82\x84webm"


def write(path: Path, content: bytes) -> Path:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(content)
    return path


def scanned_paths(root: Path) -> set[Path]:
    """The photos and videos the walk finds, without the other files it yields too."""
    return {
        ref.path.relative_to(root)
        for ref in FilesystemMediaSource(root).scan()
        if ref.media_type in PHOTOS_AND_VIDEOS
    }


def test_finds_every_supported_format(tmp_path):
    for name, content in [("a.jpg", JPEG), ("b.png", PNG), ("c.gif", GIF), ("d.webp", WEBP)]:
        write(tmp_path / name, content)
    write(tmp_path / "e.heic", HEIC)

    assert scanned_paths(tmp_path) == {
        Path(n) for n in ["a.jpg", "b.png", "c.gif", "d.webp", "e.heic"]
    }


@pytest.mark.parametrize("content", [MIAF_HEIC, AVIF], ids=["MIAF HEIC", "AVIF"])
def test_finds_heif_declared_by_compatible_brand(tmp_path, content):
    write(tmp_path / "a.heic", content)

    assert scanned_paths(tmp_path) == {Path("a.heic")}


def test_includes_nomedia_and_hidden_folders(tmp_path):
    write(tmp_path / "WhatsApp Images/Sent/.nomedia", b"")
    write(tmp_path / "WhatsApp Images/Sent/IMG-1.jpg", JPEG)
    write(tmp_path / ".thumbnails/t.jpg", JPEG)

    assert scanned_paths(tmp_path) == {
        Path("WhatsApp Images/Sent/IMG-1.jpg"),
        Path(".thumbnails/t.jpg"),
    }


def test_detects_images_by_content_not_extension(tmp_path):
    write(tmp_path / "no_extension", JPEG)
    write(tmp_path / "photo.jpg", PNG)
    write(tmp_path / "fake.jpg", b"not an image")
    write(tmp_path / "clip.jpg", MP4)
    write(tmp_path / "empty.jpg", b"")

    assert scanned_paths(tmp_path) == {Path("no_extension"), Path("photo.jpg"), Path("clip.jpg")}


@pytest.mark.parametrize(
    "content",
    [
        ftyp(b"isom", b"isom", b"iso2", b"avc1", b"mp41"),
        ftyp(b"mp42", b"isom", b"mp42"),
        ftyp(b"qt  ", b"qt  "),
        ftyp(b"3gp4", b"isom", b"3gp4"),
        ftyp(b"M4V ", b"M4V ", b"M4A ", b"mp42", b"isom"),
        MKV,
        WEBM,
    ],
    ids=["MP4", "MP4 v2", "MOV", "3GP", "M4V", "Matroska", "WebM"],
)
def test_finds_a_video_by_its_head_and_says_it_is_one(tmp_path, content):
    write(tmp_path / "clip", content)

    [ref] = FilesystemMediaSource(tmp_path).scan()

    assert ref.media_type is MediaType.VIDEO


@pytest.mark.parametrize(
    "content",
    [HEIC, MIAF_HEIC, AVIF, ftyp(b"mif1", b"mif1", b"heic", b"isom")],
    ids=["HEIC", "MIAF HEIC", "AVIF", "HEIF that also names isom"],
)
def test_an_image_with_an_ftyp_box_stays_an_image(tmp_path, content):
    write(tmp_path / "a.heic", content)

    [ref] = FilesystemMediaSource(tmp_path).scan()

    assert ref.media_type is MediaType.IMAGE


@pytest.mark.parametrize(
    ("name", "content"),
    [
        ("a.arw", b"II*\x00\x08\x00\x00\x00"),  # Sony, Nikon, Pentax, DNG and plain TIFF
        ("b.cr2", b"II*\x00\x10\x00\x00\x00CR\x02\x00"),
        ("c.nef", b"MM\x00*\x00\x00\x00\x08"),  # big-endian TIFF
        ("d.orf", b"IIRO\x08\x00\x00\x00"),
        ("e.orf", b"IIRS\x08\x00\x00\x00"),
        ("f.orf", b"MMOR\x00\x00\x00\x08"),
        ("g.rw2", b"IIU\x00\x18\x00\x00\x00"),
        ("h.raf", b"FUJIFILMCCD-RAW 0201FF383501"),
        ("i.cr3", ftyp(b"crx ", b"crx ", b"isom")),
    ],
    ids=["TIFF", "CR2", "TIFF big-endian", "ORF", "ORF SR", "ORF big-endian", "RW2", "RAF", "CR3"],
)
def test_a_raw_photo_is_an_image(tmp_path, name, content):
    write(tmp_path / name, content + b"\x00" * 16)

    [ref] = FilesystemMediaSource(tmp_path).scan()

    assert ref.media_type is MediaType.IMAGE


def test_text_that_starts_like_an_orf_stays_a_file(tmp_path):
    write(tmp_path / "notes.txt", b"MMORPG notes, IIROC filings and IIRS minutes")

    [ref] = FilesystemMediaSource(tmp_path).scan()

    assert ref.media_type is MediaType.FILE


def test_bmp_stays_a_file(tmp_path):
    # Two bytes of magic would take too many files that are not images.
    write(tmp_path / "a.bmp", b"BM" + b"\x00" * 30)

    [ref] = FilesystemMediaSource(tmp_path).scan()

    assert ref.media_type is MediaType.FILE


@pytest.mark.parametrize(
    "brand",
    [
        b"iso7",
        b"iso8",
        b"iso9",
        b"mp4v",
        b"av01",
        b"hev1",
        b"hvc1",
        b"dash",
        b"msnv",
        b"f4v ",
        b"3gp8",
        b"3gp9",
        b"3g2b",
        b"3g2c",
        b"3gr6",
        b"3gs6",
        b"3ge6",
        b"3gg6",
    ],  # fmt: skip
)
def test_every_video_brand_added_for_620_is_a_video(tmp_path, brand):
    write(tmp_path / "file", ftyp(brand))

    [ref] = FilesystemMediaSource(tmp_path).scan()

    assert ref.media_type is MediaType.VIDEO


@pytest.mark.parametrize(
    "content",
    [
        ftyp(b"M4A ", b"M4A ", b"mp42", b"isom"),
        ftyp(b"M4B ", b"M4B ", b"mp42", b"isom"),
        b"RIFF\x00\x00\x00\x00AVI LIST" + b"\x00" * 8,
        b"\x1a\x45\xdf\xa3\x9f\x42\x82\x84none",  # EBML, but neither Matroska nor WebM
    ],
    ids=["M4A", "M4B", "AVI", "other EBML"],
)
def test_audio_avi_and_other_containers_are_not_videos(tmp_path, content):
    write(tmp_path / "file", content)

    assert scanned_paths(tmp_path) == set()


def test_skips_samsung_gallery_recycle_bin_at_the_root(tmp_path):
    write(tmp_path / "Android/.Trash/com.sec.android.gallery3d/a.jpg", JPEG)
    write(tmp_path / "Android/media/com.whatsapp/b.jpg", JPEG)
    write(tmp_path / "DCIM/Android/.Trash/c.jpg", JPEG)

    assert scanned_paths(tmp_path) == {
        Path("Android/media/com.whatsapp/b.jpg"),
        Path("DCIM/Android/.Trash/c.jpg"),
    }


def test_media_ref_identifies_the_file(tmp_path):
    path = write(tmp_path / "a.jpg", JPEG)

    [ref] = FilesystemMediaSource(tmp_path).scan()

    stat = path.stat()
    assert (ref.path, ref.size, ref.mtime_ns) == (path, stat.st_size, stat.st_mtime_ns)


def test_skips_symlinks(tmp_path):
    target = write(tmp_path / "a.jpg", JPEG)
    (tmp_path / "link.jpg").symlink_to(target)

    assert scanned_paths(tmp_path) == {Path("a.jpg")}


def test_skips_special_and_unreadable_files(tmp_path):
    os.mkfifo(tmp_path / "pipe.jpg")  # opening a FIFO for reading would block forever
    write(tmp_path / "locked.jpg", JPEG).chmod(0)
    write(tmp_path / "ok.jpg", JPEG)

    assert scanned_paths(tmp_path) == {Path("ok.jpg")}


def test_scan_order_is_deterministic(tmp_path):
    for name in ["b/2.jpg", "b/1.jpg", "a/9.jpg", "c.jpg"]:
        write(tmp_path / name, JPEG)

    paths = [ref.path.relative_to(tmp_path) for ref in FilesystemMediaSource(tmp_path).scan()]

    assert paths == [Path(n) for n in ["c.jpg", "a/9.jpg", "b/1.jpg", "b/2.jpg"]]


def test_skips_system_trash_and_pending_files(tmp_path):
    write(tmp_path / "IMG.jpg", JPEG)
    write(tmp_path / ".trashed-1790000000-IMG_1.jpg", JPEG)
    write(tmp_path / ".pending-1790000000-IMG_2.jpg", JPEG)

    assert scanned_paths(tmp_path) == {Path("IMG.jpg")}


def test_skips_prefixed_names_in_nested_folders_and_walks_a_prefixed_folder(tmp_path):
    write(tmp_path / "a/b/.trashed-1790000000-IMG_1.jpg", JPEG)
    write(tmp_path / "a/b/.pending-1790000000-IMG_2.jpg", JPEG)
    write(tmp_path / "a/b/IMG_3.jpg", JPEG)
    write(tmp_path / "a/.trashed-folder/IMG_4.jpg", JPEG)  # only file names carry the prefixes

    assert scanned_paths(tmp_path) == {Path("a/b/IMG_3.jpg"), Path("a/.trashed-folder/IMG_4.jpg")}


def test_skips_everything_below_the_recycle_bin(tmp_path):
    write(tmp_path / "Android/.Trash/Android/.Trash/a.jpg", JPEG)
    write(tmp_path / "Android/.Trash/com.sec.android.gallery3d/b.jpg", JPEG)
    write(tmp_path / "Android/c.jpg", JPEG)

    assert scanned_paths(tmp_path) == {Path("Android/c.jpg")}


def ref_of(path: Path) -> MediaRef:
    info = path.stat()
    return MediaRef(path, info.st_size, info.st_mtime_ns)


def test_takes_a_file_the_index_has_with_the_same_size_and_mtime_as_an_image(tmp_path):
    fake = write(tmp_path / "fake.jpg", b"not an image")  # the head would say no

    found = {ref.path for ref in FilesystemMediaSource(tmp_path, lambda: [ref_of(fake)]).scan()}

    assert found == {fake}


def test_yields_a_known_file_as_the_index_has_it_media_type_included(tmp_path):
    clip = replace(ref_of(write(tmp_path / "clip.mp4", b"not read")), media_type=MediaType.VIDEO)

    assert list(FilesystemMediaSource(tmp_path, lambda: [clip]).scan()) == [clip]


def test_sniffs_a_known_file_again_when_its_size_or_mtime_changed(tmp_path):
    sized = write(tmp_path / "sized.jpg", b"not an image")
    touched = write(tmp_path / "touched.jpg", b"not an image")
    edited = write(tmp_path / "edited.jpg", JPEG)
    before = [ref_of(p) for p in (sized, touched, edited)]

    sized.write_bytes(b"not an image!")
    os.utime(touched, ns=(1, touched.stat().st_mtime_ns + 5_000_000_000))
    edited.write_bytes(JPEG + b"\x00")

    found = {
        ref.path: ref.media_type for ref in FilesystemMediaSource(tmp_path, lambda: before).scan()
    }

    assert found == {sized: MediaType.FILE, touched: MediaType.FILE, edited: MediaType.IMAGE}


def test_reads_the_known_files_once_per_scan_not_once_per_file(tmp_path):
    for name in ["a.jpg", "b.jpg", "c.jpg"]:
        write(tmp_path / name, JPEG)
    reads = []
    source = FilesystemMediaSource(tmp_path, lambda: reads.append(1) or [])

    list(source.scan())

    assert len(reads) == 1


def rewrite_quietly(path: Path, content: bytes) -> None:
    """Overwrites the file with content of the same length and puts its mtime back."""
    before = path.stat().st_mtime_ns
    path.write_bytes(content)
    os.utime(path, ns=(before, before))


def test_yields_a_file_that_is_neither_a_photo_nor_a_video_as_a_file(tmp_path):
    notes = write(tmp_path / "notes.txt", b"not an image")
    write(tmp_path / "a.jpg", JPEG)

    found = {ref.path: ref.media_type for ref in FilesystemMediaSource(tmp_path).scan()}

    assert found == {notes: MediaType.FILE, tmp_path / "a.jpg": MediaType.IMAGE}


@pytest.mark.parametrize(
    ("name", "content"),
    [
        ("PTT-20240101-WA0001.opus", b"OggS" + b"\x00" * 12),
        ("song.MP3", b"ID3" + b"\x00" * 12),
        ("recording.m4a", ftyp(b"isom", b"isom", b"mp42")),  # a video brand
        ("note.m4a", ftyp(b"mp42", b"mp42", b"isom")),
        ("voice.weba", WEBM),
        ("track.mka.ogg", MKV),
    ],
)
def test_an_audio_extension_makes_a_file_audio_whatever_video_brand_its_head_names(
    tmp_path, name, content
):
    audio = write(tmp_path / name, content)

    assert [(ref.path, ref.media_type) for ref in FilesystemMediaSource(tmp_path).scan()] == [
        (audio, MediaType.AUDIO)
    ]


def test_a_photo_with_an_audio_extension_stays_a_photo(tmp_path):
    cover = write(tmp_path / "cover.mp3", JPEG)

    assert [ref.media_type for ref in FilesystemMediaSource(tmp_path).scan()] == [MediaType.IMAGE]
    assert cover.exists()


def test_an_empty_audio_file_stays_a_file(tmp_path):
    write(tmp_path / "PTT-20240101-WA0001.opus", b"")

    assert [ref.media_type for ref in FilesystemMediaSource(tmp_path).scan()] == [MediaType.FILE]


def test_an_audio_brand_without_an_audio_extension_stays_a_file(tmp_path):
    write(tmp_path / "audio.mp4", ftyp(b"M4A ", b"M4A ", b"isom"))

    assert [ref.media_type for ref in FilesystemMediaSource(tmp_path).scan()] == [MediaType.FILE]


@pytest.mark.parametrize("name", [".nomedia", ".NoMedia"])
def test_skips_a_nomedia_file(tmp_path, name):
    write(tmp_path / "WhatsApp Voice Notes" / name, b"")
    voice = write(tmp_path / "WhatsApp Voice Notes/PTT-1.opus", b"OggS")

    assert [ref.path for ref in FilesystemMediaSource(tmp_path).scan()] == [voice]


def test_does_not_sniff_a_file_the_index_has_as_a_file_with_the_same_size_and_mtime(tmp_path):
    notes = write(tmp_path / "notes.txt", b"x" * len(JPEG))
    known = replace(ref_of(notes), media_type=MediaType.FILE)

    # The head would now say image, so a file yielded as a file proves the head was not read.
    rewrite_quietly(notes, JPEG)

    assert list(FilesystemMediaSource(tmp_path, lambda: [known]).scan()) == [known]


def test_a_file_that_becomes_a_photo_with_a_new_size_is_yielded_as_a_photo(tmp_path):
    notes = write(tmp_path / "notes.txt", b"not an image")
    known = replace(ref_of(notes), media_type=MediaType.FILE)
    notes.write_bytes(JPEG)

    [ref] = FilesystemMediaSource(tmp_path, lambda: [known]).scan()

    assert ref == replace(ref_of(notes), media_type=MediaType.IMAGE)


def test_reports_its_root_as_walked_once_the_whole_tree_is_listed(tmp_path):
    write(tmp_path / "a/b.jpg", JPEG)
    source = FilesystemMediaSource(tmp_path)

    list(source.scan())

    assert source.walked_roots == [tmp_path]


def test_reports_no_walked_root_when_a_folder_cannot_be_listed(tmp_path):
    write(tmp_path / "a/b.jpg", JPEG)
    write(tmp_path / "c.jpg", JPEG)
    locked = tmp_path / "a"
    locked.chmod(0)
    try:
        if os.access(locked, os.R_OK):
            pytest.skip("the folder is still listable (running as root?)")
        source = FilesystemMediaSource(tmp_path)

        found = [ref.path for ref in source.scan()]
    finally:
        locked.chmod(0o755)

    assert found == [tmp_path / "c.jpg"]
    assert source.walked_roots == []


def test_reports_no_walked_root_when_the_root_is_missing(tmp_path):
    source = FilesystemMediaSource(tmp_path / "gone")

    list(source.scan())

    assert source.walked_roots == []


def test_counts_the_containers_it_turns_away_by_an_unknown_brand(tmp_path):
    write(tmp_path / "a.mp4", ftyp(b"abcd", b"iso6"))
    write(tmp_path / "b.mp4", ftyp(b"abcd"))
    write(tmp_path / "c.mp4", ftyp(b"wxyz", b"isom"))
    write(tmp_path / "d.mka", b"\x1a\x45\xdf\xa3\x9f\x42\x82\x84none")
    # Known brands of what is not a video, and files with no container, are not counted.
    write(tmp_path / "e.m4a", ftyp(b"M4A ", b"M4A ", b"mp42", b"isom"))
    write(tmp_path / "i.f4a", ftyp(b"F4A ", b"F4A ", b"mp42", b"isom"))
    write(tmp_path / "g.mp4", MP4)
    write(tmp_path / "h.txt", b"not media")
    write(tmp_path / "f.cr3", ftyp(b"crx ", b"crx ", b"isom"))  # a photo, so never a container
    found = []
    source = FilesystemMediaSource(tmp_path, lambda: found)

    found += source.scan()

    assert source.unknown_brands == {"abcd": 2, "wxyz": 1, "ebml/none": 1}
    list(source.scan())  # a file the index has is not sniffed again, so not counted again
    assert source.unknown_brands == {}

"""Media sources: where the scan's files come from. Mirrors docs/design.md, sections 4 and 7."""

import stat
from collections import Counter
from collections.abc import Callable, Iterable, Iterator
from dataclasses import replace
from pathlib import Path
from typing import Protocol

from anteater_lab.files import audio_or_file
from anteater_lab.model import MediaRef, MediaType

# ISO base media brands of HEIF and AVIF images, which win wherever the ftyp box names them.
_HEIF_BRANDS = {
    b"heic", b"heix", b"heim", b"heis", b"hevc", b"hevx",
    b"mif1", b"mif2", b"msf1", b"miaf", b"avif", b"avis",
}  # fmt: skip
# Major brands of MP4, MOV, 3GP and M4V. Audio-only files (M4A, M4B) and Canon's CR3 raw photos
# name isom among their compatible brands too, so only the major brand counts.
_VIDEO_BRANDS = {
    b"isom", b"iso2", b"iso3", b"iso4", b"iso5", b"iso6", b"mp41", b"mp42", b"avc1", b"mmp4",
    b"XAVC", b"qt  ", b"3gp4", b"3gp5", b"3gp6", b"3gp7", b"3g2a", b"M4V ", b"M4VH", b"M4VP",
    b"iso7", b"iso8", b"iso9", b"mp4v", b"av01", b"hev1", b"hvc1", b"dash", b"msnv", b"f4v ",
    b"3gp8", b"3gp9", b"3g2b", b"3g2c", b"3gr6", b"3gs6", b"3ge6", b"3gg6",
}  # fmt: skip
_AUDIO_BRANDS = {b"M4A ", b"M4B ", b"M4P ", b"F4A "}
"""Major brands of audio-only files, known not to be a video. The walk turns them away without
counting them as an unknown brand."""
_RAW_HEADS = (
    b"II*\x00",  # TIFF, little-endian: DNG, Sony ARW, Canon CR2, Nikon NEF, Pentax PEF, TIFF
    b"MM\x00*",  # TIFF, big-endian
    b"IIRO\x08\x00",  # Olympus ORF, then the first IFD's offset, so text such as MMORPG is not one
    b"IIRS\x08\x00",
    b"MMOR\x00\x00",
    b"IIU\x00",  # Panasonic RW2
    b"FUJIFILMCCD-RAW",  # Fujifilm RAF
)
"""Raw photos and TIFF, by their first bytes."""
_RAW_BRANDS = {b"crx "}
"""Major brands of raw photos in an ftyp box: Canon's CR3."""
_EBML = b"\x1a\x45\xdf\xa3"
"""The start of a Matroska or WebM file, whose DocType element follows within a few bytes."""
_HEAD_SIZE = 64
"""Enough for the magic bytes of every format and the brand list of a typical ftyp box."""


HEAD_RULES_VERSION = 4
"""Bump on every change that lets `_media_type` accept more, such as a new format or HEIF brand:
the next walk reads the head of every file and audio row again, and a file that is now a photo or a
video changes its media type (docs/design.md, section 4). Version 3 (#622) let an audio extension
win over a video brand, and version 4 (#596) took raw photos and TIFF."""


class MediaSource(Protocol):
    def scan(self) -> Iterator[MediaRef]: ...

    @property
    def walked_roots(self) -> list[Path]:
        """The roots the last `scan` listed in full.

        A file under one of them that `scan` did not yield is gone; under any other root the
        scan could not look, so it says nothing.
        """
        ...


class FilesystemMediaSource:
    """Walks a folder tree and yields every file, like the Android deep scan.

    Hidden folders and folders with a `.nomedia` file are included: that is where messaging apps
    keep media the gallery never shows. Photos and videos are recognized by their content, not
    their extension, and every other file is yielded as AUDIO or a FILE (`audio_or_file`). A file
    that `indexed` returns with the same path, size and mtime keeps the media type the index has:
    the index took it, so its head is not read again. `indexed` is called once per `scan`, before
    the walk. Symlinks are skipped so no file is yielded twice, and so are FIFOs and other special
    files, which would block or fail on read. Left out on purpose: files in the system trash or
    still being written (`.trashed-*`, `.pending-*`), `.nomedia` files, which free nothing and
    whose deletion lets MediaStore index the folder, and `Android/.Trash` at the root, which is
    Samsung Gallery's recycle bin.
    """

    SKIPPED_PREFIXES = (".trashed-", ".pending-")
    SKIPPED_NAMES = (".nomedia",)
    """Lowercase: the name is compared ignoring case."""
    SKIPPED_FOLDERS = (Path("Android/.Trash"),)

    def __init__(self, root: Path, indexed: Callable[[], Iterable[MediaRef]] = list) -> None:
        self.root = root
        self._indexed = indexed
        self.walked_roots: list[Path] = []
        """The root once the walk listed every folder; a folder that cannot be listed, or a
        missing root, leaves it out."""
        self.unknown_brands: Counter[str] = Counter()
        """The files the last `scan` sniffed and turned away although they are an ftyp or EBML
        container, by the brand it did not know: a video format the list misses shows here."""

    def scan(self) -> Iterator[MediaRef]:
        self.walked_roots = []
        self.unknown_brands = Counter()
        listed_all = True
        # By path, so a file the index holds is yielded with the media type it was recorded with.
        known = {ref.path: ref for ref in self._indexed()}

        def on_error(_: OSError) -> None:
            nonlocal listed_all
            listed_all = False

        for folder, dirs, files in self.root.walk(on_error=on_error):
            dirs[:] = sorted(
                d for d in dirs if (folder / d).relative_to(self.root) not in self.SKIPPED_FOLDERS
            )
            for name in sorted(files):
                if name.startswith(self.SKIPPED_PREFIXES) or name.lower() in self.SKIPPED_NAMES:
                    continue
                path = folder / name
                try:
                    info = path.lstat()
                    if not stat.S_ISREG(info.st_mode):
                        continue
                    found = MediaRef(path, info.st_size, info.st_mtime_ns)
                    indexed = known.get(path)
                    if indexed and (indexed.size, indexed.mtime_ns) == (found.size, found.mtime_ns):
                        found = indexed
                    else:
                        head = _head(path)
                        media_type = _media_type(head)
                        if media_type is None and (brand := _unknown_brand(head)):
                            self.unknown_brands[brand] += 1
                        found = replace(found, media_type=_walked_type(media_type, found))
                except OSError:
                    continue  # unreadable or vanished during the scan
                yield found
        if listed_all:
            self.walked_roots = [self.root]


def _walked_type(head_type: MediaType | None, found: MediaRef) -> MediaType:
    """An audio extension wins over a video brand, so an `.m4a` that names `isom` or a `.weba` is
    audio and not an unreadable video. A photo stays a photo (docs/design.md, section 4)."""
    other = audio_or_file(found.path, found.size)
    if head_type is MediaType.IMAGE or (head_type is MediaType.VIDEO and other is MediaType.FILE):
        return head_type
    return other


def _head(path: Path) -> bytes:
    with path.open("rb") as file:
        return file.read(_HEAD_SIZE)


def _media_type(head: bytes) -> MediaType | None:
    """What the head of a file says it is, or None for neither an image nor a video."""
    # The index keeps what this refused as a file, by size and mtime (docs/design.md, section 4).
    # A change that lets the head accept more, such as a new format or HEIF brand, must bump
    # HEAD_RULES_VERSION in the same change. Otherwise those files are never sniffed again.
    ftyp = head[4:8] == b"ftyp"
    if (
        head.startswith(b"\xff\xd8\xff")  # JPEG
        or head.startswith(b"\x89PNG\r\n\x1a\n")
        or head.startswith((b"GIF87a", b"GIF89a"))
        or (head.startswith(b"RIFF") and head[8:12] == b"WEBP")
        or (ftyp and not _HEIF_BRANDS.isdisjoint(_ftyp_brands(head)))
        or head.startswith(_RAW_HEADS)
        or (ftyp and head[8:12] in _RAW_BRANDS)
    ):
        return MediaType.IMAGE
    if (ftyp and head[8:12] in _VIDEO_BRANDS) or (
        head.startswith(_EBML) and (b"matroska" in head or b"webm" in head)
    ):
        return MediaType.VIDEO
    return None


def _unknown_brand(head: bytes) -> str | None:
    """For a head `_media_type` turned away, the brand of its ftyp or EBML container when it is
    not one known to be something other than a video: an ftyp major brand, or `ebml/` and the
    DocType. None for a file that is no such container."""
    if head[4:8] == b"ftyp" and len(head) >= 12:
        brand = head[8:12]
        return None if brand in _AUDIO_BRANDS else _printable(brand)
    if head.startswith(_EBML):
        return "ebml/" + _printable(_doc_type(head))
    return None


def _doc_type(head: bytes) -> bytes:
    """The DocType element of an EBML header (ID 0x4282, a one-byte size), or b"?"."""
    at = head.find(b"\x42\x82")
    if at < 0 or at + 2 >= len(head) or not head[at + 2] & 0x80:
        return b"?"
    return head[at + 3 : at + 3 + (head[at + 2] & 0x7F)]


def _printable(text: bytes) -> str:
    return "".join(c if " " <= c <= "~" else "?" for c in text.decode("latin-1"))


def _ftyp_brands(head: bytes) -> list[bytes]:
    """Major brand plus compatible brands: HEIF files may declare their brand in either."""
    box_end = min(int.from_bytes(head[:4]), len(head))
    return [head[8:12]] + [head[i : i + 4] for i in range(16, box_end - 3, 4)]

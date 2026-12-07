"""The kind of a file that is neither a photo nor a video. Mirrors docs/design.md, section 4."""

from enum import Enum
from pathlib import Path

from anteater_lab.model import MediaType


class FileKind(Enum):
    """A file's kind, as the index's `file_kind` column stores it."""

    DOCUMENT = "document"
    ARCHIVE = "archive"
    APK = "apk"
    OTHER = "other"


FILE_KINDS_VERSION = 2
"""Bump on every change to the table below or to AUDIO_EXTENSIONS: the next scan recomputes the
kind of every file row, and moves a row between FILE and AUDIO when its extension says so."""

_EXTENSIONS = {
    FileKind.DOCUMENT: (
        "pdf doc docx odt rtf txt md xls xlsx ods csv ppt pptx odp epub mobi azw3 djvu"
    ),
    FileKind.ARCHIVE: "zip rar 7z tar gz tgz bz2 xz zst iso",
    FileKind.APK: "apk apks xapk apkm",
}
"""Lowercase extensions by kind. Every other extension, and no extension, is OTHER."""

_KINDS = {ext: kind for kind, extensions in _EXTENSIONS.items() for ext in extensions.split()}


AUDIO_EXTENSIONS = "mp3 m4a m4b aac ogg oga opus wav flac amr awb 3ga wma mid midi weba"
"""Lowercase extensions of audio files, which are MediaType.AUDIO and have no kind."""

_AUDIO = frozenset(AUDIO_EXTENSIONS.split())


def audio_or_file(path: Path, size: int) -> MediaType:
    """The media type of a file that is neither a photo nor a video: AUDIO for a non-empty file with
    an audio extension, FILE for any other, so an empty one stays in the empty files category."""
    return MediaType.AUDIO if size > 0 and is_audio_extension(path) else MediaType.FILE


def is_audio_extension(path: Path) -> bool:
    """Whether the file has an audio extension, ignoring case and whatever the file holds."""
    return extension(path.name) in _AUDIO


def file_kind(path: Path) -> FileKind:
    """The kind of the file, from its extension alone, ignoring case."""
    return _KINDS.get(extension(path.name), FileKind.OTHER)


def extension(name: str) -> str:
    """What follows the last dot, lowercase. A name that starts with its only dot, such as
    `.nomedia`, has none."""
    stem, dot, extension = name.rpartition(".")
    return extension.lower() if dot and stem else ""

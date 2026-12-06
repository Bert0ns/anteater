"""The kind of a file that is neither a photo nor a video. Mirrors docs/design.md, section 4."""

from enum import Enum
from pathlib import Path


class FileKind(Enum):
    """A file's kind, as the index's `file_kind` column stores it."""

    DOCUMENT = "document"
    ARCHIVE = "archive"
    APK = "apk"
    AUDIO = "audio"
    OTHER = "other"


FILE_KINDS_VERSION = 1
"""Bump on every change to the table below: the next scan recomputes the kind of every file row."""

_EXTENSIONS = {
    FileKind.DOCUMENT: (
        "pdf doc docx odt rtf txt md xls xlsx ods csv ppt pptx odp epub mobi azw3 djvu"
    ),
    FileKind.ARCHIVE: "zip rar 7z tar gz tgz bz2 xz zst iso",
    FileKind.APK: "apk apks xapk apkm",
    FileKind.AUDIO: "mp3 m4a m4b aac ogg oga opus wav flac amr awb 3ga wma mid midi weba",
}
"""Lowercase extensions by kind. Every other extension, and no extension, is OTHER."""

_KINDS = {ext: kind for kind, extensions in _EXTENSIONS.items() for ext in extensions.split()}


def file_kind(path: Path) -> FileKind:
    """The kind of the file, from its extension alone, ignoring case."""
    return _KINDS.get(_extension(path.name), FileKind.OTHER)


def _extension(name: str) -> str:
    """What follows the last dot, lowercase. A name that starts with its only dot, such as
    `.nomedia`, has none."""
    stem, dot, extension = name.rpartition(".")
    return extension.lower() if dot and stem else ""

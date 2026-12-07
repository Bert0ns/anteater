from pathlib import Path

import pytest

from anteater_lab.files import (
    AUDIO_EXTENSIONS,
    FileKind,
    audio_or_file,
    file_kind,
    is_audio_extension,
)
from anteater_lab.model import MediaType


@pytest.mark.parametrize(
    ("name", "kind"),
    [
        ("report.pdf", FileKind.DOCUMENT),
        ("Notes.TXT", FileKind.DOCUMENT),
        ("book.azw3", FileKind.DOCUMENT),
        ("backup.tar.gz", FileKind.ARCHIVE),
        ("disk.iso", FileKind.ARCHIVE),
        ("app.apk", FileKind.APK),
        ("bundle.xapk", FileKind.APK),
        ("msgstore.db.crypt14", FileKind.OTHER),
        ("config.json", FileKind.OTHER),
        ("sticker.webp", FileKind.OTHER),
        ("IMG_0001.ARW", FileKind.OTHER),
        ("README", FileKind.OTHER),
        ("trailing.", FileKind.OTHER),
    ],
)
def test_the_kind_comes_from_the_extension_ignoring_case(name, kind):
    assert file_kind(Path("/sdcard/Download") / name) is kind


def test_a_name_that_starts_with_a_dot_and_has_no_other_has_no_extension():
    assert file_kind(Path("/sdcard/.pdf")) is FileKind.OTHER
    assert file_kind(Path("/sdcard/.notes.pdf")) is FileKind.DOCUMENT


def test_the_folder_plays_no_part():
    assert file_kind(Path("/sdcard/archive.zip/notes")) is FileKind.OTHER


def test_audio_is_a_media_type_and_no_longer_a_file_kind():
    assert "audio" not in {kind.value for kind in FileKind}
    assert MediaType("audio") is MediaType.AUDIO


@pytest.mark.parametrize("extension", AUDIO_EXTENSIONS.split())
def test_a_file_with_an_audio_extension_is_audio(extension):
    assert audio_or_file(Path(f"/sdcard/Music/song.{extension.upper()}"), 1) is MediaType.AUDIO


def test_an_empty_audio_file_stays_a_file_for_the_empty_and_temporary_category():
    assert audio_or_file(Path("/sdcard/PTT-20240101-WA0001.opus"), 0) is MediaType.FILE


def test_an_audio_extension_is_one_whatever_the_file_holds():
    assert is_audio_extension(Path("/sdcard/Recordings/empty.M4A"))
    assert not is_audio_extension(Path("/sdcard/Movies/clip.mp4"))


@pytest.mark.parametrize("name", ["report.pdf", "clip.mp4", "README", ".opus"])
def test_any_other_file_is_a_file(name):
    assert audio_or_file(Path("/sdcard") / name, 10) is MediaType.FILE

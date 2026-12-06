from pathlib import Path

import pytest

from anteater_lab.files import FileKind, file_kind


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
        ("PTT-20240101-WA0001.opus", FileKind.AUDIO),
        ("ring.MID", FileKind.AUDIO),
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

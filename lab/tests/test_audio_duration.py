import json
import shutil
from pathlib import Path

import pytest

from anteater_lab.metadata import ogg_duration_ms, read_audio_duration_ms

FIXTURES = Path(__file__).resolve().parents[2] / "fixtures" / "audio"
EXPECTED = json.loads((FIXTURES / "durations.json").read_text())
TOLERANCE_MS = EXPECTED["tolerance_ms"]


@pytest.mark.parametrize("name", sorted(EXPECTED["audio"]))
def test_reads_the_golden_durations(name):
    want = EXPECTED["audio"][name]["duration_ms"]

    got = read_audio_duration_ms(FIXTURES / name)

    if want is None:
        assert got is None
    else:
        assert got == pytest.approx(want, abs=TOLERANCE_MS)


@pytest.mark.parametrize("name", sorted(EXPECTED["audio"]))
def test_the_ogg_reader_alone_reads_the_ogg_files_exactly(name):
    want = EXPECTED["audio"][name]

    got = ogg_duration_ms(FIXTURES / name)

    # The app reads these with no decoder, so its JVM tests check the same values.
    assert got == (want["duration_ms"] if want["ogg"] else None)


def test_an_opus_duration_leaves_out_the_pre_skip():
    # FFmpeg says 1506.5 ms: the 312 samples of pre-skip are never played.
    assert ogg_duration_ms(FIXTURES / "tone-1500ms.opus") == 1500


def test_bytes_after_the_last_page_that_look_like_one_are_not_read_as_one(tmp_path):
    copy = tmp_path / "PTT-20240101-WA0001.opus"
    shutil.copy(FIXTURES / "tone-1500ms.opus", copy)
    with copy.open("ab") as file:
        # A capture pattern, version 0 and the same serial, but a checksum that does not match.
        head = (FIXTURES / "tone-1500ms.opus").read_bytes()[:27]
        file.write(head[:6] + (10**9).to_bytes(8, "little") + head[14:] + b"\x00" * 8)

    assert ogg_duration_ms(copy) == 1500


def test_a_file_that_is_not_audio_has_no_duration(tmp_path):
    notes = tmp_path / "voice.mp3"
    notes.write_bytes(b"not audio at all")

    assert ogg_duration_ms(notes) is None
    assert read_audio_duration_ms(notes) is None

from pathlib import Path

import pytest

from anteater_lab import pipeline
from anteater_lab.detectors.base import AnalysisContext
from anteater_lab.detectors.empty_temporary import EmptyTemporaryDetector
from anteater_lab.index import ImageIndex
from anteater_lab.model import Category, MediaRef, MediaType

DETECTOR = EmptyTemporaryDetector()


def ref(name: str, size: int = 10) -> MediaRef:
    return MediaRef(Path("/sdcard/Download") / name, size, 0, MediaType.FILE)


def evidence(media: MediaRef) -> list[dict[str, str]]:
    signals = DETECTOR.analyze(media, AnalysisContext())
    assert all(s.category is Category.EMPTY_TEMPORARY and s.score == 1.0 for s in signals)
    return [s.evidence for s in signals]


@pytest.mark.parametrize(
    "extension",
    [
        "tmp",
        "temp",
        "part",
        "crdownload",
        "partial",
        "download",
        "swp",
        "swo",
        "aria2",
        "!ut",
        "!qb",
    ],
)
def test_a_temporary_extension_is_flagged_whatever_its_case(extension):
    for name in (f"movie.{extension}", f"movie.{extension.upper()}"):
        assert DETECTOR.accepts(ref(name))
        assert evidence(ref(name)) == [{"extension": extension}]


def test_a_file_of_0_bytes_is_flagged_whatever_its_name():
    for name in ("notes.pdf", "notes", "app.log"):
        assert evidence(ref(name, size=0)) == [{"empty": "yes"}]


@pytest.mark.parametrize(
    "name", ["a.cache", "a.bak", "a.old", "a.log", "a.pdf", "tmp", ".tmp", "a.tmp.pdf"]
)
def test_other_files_are_left_alone(name):
    assert not DETECTOR.accepts(ref(name))
    assert evidence(ref(name)) == []


def test_nomedia_is_never_flagged():
    for name in (".nomedia", ".NoMedia"):
        assert not DETECTOR.accepts(ref(name, size=0))
        assert evidence(ref(name, size=0)) == []


@pytest.fixture
def index(tmp_path):
    with ImageIndex(tmp_path / "index.db") as index:
        yield index


@pytest.fixture
def downloads(tmp_path):
    folder = tmp_path.resolve() / "device" / "Download"
    folder.mkdir(parents=True)
    (folder / "movie.part").write_bytes(b"half a movie")
    (folder / "empty.txt").touch()
    (folder / "notes.txt").write_bytes(b"notes")
    return folder


def flagged(index: ImageIndex, folder: Path) -> list[str]:
    return sorted(
        p.name
        for p in folder.iterdir()
        if any(s.category is Category.EMPTY_TEMPORARY for s in index.signals(p))
    )


def test_a_normal_run_flags_them_and_stores_nothing_for_the_others(downloads, index):
    pipeline.run(downloads.parent, index)

    assert flagged(index, downloads) == ["empty.txt", "movie.part"]
    assert not index.is_analyzed(downloads / "notes.txt", DETECTOR.id, DETECTOR.version)
    assert pipeline.run(downloads.parent, index).detector_runs == 0


def test_a_run_for_videos_alone_never_runs_it(downloads, index):
    pipeline.run(downloads.parent, index, images=False, videos=True)

    assert flagged(index, downloads) == []

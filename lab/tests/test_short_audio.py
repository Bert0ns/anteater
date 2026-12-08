import shutil
from pathlib import Path

import pytest

from anteater_lab import pipeline
from anteater_lab.detectors.base import AnalysisContext
from anteater_lab.detectors.short_audio import SHORT_AUDIO_MAX_MS, ShortAudioDetector
from anteater_lab.index import ImageIndex
from anteater_lab.model import Category, IndexedMedia, MediaRef, MediaType
from anteater_lab.ranker import AUDIO_THRESHOLDS, Preset, Ranker, preset_thresholds

DETECTOR = ShortAudioDetector()
FIXTURES = Path(__file__).resolve().parents[2] / "fixtures" / "audio"
NOTES = Path("/sdcard/WhatsApp/Media/WhatsApp Voice Notes/202401")


def ref(path: Path = NOTES / "PTT-20240101-WA0001.opus") -> MediaRef:
    return MediaRef(path, 1000, 0, MediaType.AUDIO)


def scores(duration_ms: int | None, media: MediaRef | None = None) -> list[float]:
    context = AnalysisContext(duration=lambda _: duration_ms)
    signals = DETECTOR.analyze(media or ref(), context)
    assert all(s.category is Category.SHORT_AUDIO for s in signals)
    return [round(s.score, 4) for s in signals]


@pytest.mark.parametrize(
    ("duration_ms", "score"), [(1, 0.9999), (900, 0.9), (2250, 0.75), (4499, 0.5001)]
)
def test_audio_under_the_cut_scores_higher_the_shorter_it_is(duration_ms, score):
    assert scores(duration_ms) == [score]


def test_the_cut_is_the_maintainers_4_5_seconds():
    assert SHORT_AUDIO_MAX_MS == 4500
    assert scores(4500) == scores(4501) == scores(60_000) == []


def test_audio_with_no_known_duration_gets_no_signal():
    assert scores(None) == scores(0) == []


def test_the_evidence_holds_the_duration():
    context = AnalysisContext(duration=lambda _: 1500)

    (signal,) = DETECTOR.analyze(ref(), context)

    assert signal.evidence == {"duration_ms": "1500"}


@pytest.mark.parametrize(
    "folder", ["Ringtones", "Notifications", "Alarms", "Music/ringtones", "Ringtones/Custom"]
)
def test_ringtones_notifications_and_alarms_are_left_alone(folder):
    sound = ref(Path("/sdcard") / folder / "ding.ogg")

    assert not DETECTOR.accepts(sound)
    assert scores(800, sound) == []


def test_an_excluded_file_is_not_asked_for_its_duration():
    def duration(_):
        raise AssertionError("read the duration of a ringtone")

    ringtone = ref(Path("/sdcard/Ringtones/ding.ogg"))

    assert DETECTOR.analyze(ringtone, AnalysisContext(duration=duration)) == []


@pytest.mark.parametrize(("duration_ms", "listed"), [(3150, True), (3151, False)])
def test_conservative_lists_audio_of_3_15_seconds_or_less(duration_ms, listed):
    context = AnalysisContext(duration=lambda _: duration_ms)
    audio = IndexedMedia(ref(), signals=tuple(DETECTOR.analyze(ref(), context)))

    (candidate,) = Ranker(*preset_thresholds(Preset.CONSERVATIVE)).rank([audio])

    assert candidate.is_candidate is listed


def test_other_folders_are_accepted():
    assert DETECTOR.accepts(ref())
    assert DETECTOR.accepts(ref(Path("/sdcard/Music/Ringtones of 2020.mp3")))


def test_at_the_default_threshold_every_signal_is_a_candidate():
    """The balanced threshold is the cut itself: a slider set lower flags nothing more."""
    (signal,) = DETECTOR.analyze(ref(), AnalysisContext(duration=lambda _: 4499))
    audio = IndexedMedia(ref(), signals=(signal,))

    (candidate,) = Ranker().rank([audio])

    assert candidate.is_candidate
    assert AUDIO_THRESHOLDS[Category.SHORT_AUDIO] == 0.5


@pytest.fixture
def index(tmp_path):
    with ImageIndex(tmp_path / "index.db") as index:
        yield index


@pytest.fixture
def device(tmp_path):
    root = tmp_path.resolve() / "device"
    notes = root / "WhatsApp/Media/WhatsApp Voice Notes/202401"
    notes.mkdir(parents=True)
    shutil.copy(FIXTURES / "tone-1500ms.opus", notes / "PTT-20240101-WA0001.opus")
    shutil.copy(FIXTURES / "tone-20s.opus", notes / "PTT-20240101-WA0002.opus")
    shutil.copy(FIXTURES / "broken.opus", notes / "PTT-20240101-WA0003.opus")
    (root / "Ringtones").mkdir()
    shutil.copy(FIXTURES / "tone-1s.wav", root / "Ringtones/ding.wav")
    return root


def flagged(index: ImageIndex) -> list[str]:
    return sorted(
        media.path.name
        for media in index.images({MediaType.AUDIO})
        if any(s.category is Category.SHORT_AUDIO for s in index.signals(media.path))
    )


def test_a_normal_run_flags_short_audio_once_its_duration_is_read(device, index):
    pipeline.run(device, index)

    assert flagged(index) == ["PTT-20240101-WA0001.opus"]
    # One whose duration does not read is not analyzed, so a later read can flag it.
    broken = device / "WhatsApp/Media/WhatsApp Voice Notes/202401/PTT-20240101-WA0003.opus"
    assert not index.is_analyzed(broken, DETECTOR.id, DETECTOR.version)
    assert pipeline.run(device, index).detector_runs == 0


def test_a_run_for_videos_alone_never_runs_it(device, index):
    pipeline.run(device, index, images=False, videos=True)

    assert flagged(index) == []

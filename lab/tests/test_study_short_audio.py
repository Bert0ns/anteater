import importlib.util
from pathlib import Path

from anteater_lab.labels import Decision, Label

_SCRIPT = Path(__file__).parents[1] / "scripts" / "study_short_audio.py"
_spec = importlib.util.spec_from_file_location("study_short_audio", _SCRIPT)
study = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(study)

NOTES = Path("/sdcard/WhatsApp/Media/WhatsApp Voice Notes/202401")


def label(path, decision):
    return Label("hash-" + str(path), path, decision)


def test_rows_count_the_labels_and_the_index_of_each_band_and_source():
    durations = {
        NOTES / "PTT-1.opus": 800,
        NOTES / "PTT-2.opus": 900,
        NOTES / "PTT-3.opus": 2_500,
        Path("/sdcard/Music/song.mp3"): 200_000,
    }
    labels = [
        label(NOTES / "PTT-1.opus", Decision.DELETE),
        label(NOTES / "PTT-3.opus", Decision.KEEP),
        label(Path("/sdcard/Music/song.mp3"), Decision.KEEP),
    ]

    rows = study.rows(labels, durations)

    assert rows[("voice notes", "< 1 s")] == study.Row(indexed=2, deletes=1, keeps=0)
    assert rows[("voice notes", "2-3 s")] == study.Row(indexed=1, deletes=0, keeps=1)
    assert rows[("other", ">= 30 s")] == study.Row(indexed=1, deletes=0, keeps=1)


def test_a_cut_says_what_flagging_every_file_under_it_would_catch_and_cost():
    durations = {Path(f"/a/{i}.opus"): ms for i, ms in enumerate([500, 1_500, 2_500, 4_000])}
    labels = [
        label(Path("/a/0.opus"), Decision.DELETE),
        label(Path("/a/1.opus"), Decision.KEEP),
        label(Path("/a/2.opus"), Decision.DELETE),
        label(Path("/a/3.opus"), Decision.DELETE),
    ]

    cut = study.cut(labels, durations, 3_000)

    # Two of the three deletes, one of the one keep, three of the four files in the index.
    assert cut == study.Cut(below_ms=3_000, recall=2 / 3, keeps_flagged=1, flagged=3)


def test_the_report_holds_no_path():
    durations = {NOTES / "PTT-1.opus": 800}
    labels = [label(NOTES / "PTT-1.opus", Decision.DELETE)]

    text = study.report(labels, durations)

    assert "PTT-1" not in text
    assert "< 1 s" in text


def test_the_report_is_written_where_asked_even_into_a_new_folder(tmp_path, monkeypatch, capsys):
    out = tmp_path / "new" / "folder" / "study.txt"
    monkeypatch.setattr(
        "sys.argv",
        [
            "study",
            *("--index", str(tmp_path / "index.sqlite")),
            *("--labels", str(tmp_path / "labels.sqlite")),
            *("--out", str(out)),
        ],
    )

    study.main()

    assert out.read_text() == capsys.readouterr().out

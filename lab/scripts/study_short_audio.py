"""Study how often a short audio file is one to delete (issue 626, docs/design.md 5), on the labels.

Run from lab/, after a scan that read the durations and a labelling session with `label --audio`:

    uv run python scripts/study_short_audio.py --out data/short_audio_study.txt

The index and the labels are only read. The report prints counts only, no paths, so it can be
pasted into the issue. Per duration band, for voice notes and for the other audio apart, it says
how many files the index holds and how many of the labeled ones are deletes and keeps. Then, for
each cut, what flagging every file shorter than it would catch: the share of the labeled deletes,
the labeled keeps it would flag too, and the files it would flag in the whole index. SHORT_AUDIO
is tuned on these numbers, or dropped if no cut catches deletes without flooding keeps.
"""

import argparse
from collections.abc import Mapping, Sequence
from dataclasses import dataclass
from pathlib import Path

from anteater_lab.index import ImageIndex
from anteater_lab.labeling import DURATION_BANDS_MS, band
from anteater_lab.labels import Decision, Label, LabelStore
from anteater_lab.model import MediaType

DATA = Path(__file__).resolve().parents[1] / "data"


@dataclass(frozen=True)
class Row:
    indexed: int = 0
    deletes: int = 0
    keeps: int = 0


@dataclass(frozen=True)
class Cut:
    below_ms: int
    recall: float | None
    """The share of the labeled deletes shorter than the cut, None with no labeled delete."""
    keeps_flagged: int
    flagged: int
    """The files in the index shorter than the cut."""


def source(path: Path) -> str:
    """ "voice notes" for a WhatsApp voice note, wherever it was copied, "other" for the rest."""
    voice = "Voice Notes" in path.parent.as_posix() or path.name.startswith("PTT-")
    return "voice notes" if voice else "other"


Durations = Mapping[Path, int | None]
"""Every audio file in the index, with its duration or None when it did not read."""


def rows(labels: Sequence[Label], durations: Durations) -> dict[tuple[str, str], Row]:
    """The counts by source and duration band. A file with no duration counts under "unknown",
    and the label of a file the index no longer holds is left out."""
    counts: dict[tuple[str, str], list[int]] = {}
    for path, duration in durations.items():
        counts.setdefault((source(path), band(duration)), [0, 0, 0])[0] += 1
    for label in labels:
        if label.path not in durations:
            continue
        key = (source(label.path), band(durations[label.path]))
        counts.setdefault(key, [0, 0, 0])[1 if label.decision is Decision.DELETE else 2] += 1
    order = [band(0), *(band(high) for high in DURATION_BANDS_MS), band(None)]
    keys = sorted(counts, key=lambda key: (key[0], order.index(key[1])))
    return {key: Row(*counts[key]) for key in keys}


def cut(labels: Sequence[Label], durations: Durations, below_ms: int) -> Cut:
    """What flagging every file shorter than `below_ms` would catch and cost. A file with no
    duration is never flagged, as SHORT_AUDIO would not flag it."""

    def short(path: Path) -> bool:
        duration = durations.get(path)
        return duration is not None and duration < below_ms

    deletes = [x for x in labels if x.path in durations and x.decision is Decision.DELETE]
    caught = sum(short(x.path) for x in deletes)
    keeps = sum(short(x.path) for x in labels if x.decision is Decision.KEEP)
    flagged = sum(short(path) for path in durations)
    return Cut(below_ms, caught / len(deletes) if deletes else None, keeps, flagged)


def report(labels: Sequence[Label], durations: Durations) -> str:
    lines = [f"{'source':<12} {'band':<9} {'indexed':>8} {'delete':>7} {'keep':>6}"]
    for (where, name), row in rows(labels, durations).items():
        lines.append(f"{where:<12} {name:<9} {row.indexed:>8} {row.deletes:>7} {row.keeps:>6}")
    lines += ["", f"{'below':<9} {'recall':>7} {'keeps':>6} {'flagged':>8}"]
    for below in DURATION_BANDS_MS:
        c = cut(labels, durations, below)
        recall = "-" if c.recall is None else f"{c.recall:.0%}"
        lines.append(f"{below / 1000:>5g} s   {recall:>7} {c.keeps_flagged:>6} {c.flagged:>8}")
    return "\n".join(lines)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--index", type=Path, default=DATA / "index.sqlite")
    parser.add_argument("--labels", type=Path, default=DATA / "labels.sqlite")
    parser.add_argument("--out", type=Path, help="also write the report here (under lab/data/)")
    args = parser.parse_args()
    with ImageIndex(args.index) as index, LabelStore(args.labels) as store:
        read = index.audio_durations()
        durations = {ref.path: read.get(ref.path) for ref in index.images({MediaType.AUDIO})}
        labels = [x for x in store.all() if x.media_type is MediaType.AUDIO]
    text = report(labels, durations)
    print(text)
    if args.out:
        args.out.parent.mkdir(parents=True, exist_ok=True)
        args.out.write_text(text + "\n")


if __name__ == "__main__":
    main()

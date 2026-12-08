"""Command line: `scan` analyzes images, `report` lists candidates, `label` opens the labeler,
`evaluate` measures recall on the labels."""

import argparse
import os
import sys
from datetime import datetime, tzinfo
from pathlib import Path
from zoneinfo import ZoneInfo

from anteater_lab import pipeline
from anteater_lab.evaluation import evaluate, format_report
from anteater_lab.index import ImageIndex
from anteater_lab.labeling import LabelingServer, audio_sample, clusters, sample, strata
from anteater_lab.labels import LabelStore
from anteater_lab.mobileclip import MobileClip
from anteater_lab.model import MediaType
from anteater_lab.ranker import THRESHOLDS, VIDEO_THRESHOLDS, Ranker

DATA = Path(__file__).resolve().parents[2] / "data"
"""lab/data/, which git ignores: the index and the labels hold paths of personal images."""
DEFAULT_INDEX = DATA / "index.sqlite"
DEFAULT_LABELS = DATA / "labels.sqlite"


def main(argv: list[str] | None = None) -> None:
    parser = argparse.ArgumentParser(prog="anteater-lab")
    parser.add_argument("--index", type=Path, default=DEFAULT_INDEX, help="SQLite index file")
    commands = parser.add_subparsers(dest="command", required=True)
    scan = commands.add_parser("scan", help="find and analyze every image under a folder")
    scan.add_argument("folder", type=Path)
    scan.add_argument("--jobs", type=int, default=os.cpu_count(), help="worker processes")
    scan.add_argument(
        "--no-embeddings",
        action="store_true",
        help="skip MobileCLIP, so no embeddings and no video frames (no model download)",
    )
    scan.add_argument(
        "--videos", action="store_true", help="also run the video steps, after the image steps"
    )
    scan.add_argument(
        "--only-videos",
        action="store_true",
        help='walk, then run only the video steps, as "Scan videos" does',
    )
    scan.add_argument(
        "--zone",
        type=ZoneInfo,
        help="time zone of the videos' capture times, such as Europe/Rome (default: the machine's)",
    )
    report = commands.add_parser("report", help="candidates per category")
    report.add_argument("--top", type=int, default=10, help="paths listed per category")
    label = commands.add_parser("label", help="label a sample of images in the browser")
    label.add_argument("--labels", type=Path, default=DEFAULT_LABELS, help="SQLite labels file")
    label.add_argument("--size", type=int, default=500, help="images in the sample")
    label.add_argument("--seed", type=int, default=0, help="change it for a new sample")
    label.add_argument("--port", type=int, default=8765)
    label.add_argument(
        "--clusters", action="store_true", help="show similar images as grids labeled at once"
    )
    kind = label.add_mutually_exclusive_group()
    kind.add_argument("--videos", action="store_true", help="label videos instead of images")
    kind.add_argument(
        "--audio",
        action="store_true",
        help="label audio files instead, as many of each duration band (run scan first)",
    )
    evaluate = commands.add_parser(
        "evaluate", help="recall on the labels, the sweep and the recall curve"
    )
    evaluate.add_argument("--labels", type=Path, default=DEFAULT_LABELS, help="SQLite labels file")
    evaluate.add_argument(
        "--out", type=Path, help="also write the report here (keep it under lab/data/)"
    )
    args = parser.parse_args(argv)

    args.index.parent.mkdir(parents=True, exist_ok=True)
    with ImageIndex(args.index) as index:
        if args.command == "scan":
            embedder = None if args.no_embeddings else MobileClip()
            _scan(index, args.folder, args.jobs, embedder, args.videos, args.only_videos, args.zone)
        elif args.command == "report":
            _report(index, args.top)
        elif args.command == "label":
            media_type = MediaType.VIDEO if args.videos else MediaType.IMAGE
            media_type = MediaType.AUDIO if args.audio else media_type
            _label(index, args.labels, args.size, args.seed, args.port, args.clusters, media_type)
        else:
            _evaluate(index, args.labels, args.out)


def _scan(
    index: ImageIndex,
    folder: Path,
    jobs: int,
    embedder: pipeline.Embedder | None,
    videos: bool,
    only_videos: bool,
    zone: tzinfo | None,
) -> None:
    if not folder.is_dir():
        sys.exit(f"not a folder: {folder}")
    videos = videos or only_videos
    # A container or a fresh VM runs in UTC, and its clips would land hours away from the EXIF
    # times of the photos beside them (docs/design.md, section 7).
    if videos and datetime.now().astimezone(zone).tzname() == "UTC":
        print("warning: capture times go to UTC; pass --zone for the phone's zone", file=sys.stderr)
    stats = pipeline.run(
        folder,
        index,
        embedder=embedder,
        jobs=jobs,
        progress=_progress,
        images=not only_videos,
        videos=videos,
        zone=zone,
    )
    print(
        f"\r\033[K{stats.images} images, {stats.videos} videos, {stats.audio} audio, "
        f"{stats.files} files, "
        f"{stats.new_or_changed} new or changed, "
        f"{stats.forgotten} gone, {stats.unreadable} unreadable, "
        f"{stats.detector_runs} detector runs, {stats.skipped} waiting for embeddings"
        + (f", {stats.no_video_track} without a video track" if videos else ""),
        file=sys.stderr,
    )
    # A video format the walk's list misses shows here (docs/design.md, section 4).
    brands = " ".join(f"{brand!r} {count}" for brand, count in sorted(stats.unknown_brands.items()))
    print(
        f"unknown containers: {sum(stats.unknown_brands.values())}"
        + (f" ({brands})" if brands else ""),
        file=sys.stderr,
    )
    for failure in stats.failures:
        print(f"failed: {failure}", file=sys.stderr)


def _progress(step: str, done: int, total: int) -> None:
    if done % 50 and done != total:
        return  # repaint now and then: thousands of terminal writes slow the run down
    count = f"{done}/{total}" if total else str(done)
    print(f"\r\033[K{step}: {count}", end="", file=sys.stderr, flush=True)


def _report(index: ImageIndex, top: int) -> None:
    images = index.indexed_media(MediaType.IMAGE)
    ranked = Ranker().rank(images)
    candidates = [c for c in ranked if c.is_candidate]
    print(f"{len(images)} images, {len(ranked)} to review, {len(candidates)} candidates")
    by_category = Ranker.by_category(candidates)
    for category, members in sorted(by_category.items(), key=lambda item: -len(item[1])):
        print(f"\n{category.value}: {len(members)}")
        for candidate in members[:top]:
            score = max(s.score for s in candidate.reasons if s.category is category)
            print(f"  {score:.2f}  {candidate.image.ref.path}")


def _label(
    index: ImageIndex,
    labels: Path,
    size: int,
    seed: int,
    port: int,
    grouped: bool,
    media_type: MediaType,
) -> None:
    with LabelStore(labels) as store:
        done = {label.path for label in store.all()}
        exclude = done | set(index.unreadable())
        if media_type is MediaType.AUDIO:
            # No detector flags audio yet: the sample spreads over durations instead (section 10).
            ranked = []
            durations = index.audio_durations()
            queue = audio_sample(index.images({MediaType.AUDIO}), durations, size, exclude, seed)
        else:
            ranked = Ranker().rank(index.indexed_media(media_type))
            queue = sample(ranked, size, exclude, seed)
        groups = []
        if grouped and media_type is MediaType.IMAGE:  # no grid shows a video
            groups = clusters(queue, index.embeddings(MobileClip.id, MobileClip.version))
        in_groups = {image for group in groups for image in group}
        groups += [[image] for image in queue if image not in in_groups]
        server = LabelingServer(groups, store, port, strata(ranked))
        print(
            f"{len(queue)} {media_type.value}s to label at http://127.0.0.1:{server.server_port}/"
        )
        print(f"{len(done)} labeled so far, stored in {labels}. Ctrl-C to stop.")
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            pass
        finally:
            server.server_close()


def _evaluate(index: ImageIndex, labels: Path, out: Path | None) -> None:
    """Images and videos apart: a video's recall must not hide in the images' (section 10)."""
    with LabelStore(labels) as store:
        every = store.all()
    text = format_report(
        evaluate(
            index.indexed_media(MediaType.IMAGE),
            [x for x in every if x.media_type is MediaType.IMAGE],
        )
    )
    if videos := [x for x in every if x.media_type is MediaType.VIDEO]:
        # A video's categories have the thresholds of their own where the video score is graded.
        thresholds = THRESHOLDS | VIDEO_THRESHOLDS
        text += "\n\nvideos\n" + format_report(
            evaluate(index.indexed_media(MediaType.VIDEO), videos, thresholds)
        )
    print(text)
    if out:
        out.write_text(text + "\n")


if __name__ == "__main__":
    main()

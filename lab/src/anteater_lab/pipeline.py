"""Analysis pipeline: scan → metadata → detectors that read no embedding → embeddings →
detectors that read one → group detectors, on the images, then the detectors of files and the group
detectors on the other files and on the audio, then the video steps when a run asks for them: the
video metadata, then the frames.

Every step stores its results as it goes and skips what the index already holds for the
same detector version, so an interrupted run resumes where it stopped and a second run on
unchanged data does no detector work.
"""

import contextlib
import multiprocessing
from bisect import bisect_left, bisect_right
from collections.abc import Callable, Sequence
from concurrent.futures import ProcessPoolExecutor
from dataclasses import dataclass, field, replace
from datetime import datetime, timedelta, tzinfo
from pathlib import Path
from typing import Protocol

import av
import numpy as np
import xxhash

from anteater_lab import hashing, pe_core
from anteater_lab.detectors import AnalysisContext, Detector, GroupDetector, blur
from anteater_lab.detectors.base import Photo, accepted_media_types
from anteater_lab.detectors.blur import BlurDetector
from anteater_lab.detectors.burst import BurstDetector
from anteater_lab.detectors.document import DocumentDetector
from anteater_lab.detectors.empty_temporary import EmptyTemporaryDetector
from anteater_lab.detectors.exact_duplicate import ExactDuplicateDetector
from anteater_lab.detectors.exposure import ExposureDetector
from anteater_lab.detectors.faces import FaceDetector
from anteater_lab.detectors.forwarded import ForwardedDetector
from anteater_lab.detectors.near_duplicate import NearDuplicateDetector
from anteater_lab.detectors.screenshot import ScreenshotDetector
from anteater_lab.detectors.short_audio import ShortAudioDetector
from anteater_lab.detectors.short_clips import ShortClipsDetector
from anteater_lab.detectors.sticker import StickerDetector
from anteater_lab.detectors.takes import TakesDetector
from anteater_lab.files import audio_or_file
from anteater_lab.folders import is_sticker_folder
from anteater_lab.frame_measures import hash_first_frame, measure_frame
from anteater_lab.frames import FRAMES_VERSION, frame_times, read_frames
from anteater_lab.imaging import Pixels
from anteater_lab.index import ImageIndex
from anteater_lab.metadata import (
    ImageMetadata,
    NoVideoTrack,
    UnreadableImage,
    UnreadableVideo,
    VideoMetadata,
    read_audio_duration_ms,
    read_metadata,
    read_video_metadata,
)
from anteater_lab.model import (
    PHOTOS_AND_VIDEOS,
    Category,
    FrameMeasures,
    MediaRef,
    MediaType,
    Signal,
)
from anteater_lab.sources import FilesystemMediaSource

DETECTORS: list[Detector] = [
    BlurDetector(),
    ExposureDetector(),
    ScreenshotDetector(),
    DocumentDetector(),
    ForwardedDetector(),
    FaceDetector(),
    StickerDetector(),
]
FILE_DETECTORS: list[EmptyTemporaryDetector | ShortAudioDetector] = [
    EmptyTemporaryDetector(),
    ShortAudioDetector(),
]
"""The detectors of single files and audio, run in the last phase of a normal run, after the
audio durations are read (docs/design.md, 5). Each says which of its media types it reads
(`accepts`)."""
GROUP_DETECTORS: list[GroupDetector] = [
    ExactDuplicateDetector(),
    NearDuplicateDetector(),
    BurstDetector(),
    TakesDetector(),
    ShortClipsDetector(),
]

SKIPPED_ON_STICKERS = frozenset({"blur", "exposure", "faces"})
"""The detectors that read no embedding and still skip a sticker. A sticker is listed under
STICKER only and its signal there already gives the highest likelihood, so blur and exposure
cannot change its place, and faces were not shown to order stickers (docs/design.md, 5)."""


def runs_on_stickers(detector: Detector) -> bool:
    """Whether a sticker runs `detector`: not one that reads the embedding, which a sticker
    never gets, nor one in SKIPPED_ON_STICKERS."""
    return (
        not getattr(detector, "uses_embeddings", False) and detector.id not in SKIPPED_ON_STICKERS
    )


Progress = Callable[[str, int, int], None]
"""Called with a step name, the items done and the items in total."""

VIDEO_GROUPS_STEP = "video_groups"
"""The step of the group detectors on videos, one for them all as in the app."""

AUDIO_DURATION_STEP = "audio_durations"
"""The step that reads the duration of audio files, in the normal run as in the app."""

EMBEDDING_CHUNK = 256
"""Images decoded per round before the model runs: bounds the memory held by decoded pixels."""
EMBEDDING_BATCH = 32
RECORD_BATCH = 300
"""Images the walk records in one transaction."""


class MissingEmbedding(LookupError):
    """The run has no embedding for this image: no embedder, or it could not decode it."""


class Embedder(Protocol):
    """Embeds images preprocessed by `pe_core.preprocess`, as `PeCore` does."""

    id: str
    version: int

    def embed_pixels(self, pixels: np.ndarray) -> np.ndarray: ...


@dataclass
class Stats:
    images: int = 0
    new_or_changed: int = 0
    forgotten: int = 0
    unreadable: int = 0
    detector_runs: int = 0
    """Per-image analyses, perceptual hashes and embeddings computed, plus group detector runs."""
    skipped: int = 0
    """Per-image analyses left for a run with embeddings."""
    failures: list[str] = field(default_factory=list)
    """Analyses that raised. They are not stored, so the next run retries them."""
    videos: int = 0
    """The videos the walk found."""
    files: int = 0
    """The files the walk found that are neither photos nor videos."""
    audio: int = 0
    """The audio files the walk found (docs/design.md, section 4)."""
    no_video_track: int = 0
    """Files the video step found to have no video track, which stay in the index as files."""
    durations_read: int = 0
    """Audio files whose duration this run read and stored."""
    no_duration: int = 0
    """Audio files whose duration did not read: they keep none, and the next run tries again."""
    unreadable_frames: int = 0
    """Videos the frames step marked because their frames do not read."""
    unknown_brands: dict[str, int] = field(default_factory=dict)
    """The ftyp and EBML files the walk sniffed and turned away, by the brand it did not know."""


def run(
    root: Path,
    index: ImageIndex,
    detectors: Sequence[Detector] = DETECTORS,
    group_detectors: Sequence[GroupDetector] = GROUP_DETECTORS,
    embedder: Embedder | None = None,
    jobs: int = 1,
    progress: Progress | None = None,
    record_batch: int = RECORD_BATCH,
    images: bool = True,
    videos: bool = False,
    zone: tzinfo | None = None,
) -> Stats:
    """Analyzes every image under `root`.

    Images under it that are gone leave the index, unless the scan could not list the root in
    full: then it cannot tell a deleted file from a folder it could not read.

    Every run walks and records images and videos. `images` and `videos` pick the steps after
    the walk, as the app's scans do (docs/design.md, section 4): the image steps alone by
    default, the video steps alone for "Scan videos", and both, videos after images, for a night
    pass after "Scan videos". A video's capture time goes to the local time of `zone`, the
    machine's own when None.

    Without an `embedder` no embeddings are computed. Per-image detectors that need one
    are skipped, without storing anything, so a later run with an embedder runs them.
    """
    progress = progress or (lambda step, done, total: None)
    root = root.resolve()
    stats = Stats()

    found = set()
    index.update_file_kinds()
    source = FilesystemMediaSource(root, index.indexed_for_walk)
    batch: list[MediaRef] = []
    for image in source.scan():
        found.add(image.path)
        batch.append(image)
        if len(batch) == record_batch:
            stats.new_or_changed += index.record_all(batch)
            batch.clear()
        progress("scan", len(found), 0)
    stats.new_or_changed += index.record_all(batch)
    walked = source.walked_roots
    index.set_head_rules_walked(walked)
    stats.unknown_brands = dict(source.unknown_brands)
    gone = [
        p
        for p in (i.path for i in index.images())
        if p not in found and any(p.is_relative_to(r) for r in walked)
    ]
    index.forget(gone)
    stats.forgotten = len(gone)

    if images:
        _image_steps(found, index, detectors, group_detectors, embedder, jobs, stats, progress)
    if videos:
        _video_steps(
            found, index, detectors, group_detectors, embedder, jobs, stats, progress, zone
        )
    media = [i for i in index.images() if i.path in found]
    stats.images = sum(i.media_type is MediaType.IMAGE for i in media)
    stats.videos = sum(i.media_type is MediaType.VIDEO for i in media)
    stats.files = sum(i.media_type is MediaType.FILE for i in media)
    stats.audio = sum(i.media_type is MediaType.AUDIO for i in media)
    stats.unreadable = len(set(index.unreadable()) & found)
    return stats


def _image_steps(
    found: set[Path],
    index: ImageIndex,
    detectors: Sequence[Detector],
    group_detectors: Sequence[GroupDetector],
    embedder: Embedder | None,
    jobs: int,
    stats: Stats,
    progress: Progress,
) -> None:
    """Every step after the walk for the images found, the group detectors last."""
    # The metadata read from an image header, and every step after it but the group detectors,
    # take images only: a video is recorded and nothing more (docs/design.md, section 4).
    pending = _stickers_last(index.without_metadata(MediaType.IMAGE))
    for done, image in enumerate(pending, 1):
        try:
            index.set_metadata(image.path, read_metadata(image.path))
        except UnreadableImage:
            index.set_unreadable(image.path)
        progress("metadata", done, len(pending))
    unreadable = set(index.unreadable())
    media = [i for i in index.images({MediaType.IMAGE}) if i.path in found]
    readable = [i for i in media if i.path not in unreadable]
    # The home screen lists candidates as soon as these are stored; the embeddings come after.
    fast = [d for d in detectors if not getattr(d, "uses_embeddings", False)]
    _analyze_each(
        _stickers_last(readable),
        fast,
        {},
        "detectors",
        index,
        jobs,
        stats,
        progress,
        before_embeddings=True,
    )
    # A sticker is listed under STICKER only (docs/design.md, 8), so neither PE-Core nor
    # text coverage runs on it.
    embeddable = [i for i in readable if not is_sticker_folder(i.path)]
    # A sticker scanned before those rules keeps results they no longer produce: drop them so
    # a library gives the same result either way.
    index.forget_analyses(
        [i.path for i in readable if is_sticker_folder(i.path)],
        [d.id for d in detectors if not runs_on_stickers(d)],
    )
    embeddings = {}
    if embedder is not None:
        _embed(embedder, index, detectors, embeddable, jobs, stats, progress)
        kept = {i.path for i in embeddable}
        embeddings = {
            path: vector
            for path, vector in index.embeddings(embedder.id, embedder.version).items()
            if path in kept
        }
    reading = [d for d in detectors if d not in fast]
    _analyze_each(
        embeddable,
        reading,
        embeddings,
        "embedded_detectors",
        index,
        jobs,
        stats,
        progress,
        before_embeddings=False,
    )

    _group_steps(
        MediaType.IMAGE,
        found,
        index,
        group_detectors,
        detectors,
        embedder,
        embeddings,
        stats,
        progress,
    )
    # The other files and the audio go through no step but these, which end a normal run
    # (sections 4 and 5). The durations come first: SHORT_AUDIO reads them.
    _audio_durations(found, index, stats, progress)
    _file_detectors(found, index, stats)
    for media_type in (MediaType.FILE, MediaType.AUDIO):
        _group_steps(media_type, found, index, group_detectors, (), None, {}, stats, progress)


def _file_detectors(found: set[Path], index: ImageIndex, stats: Stats) -> None:
    """Runs the detectors of files and audio on the ones each accepts and has not analyzed.
    Nothing is stored for the others, since a phone holds tens of thousands. An audio file is
    analyzed once its duration is known, so a later run that reads it analyzes it then."""
    durations = index.audio_durations()
    context = AnalysisContext(duration=lambda audio: durations.get(audio.path))
    for file in index.images({MediaType.FILE, MediaType.AUDIO}):
        if file.path not in found:
            continue
        if file.media_type is MediaType.AUDIO and file.path not in durations:
            continue
        for detector in FILE_DETECTORS:
            if (
                file.media_type not in detector.media_types
                or not detector.accepts(file)
                or index.is_analyzed(file.path, detector.id, detector.version)
            ):
                continue
            signals = detector.analyze(file, context)
            index.set_signals(file.path, detector.id, detector.version, signals)
            stats.detector_runs += 1


def _audio_durations(found: set[Path], index: ImageIndex, stats: Stats, progress: Progress) -> None:
    """Reads the duration of the audio files that have none, storing each as it goes, so a stopped
    run resumes where it was. One that does not read stays readable and listed, with no duration
    (docs/design.md, section 4)."""
    pending = [a for a in index.audio_without_duration() if a.path in found]
    for done, audio in enumerate(pending, 1):
        duration = read_audio_duration_ms(audio.path)
        if duration is None:
            stats.no_duration += 1
        else:
            index.set_duration(audio.path, duration)
            stats.durations_read += 1
        progress(AUDIO_DURATION_STEP, done, len(pending))


def _group_steps(
    media_type: MediaType,
    found: set[Path],
    index: ImageIndex,
    group_detectors: Sequence[GroupDetector],
    detectors: Sequence[Detector],
    embedder: Embedder | None,
    embeddings: dict[Path, np.ndarray],
    stats: Stats,
    progress: Progress,
    frames: dict[Path, list[np.ndarray]] | None = None,
) -> None:
    """Runs the group detectors that accept `media_type` on the files of that type, so a group
    never mixes types, and the runs on images, videos, audio and other files each keep their own
    fingerprint: none runs another's detectors again. `frames` holds the videos' stored
    frames, in the order of their times."""
    frames = frames or {}
    # Read once: a query per video would be slow on a large library, as it was for the images.
    video = media_type is MediaType.VIDEO
    videos = index.all_video_metadata() if video else {}
    stored = _StoredForClips(index, embedder) if video else None
    inputs = [i for i in index.images({media_type}) if i.path in found]
    # The exact detector skips an image whose content hash fails: the run stores those paths
    # with its fingerprint.
    hash_failed: set[str] = set()
    cached_content_hash = _cached_content_hash(index)

    def content_hash(image: MediaRef) -> str:
        try:
            return cached_content_hash(image)
        except OSError:
            hash_failed.add(str(image.path))
            raise

    def hashes(image: MediaRef) -> bool:
        try:
            cached_content_hash(image)
        except OSError:
            return False
        return True

    blur_detector = next(
        (d for d in detectors if getattr(d, "category", None) == Category.BLURRY), None
    )
    context = AnalysisContext(
        content_hash=content_hash,
        perceptual_hash=_stored_perceptual_hash(index),
        metadata=_metadata(index),
        video_metadata=_video_metadata(videos),
        frames=lambda video: frames.get(video.path, []),
        first_frame_hash=_cached_first_frame_hash(index),
        frame_measures=stored.measures if stored else (lambda video: ()),
        photos=stored.photos_near if stored else (lambda times, window_ms: ()),
        stored_inputs=stored.inputs if stored else (lambda: ""),
        embedding=_stored_embedding(embeddings),
        sharpness=_stored_sharpness(index, blur_detector),
    )
    # Embeddings change what group detectors can see: a run with them is a different run.
    model = f"{embedder.id}:{embedder.version}:{len(embeddings)}" if embedder else ""
    if media_type is MediaType.VIDEO:  # and so do a video's frames and capture times
        model = f"{embedder.id}:{embedder.version}:{FRAMES_VERSION}:{len(frames)}" if frames else ""
        # A capture time read again, as by a migration, is new input though no file changed.
        model += f":{sum(m.captured_instant is not None for m in videos.values())}"
    # A hash that failed on an earlier run is a result a group detector lacked. A video's is
    # computed by the detector that asks for it, so it is no new input.
    hashed = set() if video else index.hashed_paths()
    # Burst reads blur's stored measure: a new blur version is new input, though no file changed.
    blur_input = f"{blur_detector.id}:{blur_detector.version}" if blur_detector else ""
    for detector in group_detectors:
        if media_type not in accepted_media_types(detector):
            continue
        # The images keep the run they had, which a video run must not overwrite.
        images = media_type is MediaType.IMAGE
        run_id = detector.id if images else f"{detector.id}:{media_type.value}"
        step = VIDEO_GROUPS_STEP if video else detector.id
        # A run that finds no file has no work, unless an earlier one left a fingerprint to
        # replace: the same files put back must run again.
        no_files = media_type not in PHOTOS_AND_VIDEOS and not inputs
        if no_files and index.group_fingerprint(run_id, detector.version) is None:
            continue
        # A detector that reads more than its files, such as the photos beside a clip, adds its
        # own inputs: a new photo runs it again and no other group detector.
        extra = getattr(detector, "inputs_key", None)
        fingerprint = _fingerprint(
            inputs,
            f"{model}:{sum(i.path in hashed for i in inputs)}:{blur_input}"
            f"{':' + extra(context) if extra else ''}",
        )
        # Hashing again only what failed in the last run groups a file that has become
        # readable, without a run on every scan.
        failed = set(index.group_hash_failed(run_id, detector.version))
        if index.group_fingerprint(run_id, detector.version) == fingerprint and not any(
            hashes(i) for i in inputs if str(i.path) in failed
        ):
            continue
        progress(step, 0, 1)
        hash_failed.clear()
        signals = detector.analyze(inputs, context)
        index.set_signals_of_many(
            detector.id, detector.version, {i.path: signals.get(i, []) for i in inputs}
        )
        index.set_group_fingerprint(run_id, detector.version, fingerprint, sorted(hash_failed))
        stats.detector_runs += 1
        progress(step, 1, 1)


class _StoredForClips:
    """What SHORT_CLIPS reads from the index besides the videos. Each part loads when a detector
    asks for it, not before: a run that finds the detector up to date reads none of it."""

    def __init__(self, index: ImageIndex, embedder: Embedder | None) -> None:
        self._index = index
        self._embedder = embedder
        self._measures: dict[Path, list[FrameMeasures]] | None = None
        self._captures: dict[Path, datetime] | None = None

    def measures(self, video: MediaRef) -> Sequence[FrameMeasures]:
        if self._measures is None:
            self._measures = self._index.frame_measures(FRAMES_VERSION)
        return self._measures.get(video.path, ())

    def photos_near(self, times: Sequence[datetime], window_ms: int) -> list[Photo]:
        """The camera photos within `window_ms` of any of `times`, with their embeddings."""
        if self._captures is None:
            self._captures = self._index.camera_photo_captures()
        window = timedelta(milliseconds=window_ms)
        ordered = sorted(self._captures.items(), key=lambda item: item[1])
        stamps = [at for _, at in ordered]
        near = {}
        for time in times:
            start, end = bisect_left(stamps, time - window), bisect_right(stamps, time + window)
            near |= dict(ordered[start:end])
        embedder = self._embedder
        vectors = self._index.embeddings_of(embedder.id, embedder.version, near) if embedder else {}
        return [Photo(at, vectors.get(path)) for path, at in near.items()]

    def inputs(self) -> str:
        embedder = self._embedder
        model, version = (embedder.id, embedder.version) if embedder else ("", 0)
        return self._index.short_clip_inputs(model, version, FRAMES_VERSION)


def _video_steps(
    found: set[Path],
    index: ImageIndex,
    detectors: Sequence[Detector],
    group_detectors: Sequence[GroupDetector],
    embedder: Embedder | None,
    jobs: int,
    stats: Stats,
    progress: Progress,
    zone: tzinfo | None,
) -> None:
    """The video steps, which only a run asked for videos takes: the metadata, the per-video
    detectors that read no frame, then the frames, the detectors that read them and the group
    detectors that accept videos, which may read them too. The detectors that read no frame go
    before the frames, the longest step, so a run stopped there still has their signals. The
    ones that read them come after it, from the measures it stored: they take a moment, and
    they need no frame decoded again."""
    pending = index.without_metadata(MediaType.VIDEO)
    for done, video in enumerate(pending, 1):
        try:
            index.set_video_metadata(video.path, read_video_metadata(video.path, zone))
        except NoVideoTrack:
            # Neither an image nor a video: the walk does not sniff it again until it changes.
            index.record(replace(video, media_type=audio_or_file(video.path, video.size)))
            stats.no_video_track += 1
        except UnreadableVideo:
            index.set_unreadable(video.path)
        progress("video_metadata", done, len(pending))
    _video_detectors(found, index, detectors, stats, uses_frames=False)
    frames = {}
    if embedder is not None:
        _embed_frames(embedder, index, detectors, jobs, stats, progress)
        stored = index.frame_embeddings(embedder.id, embedder.version, FRAMES_VERSION)
        frames = {path: list(by_time.values()) for path, by_time in stored.items()}
    _video_detectors(found, index, detectors, stats, uses_frames=True)
    _group_steps(
        MediaType.VIDEO,
        found,
        index,
        group_detectors,
        (),
        embedder,
        {},
        stats,
        progress,
        frames,
    )


def _video_detectors(
    found: set[Path],
    index: ImageIndex,
    detectors: Sequence[Detector],
    stats: Stats,
    *,
    uses_frames: bool,
) -> None:
    """Runs the detectors that accept videos, and read frames or not as `uses_frames` says, on
    each video that lacks them. The ones that read none are given no embedding, so one that asks
    for it fails and is counted. The ones that read frames take only a video whose measures are
    stored: without them a video has nothing to analyze yet, and no empty result is stored."""
    selected = [
        d
        for d in detectors
        if MediaType.VIDEO in accepted_media_types(d)
        and getattr(d, "uses_frames", False) is uses_frames
    ]
    unreadable = set(index.unreadable())
    measures = index.frame_measures(FRAMES_VERSION) if uses_frames else {}
    context = AnalysisContext(frame_measures=lambda video: measures.get(video.path, ()))
    for video in index.images({MediaType.VIDEO}):
        if video.path not in found:
            continue
        if video.path in unreadable or (uses_frames and video.path not in measures):
            continue
        for detector in selected:
            if index.is_analyzed(video.path, detector.id, detector.version):
                continue
            try:
                signals = detector.analyze(video, context)
            except Exception as error:
                stats.failures.append(f"{video.path}: {detector.id}: {_describe(error)}")
                continue
            index.set_signals(video.path, detector.id, detector.version, signals)
            stats.detector_runs += 1


def _embed_frames(
    embedder: Embedder,
    index: ImageIndex,
    detectors: Sequence[Detector],
    jobs: int,
    stats: Stats,
    progress: Progress,
) -> None:
    """Embeds and measures the frames of each readable video with no frames at FRAMES_VERSION, or
    with one at a time `frame_times` does not give now. A video stores one frame a keyframe,
    so some of the times may be missing. A rule that adds times must bump FRAMES_VERSION, or the
    videos sampled before it keep their frames.

    A video whose frames do not read is marked, as an unreadable image is, and not decoded again
    until the file or FRAMES_VERSION changes. Any other error is a failure, and the next run tries
    it again, as an image whose embedding fails."""
    stored = index.sampled_times(embedder.id, embedder.version, FRAMES_VERSION)
    todo = []
    for video, duration_ms in index.read_videos(FRAMES_VERSION):
        times = frame_times(duration_ms)
        if not (video.path in stored and set(stored[video.path]) <= set(times)):
            todo.append((video, times))
    for done, ((video, _), pixels) in enumerate(
        zip(todo, _map(_frame_pixels, todo, jobs), strict=True), 1
    ):
        if pixels is None:
            index.set_frames_unreadable(video.path, FRAMES_VERSION)
            stats.unreadable_frames += 1
        elif isinstance(pixels, str):
            stats.failures.append(f"{video.path}: video_frames: {pixels}")
        else:
            inputs, measures = pixels
            vectors = embedder.embed_pixels(np.stack(list(inputs.values())))
            # A detector's result belongs to the frames it read: new ones mean analyzing again.
            index.set_frame_embeddings(
                video.path,
                embedder.id,
                embedder.version,
                FRAMES_VERSION,
                dict(zip(inputs, vectors, strict=True)),
                measures,
                forget=[d.id for d in detectors if getattr(d, "uses_frames", False)],
            )
            stats.detector_runs += len(inputs)
        progress("video_frames", done, len(todo))


def _frame_pixels(
    task: tuple[MediaRef, list[int]],
) -> tuple[dict[int, np.ndarray], dict[int, FrameMeasures]] | str | None:
    """Runs in a worker process: a video's frames by time, each preprocessed as an image is, and
    the measures of each, which is all of a frame the detectors keep. None when the file is there
    and its frames do not read, or the error as text."""
    video, times = task
    try:
        inputs, measures = {}, {}
        for time_ms, frame in read_frames(video.path, times):
            inputs[time_ms] = pe_core.model_input(frame)
            measures[time_ms] = measure_frame(frame)
        return inputs, measures
    except (UnreadableVideo, av.FFmpegError) as error:
        # A file moved since the walk, such as one the user trashed, is not the video's fault.
        return None if video.path.is_file() else _describe(error)
    except Exception as error:
        return _describe(error)


def _stickers_last(images: list[MediaRef]) -> list[MediaRef]:
    """The real images first: a sticker only delays them, since the home screen lists
    candidates as they are stored."""
    return sorted(images, key=lambda i: is_sticker_folder(i.path))


def _analyze_each(
    images: list[MediaRef],
    detectors: Sequence[Detector],
    embeddings: dict[Path, np.ndarray],
    step: str,
    index: ImageIndex,
    jobs: int,
    stats: Stats,
    progress: Progress,
    *,
    before_embeddings: bool,
) -> None:
    """Runs `detectors` on the images that lack them, a sticker only the ones that
    `runs_on_stickers`.

    The pass `before_embeddings` also computes the perceptual hashes, and a detector in it that
    asks for an embedding fails: it should have set `uses_embeddings`.
    """
    tasks = []
    for image in images:
        sticker = is_sticker_folder(image.path)
        todo = [
            d
            for d in detectors
            if image.media_type in accepted_media_types(d)
            and (not sticker or runs_on_stickers(d))
            and not index.is_analyzed(image.path, d.id, d.version)
        ]
        needs_phash = before_embeddings and index.perceptual_hash(image.path) is None
        if todo or needs_phash:
            tasks.append(
                (
                    image,
                    index.metadata(image.path),
                    embeddings.get(image.path),
                    todo,
                    needs_phash,
                    before_embeddings,
                )
            )
    for done, (image, results, phash) in enumerate(_map(_analyze, tasks, jobs), 1):
        for detector_id, version, outcome in results:
            if outcome is None:
                stats.skipped += 1
            elif isinstance(outcome, str):
                stats.failures.append(f"{image.path}: {detector_id}: {outcome}")
            else:
                index.set_signals(image.path, detector_id, version, outcome)
                stats.detector_runs += 1
        if isinstance(phash, str):
            stats.failures.append(f"{image.path}: perceptual hash: {phash}")
        elif phash is not None:
            index.set_perceptual_hash(image.path, phash)
            stats.detector_runs += 1
        progress(step, done, len(tasks))


def _analyze(
    task: tuple[MediaRef, ImageMetadata, np.ndarray | None, list[Detector], bool, bool],
) -> tuple[MediaRef, list[tuple[str, int, list[Signal] | str | None]], int | str | None]:
    """Runs in a worker process: metadata and embedding come along, the index stays in the
    parent.

    Errors come back as text, so one broken file does not stop a run over thousands. A
    detector that needs the missing embedding comes back as None.
    """
    image, metadata, embedding, detectors, needs_phash, before_embeddings = task
    # The task's pixels, shared by its detectors and the perceptual hash, and dropped with it.
    pixels = Pixels(image.path)
    context = AnalysisContext(
        metadata=lambda _: metadata,
        embedding=_no_embedding_yet
        if before_embeddings
        else _stored_embedding({image.path: embedding} if embedding is not None else {}),
        pixels=lambda other: pixels if other.path == image.path else Pixels(other.path),
    )
    outcomes = {}
    # From the largest draft side down, as in the app, where the sides that give one sample
    # size share a decode. The hash comes last, at 256.
    for i in sorted(
        range(len(detectors)),
        key=lambda i: getattr(detectors[i], "decode_side", 0) or 0,
        reverse=True,
    ):
        try:
            outcomes[i] = detectors[i].analyze(image, context)
        except MissingEmbedding:
            outcomes[i] = None
        except Exception as error:
            outcomes[i] = _describe(error)
    # Stored in the detectors' own order, so the index lists an image's signals as before.
    results = [(d.id, d.version, outcomes[i]) for i, d in enumerate(detectors)]
    phash = None
    if needs_phash:
        try:
            phash = hashing.perceptual_hash(image, pixels)
        except Exception as error:
            phash = _describe(error)
    return image, results, phash


def _no_embedding_yet(image: MediaRef) -> np.ndarray:
    raise RuntimeError(f"{image.path}: reads an embedding without uses_embeddings")


def _embed(
    embedder: Embedder,
    index: ImageIndex,
    detectors: Sequence[Detector],
    images: list[MediaRef],
    jobs: int,
    stats: Stats,
    progress: Progress,
) -> None:
    """Decodes in the worker processes; the model runs here, on all cores, in batches."""
    stored = index.embeddings(embedder.id, embedder.version).keys()
    todo = [image for image in images if image.path not in stored]
    for start in range(0, len(todo), EMBEDDING_CHUNK):
        chunk = todo[start : start + EMBEDDING_CHUNK]
        decoded = []
        for image, pixels in zip(chunk, _map(_preprocess, chunk, jobs), strict=True):
            if isinstance(pixels, str):
                stats.failures.append(f"{image.path}: embedding: {pixels}")
            else:
                decoded.append((image, pixels))
        for batch_start in range(0, len(decoded), EMBEDDING_BATCH):
            batch = decoded[batch_start : batch_start + EMBEDDING_BATCH]
            vectors = embedder.embed_pixels(np.stack([pixels for _, pixels in batch]))
            # A detector's result belongs to the embedding it read: a new one means analyzing again.
            index.forget_analyses(
                [image.path for image, _ in batch],
                [d.id for d in detectors if getattr(d, "uses_embeddings", False)],
            )
            index.set_embeddings(
                embedder.id,
                embedder.version,
                {image.path: v for (image, _), v in zip(batch, vectors, strict=True)},
            )
            stats.detector_runs += len(batch)
            progress("embeddings", start + batch_start + len(batch), len(todo))


def _preprocess(image: MediaRef) -> np.ndarray | str:
    try:
        return pe_core.preprocess(image.path)
    except Exception as error:
        return _describe(error)


def _describe(error: Exception) -> str:
    return f"{type(error).__name__}: {error}"


def _map(function, tasks, jobs):
    if jobs == 1:
        yield from map(function, tasks)
        return
    # Not fork: ONNX Runtime's threads would be copied mid-state into the children.
    with ProcessPoolExecutor(jobs, mp_context=multiprocessing.get_context("forkserver")) as pool:
        yield from pool.map(function, tasks, chunksize=4)


def _cached_content_hash(index: ImageIndex) -> Callable[[MediaRef], str]:
    def content_hash(image: MediaRef) -> str:
        digest = index.content_hash(image.path)
        if digest is None:
            digest = hashing.content_hash(image)
            index.set_content_hash(image.path, digest)
        return digest

    return content_hash


def _cached_first_frame_hash(index: ImageIndex) -> Callable[[MediaRef], int | None]:
    """Computed for the videos a detector asks about, not in a step of its own: few videos have
    another of their length that looks like them."""
    unread: set[Path] = set()

    def first_frame_hash(video: MediaRef) -> int | None:
        if video.path in unread:
            return None
        phash = index.perceptual_hash(video.path)
        if phash is None:
            try:
                phash = hash_first_frame(video.path)
            except Exception:  # PyAV raises many types: the detector does without it
                unread.add(video.path)
                return None
            index.set_perceptual_hash(video.path, phash)
        return phash

    return first_frame_hash


def _stored_perceptual_hash(index: ImageIndex) -> Callable[[MediaRef], int]:
    """Hashes come from the worker step; an image without one could not be decoded."""

    def perceptual_hash(image: MediaRef) -> int:
        phash = index.perceptual_hash(image.path)
        if phash is None:
            raise UnreadableImage(image.path)
        return phash

    return perceptual_hash


def _stored_embedding(embeddings: dict[Path, np.ndarray]) -> Callable[[MediaRef], np.ndarray]:
    def embedding(image: MediaRef) -> np.ndarray:
        found = embeddings.get(image.path)
        if found is None:
            raise MissingEmbedding(image.path)
        return found

    return embedding


def _stored_sharpness(
    index: ImageIndex, blur_detector: Detector | None
) -> Callable[[MediaRef], float]:
    """Burst ranks its shots by the measure blur stored, and decodes a shot again only when
    blur left none."""

    def sharpness(image: MediaRef) -> float:
        if blur_detector is not None:
            for signal in index.signals(image.path):
                if (signal.detector_id, signal.detector_version) == (
                    blur_detector.id,
                    blur_detector.version,
                ):
                    with contextlib.suppress(KeyError, ValueError):
                        return float(signal.evidence[blur.PEAK_VARIANCE_KEY])
        return blur.peak_variance(image)

    return sharpness


def _metadata(index: ImageIndex) -> Callable[[MediaRef], ImageMetadata]:
    def metadata(image: MediaRef) -> ImageMetadata:
        found = index.metadata(image.path)
        if found is None:
            raise UnreadableImage(image.path)
        return found

    return metadata


def _video_metadata(videos: dict[Path, VideoMetadata]) -> Callable[[MediaRef], VideoMetadata]:
    def metadata(video: MediaRef) -> VideoMetadata:
        found = videos.get(video.path)
        if found is None:
            raise UnreadableVideo(video.path)
        return found

    return metadata


def _fingerprint(images: Sequence[MediaRef], inputs: str) -> str:
    digest = xxhash.xxh3_64(inputs.encode())
    for image in sorted(images, key=lambda i: str(i.path)):
        digest.update(f"{image.path}\0{image.size}\0{image.mtime_ns}\n".encode())
    return digest.hexdigest()

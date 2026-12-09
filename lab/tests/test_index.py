import sqlite3
from dataclasses import replace
from datetime import datetime
from pathlib import Path

import numpy as np
import pytest

from anteater_lab import index as index_module
from anteater_lab.detectors import GROUP_KEY, ROLE_KEY, Role
from anteater_lab.files import FILE_KINDS_VERSION, FileKind
from anteater_lab.index import ImageIndex, IndexVersionError
from anteater_lab.metadata import ImageMetadata, VideoMetadata
from anteater_lab.model import (
    PHOTOS_AND_VIDEOS,
    Category,
    FrameMeasures,
    MediaRef,
    MediaType,
    Protection,
    ReviewState,
    Signal,
)
from anteater_lab.ranker import Ranker
from anteater_lab.sources import HEAD_RULES_VERSION

PHOTO = MediaRef(Path("/photos/a.jpg"), 100, 1)
META = ImageMetadata(4000, 3000, "image/jpeg", "Google", "Pixel 8", datetime(2024, 5, 1, 10, 20))
VIDEO = MediaRef(Path("/videos/v.mp4"), 900, 1, MediaType.VIDEO)
VIDEO_META = VideoMetadata(
    1080,
    1920,
    12_345,
    29.97,
    8_000_000,
    True,
    "video/hevc",
    True,
    datetime(2024, 5, 1, 12, 20),
    1714558800000,
)
BLUR = Signal("blur", 1, Category.BLURRY, 0.7, {"variance": "12.5"})


@pytest.fixture
def index():
    with ImageIndex(":memory:") as index:
        yield index


def test_record_reports_new_and_changed_images(index):
    assert index.record(PHOTO)
    assert not index.record(PHOTO)
    assert index.record(MediaRef(PHOTO.path, 101, 1))
    assert index.record(MediaRef(PHOTO.path, 101, 2))
    assert index.images() == [MediaRef(PHOTO.path, 101, 2)]


def test_record_all_counts_the_new_and_changed_images_and_leaves_the_rest(index):
    other = MediaRef(Path("/photos/b.jpg"), 5, 5)
    fresh = MediaRef(Path("/photos/c.jpg"), 7, 7)
    index.record(PHOTO)
    index.record(other)
    index.set_metadata(other.path, META)

    changed_other = MediaRef(other.path, 6, 5)
    assert index.record_all([PHOTO, changed_other, fresh]) == 2

    assert index.images() == [PHOTO, changed_other, fresh]
    assert index.metadata(other.path) is None  # the changed one was reset, like record does


def test_a_batch_that_fails_part_way_leaves_the_index_as_it_was(index):
    index.record(PHOTO)

    def batch():
        yield MediaRef(Path("/photos/new-0.jpg"), 1, 1)
        yield MediaRef(Path("/photos/new-1.jpg"), 1, 1)
        raise OSError("disk full")

    with pytest.raises(OSError):
        index.record_all(batch())

    assert index.images() == [PHOTO]


def test_changed_image_drops_its_stale_data_but_keeps_the_review_decision(index):
    index.record(PHOTO)
    index.set_metadata(PHOTO.path, META)
    index.set_unreadable(PHOTO.path)
    index.set_content_hash(PHOTO.path, "0123abcd")
    index.set_perceptual_hash(PHOTO.path, 42)
    index.set_embeddings("clip", 1, {PHOTO.path: np.ones(4)})
    index.set_signals(PHOTO.path, "blur", 1, [BLUR])
    index.set_review_state(PHOTO.path, ReviewState.KEPT)

    index.record(MediaRef(PHOTO.path, 200, 5))  # edited, or just touched by a sync tool

    assert index.metadata(PHOTO.path) is None
    assert index.unreadable() == []
    assert index.content_hash(PHOTO.path) is None
    assert index.perceptual_hash(PHOTO.path) is None
    assert index.embeddings("clip", 1) == {}
    assert index.signals(PHOTO.path) == []
    assert not index.is_analyzed(PHOTO.path, "blur", 1)
    assert index.review_state(PHOTO.path) is ReviewState.KEPT


@pytest.mark.parametrize("meta", [META, ImageMetadata(1080, 2400, "image/png")])
def test_metadata_round_trip(index, meta):
    index.record(PHOTO)
    index.set_metadata(PHOTO.path, meta)

    assert index.metadata(PHOTO.path) == meta


@pytest.mark.parametrize(
    "meta", [VIDEO_META, VideoMetadata(640, 480, None, None, None, False, None, False)]
)
def test_video_metadata_round_trip(index, meta):
    index.record(VIDEO)
    index.set_video_metadata(VIDEO.path, meta)

    assert index.video_metadata(VIDEO.path) == meta
    assert index.without_metadata(MediaType.VIDEO) == []


def test_a_video_shares_the_capture_time_column_of_an_image(index):
    index.record(VIDEO)
    index.set_video_metadata(VIDEO.path, VIDEO_META)

    assert index.metadata(VIDEO.path).captured_at == VIDEO_META.captured_at


def test_a_changed_video_drops_its_metadata(index):
    index.record(VIDEO)
    index.set_video_metadata(VIDEO.path, VIDEO_META)

    index.record(MediaRef(VIDEO.path, 901, 2, MediaType.VIDEO))

    assert index.video_metadata(VIDEO.path) is None
    assert index.without_metadata(MediaType.VIDEO) == [
        MediaRef(VIDEO.path, 901, 2, MediaType.VIDEO)
    ]


AUDIO = MediaRef(Path("/sdcard/Music/song.mp3"), 900, 1, MediaType.AUDIO)


def test_the_audio_without_a_duration_wait_for_one_and_a_changed_file_loses_it(index):
    index.record_all([AUDIO, PHOTO, VIDEO])
    assert index.audio_without_duration() == [AUDIO]

    index.set_duration(AUDIO.path, 4_200)

    assert index.audio_without_duration() == []
    assert index.audio_durations() == {AUDIO.path: 4_200}
    changed = MediaRef(AUDIO.path, 901, 2, MediaType.AUDIO)
    index.record(changed)
    assert index.audio_durations() == {}
    assert index.audio_without_duration() == [changed]


def test_a_trashed_audio_file_is_not_read(index):
    index.record(AUDIO)
    index.set_review_state(AUDIO.path, ReviewState.TRASHED)

    assert index.audio_without_duration() == []


def test_content_hash_round_trip(index):
    index.record(PHOTO)
    assert index.content_hash(PHOTO.path) is None
    assert index.perceptual_hash(PHOTO.path) is None

    index.set_content_hash(PHOTO.path, "0123abcd")

    assert index.content_hash(PHOTO.path) == "0123abcd"


def test_perceptual_hash_round_trip_uses_all_64_bits(index):
    index.record(PHOTO)
    assert index.perceptual_hash(PHOTO.path) is None

    index.set_perceptual_hash(PHOTO.path, 2**64 - 1)

    assert index.perceptual_hash(PHOTO.path) == 2**64 - 1


def test_embeddings_are_stored_per_model_version(index):
    index.record(PHOTO)
    vector = np.array([0.5, -0.25, 1.0], dtype=np.float32)

    index.set_embeddings("clip", 2, {PHOTO.path: vector})

    [(path, stored)] = index.embeddings("clip", 2).items()
    assert path == PHOTO.path
    np.testing.assert_array_equal(stored, vector)
    assert index.embeddings("clip", 1) == {}


def test_read_videos_are_the_readable_ones_with_metadata_out_of_the_trash(index):
    waiting, unreadable, trashed = (
        MediaRef(Path(f"/videos/{name}.mp4"), 5, 5, MediaType.VIDEO)
        for name in ("waiting", "unreadable", "trashed")
    )
    for video in (VIDEO, waiting, unreadable, trashed, PHOTO):
        index.record(video)
    for video in (VIDEO, trashed):
        index.set_video_metadata(video.path, VIDEO_META)
    index.set_unreadable(unreadable.path)
    index.set_review_state(trashed.path, ReviewState.TRASHED)

    assert index.read_videos(1) == [(VIDEO, 12_345)]


def test_a_video_whose_frames_did_not_read_waits_for_a_new_frame_version_or_a_change(index):
    index.record(VIDEO)
    index.set_video_metadata(VIDEO.path, VIDEO_META)

    index.set_frames_unreadable(VIDEO.path, 1)

    assert index.read_videos(1) == []
    assert index.read_videos(2) == [(VIDEO, 12_345)]
    changed = MediaRef(VIDEO.path, 901, 2, MediaType.VIDEO)
    index.record(changed)
    index.set_video_metadata(VIDEO.path, VIDEO_META)
    assert index.read_videos(1) == [(changed, 12_345)]


def test_frame_embeddings_are_stored_per_video_time_model_version_and_frame_version(index):
    index.record(VIDEO)
    first, last = np.array([1, 0], np.float32), np.array([0, 1], np.float32)

    index.set_frame_embeddings(VIDEO.path, "clip", 2, 1, {300: first, 700: last})

    [(path, frames)] = index.frame_embeddings("clip", 2, 1).items()
    assert path == VIDEO.path
    assert list(frames) == [300, 700]
    np.testing.assert_array_equal(frames[700], last)
    assert index.sampled_times("clip", 2, 1) == {VIDEO.path: [300, 700]}
    assert index.frame_embeddings("clip", 1, 1) == {}
    assert index.frame_embeddings("clip", 2, 2) == {}
    assert index.sampled_times("clip", 2, 2) == {}


def test_storing_a_video_s_frames_again_replaces_them_all(index):
    index.record(VIDEO)
    index.set_frame_embeddings(VIDEO.path, "clip", 1, 1, {300: np.ones(2, np.float32)})

    index.set_frame_embeddings(VIDEO.path, "clip", 1, 2, {500: np.zeros(2, np.float32)})

    assert index.sampled_times("clip", 1, 2) == {VIDEO.path: [500]}
    assert index.sampled_times("clip", 1, 1) == {}


def test_a_changed_video_drops_its_frames(index):
    index.record(VIDEO)
    index.set_frame_embeddings(VIDEO.path, "clip", 1, 1, {300: np.ones(2, np.float32)})

    index.record(MediaRef(VIDEO.path, 901, 2, MediaType.VIDEO))

    assert index.frame_embeddings("clip", 1, 1) == {}


def test_the_measures_of_the_frames_are_stored_with_them_and_replaced_with_them(index):
    index.record(VIDEO)
    vector = np.ones(2, np.float32)
    sharp = FrameMeasures(900.0, 5, 20, 200, 240, faces=2, face_confidence=0.8, face_area=0.1)
    dark = FrameMeasures(0.0, 0, 0, 2, 3)

    both = {700: vector, 300: vector}
    index.set_frame_embeddings(VIDEO.path, "clip", 1, 3, both, {700: dark, 300: sharp})

    assert index.frame_measures(3) == {VIDEO.path: [sharp, dark]}  # in the order of the times
    assert index.frame_measures(2) == {}
    index.set_frame_embeddings(VIDEO.path, "clip", 1, 4, {500: vector}, {500: dark})
    assert index.frame_measures(3) == {}
    assert index.frame_measures(4) == {VIDEO.path: [dark]}


def test_new_frames_forget_what_the_named_detectors_stored_in_the_same_transaction(index):
    index.record(VIDEO)
    index.set_signals(VIDEO.path, "blur", 1, [BLUR])
    index.set_signals(VIDEO.path, "forwarded", 1, [])

    index.set_frame_embeddings(
        VIDEO.path, "clip", 1, 1, {300: np.ones(2, np.float32)}, forget=["blur"]
    )

    assert not index.is_analyzed(VIDEO.path, "blur", 1)
    assert index.is_analyzed(VIDEO.path, "forwarded", 1)


def test_a_changed_video_drops_the_measures_of_its_frames(index):
    index.record(VIDEO)
    measures = {300: FrameMeasures(1.0, 1, 2, 3, 4)}
    index.set_frame_embeddings(VIDEO.path, "clip", 1, 1, {300: np.ones(2, np.float32)}, measures)

    index.record(MediaRef(VIDEO.path, 901, 2, MediaType.VIDEO))

    assert index.frame_measures(1) == {}


def test_deleting_the_embeddings_leaves_the_rest_of_the_index_as_it_was(index):
    other = MediaRef(Path("/photos/b.jpg"), 5, 5)
    index.record(PHOTO)
    index.record(other)
    index.set_embeddings(
        "clip", 1, {PHOTO.path: np.ones(2, np.float32), other.path: np.ones(2, np.float32)}
    )
    index.record(VIDEO)
    index.set_frame_embeddings(VIDEO.path, "clip", 1, 1, {300: np.ones(2, np.float32)})
    index.set_signals(PHOTO.path, "blur", 1, [BLUR])
    index.set_review_state(PHOTO.path, ReviewState.KEPT)
    index.exclude_folder(Path("/photos/memes"))

    index.delete_embeddings()

    assert index.embeddings("clip", 1) == {}
    assert index.frame_embeddings("clip", 1, 1) == {}  # a video's frames are analysis data too
    assert index.images() == [PHOTO, other, VIDEO]
    assert index.signals(PHOTO.path) == [BLUR]
    assert index.is_analyzed(PHOTO.path, "blur", 1)
    assert index.review_state(PHOTO.path) == ReviewState.KEPT
    assert index.excluded_folders() == [Path("/photos/memes")]


def test_forgetting_analyses_drops_the_signals_of_the_chosen_detectors_only(index):
    index.record(PHOTO)
    index.set_signals(PHOTO.path, "blur", 1, [BLUR])
    index.set_signals(PHOTO.path, "document", 1, [Signal("document", 1, Category.DOCUMENT, 0.9)])

    index.forget_analyses([PHOTO.path], ["document"])

    assert not index.is_analyzed(PHOTO.path, "document", 1)
    assert index.signals(PHOTO.path) == [BLUR]


def test_signals_are_stored_per_detector_version(index):
    index.record(PHOTO)
    screenshot = Signal("screenshot", 3, Category.SCREENSHOT, 0.9)
    index.set_signals(PHOTO.path, "screenshot", 3, [screenshot])
    index.set_signals(PHOTO.path, "blur", 1, [Signal("blur", 1, Category.BLURRY, 0.2)])

    index.set_signals(PHOTO.path, "blur", 2, [BLUR])

    assert sorted(index.signals(PHOTO.path), key=lambda s: s.detector_id) == [BLUR, screenshot]
    assert index.is_analyzed(PHOTO.path, "blur", 2)
    assert not index.is_analyzed(PHOTO.path, "blur", 1)


def test_detector_with_no_signals_still_counts_as_analyzed(index):
    index.record(PHOTO)
    index.set_signals(PHOTO.path, "blur", 1, [])

    assert index.is_analyzed(PHOTO.path, "blur", 1)


def test_review_state_persists(tmp_path):
    db = tmp_path / "index.sqlite"
    with ImageIndex(db) as index:
        index.record(PHOTO)
        assert index.review_state(PHOTO.path) is ReviewState.UNREVIEWED
        index.set_review_state(PHOTO.path, ReviewState.KEPT)

    with ImageIndex(db) as index:
        assert index.review_state(PHOTO.path) is ReviewState.KEPT


@pytest.mark.parametrize(
    "call",
    [
        lambda index: index.set_metadata(PHOTO.path, META),
        lambda index: index.set_video_metadata(PHOTO.path, VIDEO_META),
        lambda index: index.set_content_hash(PHOTO.path, "0123abcd"),
        lambda index: index.set_unreadable(PHOTO.path),
        lambda index: index.set_perceptual_hash(PHOTO.path, 42),
        lambda index: index.perceptual_hash(PHOTO.path),
        lambda index: index.content_hash(PHOTO.path),
        lambda index: index.set_signals(PHOTO.path, "blur", 1, [BLUR]),
        lambda index: index.set_review_state(PHOTO.path, ReviewState.KEPT),
        lambda index: index.review_state(PHOTO.path),
    ],
    ids=[
        "set_metadata",
        "set_video_metadata",
        "set_content_hash",
        "set_unreadable",
        "set_perceptual_hash",
        "perceptual_hash",
        "content_hash",
        "set_signals",
        "set_review_state",
        "review_state",
    ],
)
def test_unrecorded_image_raises_key_error(index, call):
    with pytest.raises(KeyError):
        call(index)


def test_keeping_records_the_current_signals(index):
    index.record(PHOTO)
    index.set_signals(PHOTO.path, "blur", 1, [BLUR])

    index.set_review_state(PHOTO.path, ReviewState.KEPT)
    index.set_signals(PHOTO.path, "blur", 2, [Signal("blur", 2, Category.BLURRY, 0.9)])

    [image] = index.indexed_media()
    assert image.review_state is ReviewState.KEPT
    assert image.signals == (Signal("blur", 2, Category.BLURRY, 0.9),)
    assert image.seen_when_kept == {BLUR.identity}


def group(group_id, role):
    score = 0.0 if role == Role.BEST else 0.8
    evidence = {GROUP_KEY: group_id, ROLE_KEY: role}
    return Signal("near_duplicate", 1, Category.NEAR_DUPLICATE, score, evidence)


def test_a_first_result_after_the_keep_counts_as_seen_and_a_later_group_does_not(index):
    index.record(PHOTO)
    index.set_signals(PHOTO.path, "blur", 1, [BLUR])
    index.set_review_state(PHOTO.path, ReviewState.KEPT)

    index.set_signals(PHOTO.path, "near_duplicate", 1, [group("g", Role.BEST)])
    [image] = index.indexed_media()
    assert image.seen_when_kept == {BLUR.identity, group("g", Role.BEST).identity}
    assert Ranker().rank([image]) == []

    index.set_signals(PHOTO.path, "near_duplicate", 1, [group("g", Role.INFERIOR)])
    [image] = index.indexed_media()
    assert image.seen_when_kept == {BLUR.identity, group("g", Role.BEST).identity}
    assert [c.image.ref.path for c in Ranker().rank([image])] == [PHOTO.path]


def test_a_first_result_for_an_image_that_is_not_kept_is_not_recorded(index):
    index.record(PHOTO)

    index.set_signals(PHOTO.path, "blur", 1, [BLUR])

    [image] = index.indexed_media()
    assert image.seen_when_kept == frozenset()


def test_leaving_kept_forgets_the_recorded_signals(index):
    index.record(PHOTO)
    index.set_signals(PHOTO.path, "blur", 1, [BLUR])
    index.set_review_state(PHOTO.path, ReviewState.KEPT)

    index.set_review_state(PHOTO.path, ReviewState.UNREVIEWED)

    [image] = index.indexed_media()
    assert image.seen_when_kept == frozenset()


def test_indexed_media_lists_unanalyzed_images_too(index):
    index.record(PHOTO)
    other = MediaRef(Path("/photos/b.jpg"), 5, 5)
    index.record(other)
    index.set_signals(other.path, "blur", 1, [BLUR])

    assert [(i.ref, i.signals) for i in index.indexed_media()] == [(PHOTO, ()), (other, (BLUR,))]


def test_a_video_is_recorded_with_its_media_type_and_indexed_media_gives_it_with_that_type(index):
    index.record_all([PHOTO, VIDEO])

    assert index.images() == [PHOTO, VIDEO]
    assert [i.ref for i in index.indexed_media()] == [PHOTO, VIDEO]
    assert [i.ref for i in index.indexed_media(MediaType.IMAGE)] == [PHOTO]
    assert [i.ref for i in index.indexed_media(MediaType.VIDEO)] == [VIDEO]


def test_videos_are_listed_apart_for_labeling_and_evaluation(index):
    index.record_all([PHOTO, VIDEO])
    index.set_review_state(VIDEO.path, ReviewState.KEPT)

    [video] = index.indexed_media(MediaType.VIDEO)

    assert video.ref == VIDEO
    assert video.review_state is ReviewState.KEPT


def test_a_file_whose_media_type_changed_with_its_size_is_recorded_with_the_new_one(index):
    index.record(PHOTO)
    video = MediaRef(PHOTO.path, 900, 1, MediaType.VIDEO)

    assert index.record(video)

    assert index.images() == [video]


def test_images_without_metadata_leave_out_unreadable_ones(index):
    other = MediaRef(Path("/photos/b.jpg"), 5, 5)
    broken = MediaRef(Path("/photos/c.jpg"), 5, 5)
    for image in [PHOTO, other, broken]:
        index.record(image)
    index.set_metadata(PHOTO.path, META)
    index.set_unreadable(broken.path)

    assert index.without_metadata(MediaType.IMAGE) == [other]
    assert index.unreadable() == [broken.path]


def test_forget_removes_an_image_and_its_data(index):
    index.record(PHOTO)
    index.set_signals(PHOTO.path, "blur", 1, [BLUR])

    index.forget([PHOTO.path])

    assert index.images() == []
    assert index.signals(PHOTO.path) == []


def test_signals_of_many_images_at_once(index):
    other = MediaRef(Path("/photos/b.jpg"), 5, 5)
    index.record(PHOTO)
    index.record(other)

    index.set_signals_of_many("blur", 1, {PHOTO.path: [BLUR], other.path: []})

    assert index.signals(PHOTO.path) == [BLUR]
    assert index.is_analyzed(other.path, "blur", 1)


def test_signals_of_many_store_nothing_if_one_image_is_missing(index):
    index.record(PHOTO)

    with pytest.raises(KeyError):
        index.set_signals_of_many("blur", 1, {PHOTO.path: [BLUR], Path("/nope.jpg"): []})

    assert index.signals(PHOTO.path) == []


def test_hashed_paths_lists_the_images_that_have_a_perceptual_hash(index):
    other = MediaRef(Path("/photos/b.jpg"), 100, 1)
    index.record(PHOTO)
    index.record(other)

    index.set_perceptual_hash(PHOTO.path, 0xFF)

    assert index.hashed_paths() == {PHOTO.path}


def test_group_fingerprint_is_per_detector_version(index):
    assert index.group_fingerprint("exact_duplicate", 1) is None

    index.set_group_fingerprint("exact_duplicate", 1, "abc")

    assert index.group_fingerprint("exact_duplicate", 1) == "abc"
    assert index.group_fingerprint("exact_duplicate", 2) is None


def test_a_group_fingerprint_keeps_the_paths_whose_content_hash_failed(index):
    assert index.group_hash_failed("exact_duplicate", 1) == []

    index.set_group_fingerprint(
        "exact_duplicate", 1, "abc", ["/photos/a [1].jpg", '/photos/b"\n.jpg']
    )

    assert index.group_fingerprint("exact_duplicate", 1) == "abc"
    assert index.group_hash_failed("exact_duplicate", 1) == [
        "/photos/a [1].jpg",
        '/photos/b"\n.jpg',
    ]

    index.set_group_fingerprint("exact_duplicate", 1, "def")

    assert index.group_fingerprint("exact_duplicate", 1) == "def"
    assert index.group_hash_failed("exact_duplicate", 1) == []


NOTES = MediaRef(Path("/photos/notes.pdf"), 7, 1, MediaType.FILE)
SONG = MediaRef(Path("/music/song.mp3"), 9, 1, MediaType.AUDIO)


def test_a_file_is_recorded_with_its_kind_and_a_photo_or_video_with_none(index):
    index.record_all([PHOTO, VIDEO, NOTES])

    assert index.images() == [PHOTO, NOTES, VIDEO]
    assert index.file_kind(NOTES.path) is FileKind.DOCUMENT
    assert index.file_kind(PHOTO.path) is None
    assert index.file_kind(VIDEO.path) is None


def test_a_photo_or_video_step_reads_only_its_media_type(index):
    index.record_all([PHOTO, VIDEO, NOTES])

    assert index.images({MediaType.IMAGE}) == [PHOTO]
    assert index.images(PHOTOS_AND_VIDEOS) == [PHOTO, VIDEO]
    assert index.without_metadata(MediaType.IMAGE) == [PHOTO]
    assert index.without_metadata(MediaType.VIDEO) == [VIDEO]


def test_an_audio_file_is_recorded_with_no_kind(index):
    index.record_all([PHOTO, SONG])

    assert index.images({MediaType.AUDIO}) == [SONG]
    assert index.file_kind(SONG.path) is None


def test_indexed_media_never_gives_a_file(index):
    index.record_all([PHOTO, NOTES, SONG])

    assert [i.ref for i in index.indexed_media()] == [PHOTO]


def test_a_file_that_becomes_a_photo_with_the_same_size_and_mtime_counts_as_changed(index):
    index.record(NOTES)
    index.set_content_hash(NOTES.path, "0123abcd")
    index.set_signals(NOTES.path, "blur", 1, [BLUR])
    index.set_review_state(NOTES.path, ReviewState.KEPT)
    photo = replace(NOTES, media_type=MediaType.IMAGE)

    assert index.record(photo)

    assert index.images() == [photo]
    assert index.file_kind(photo.path) is None
    assert index.content_hash(photo.path) is None
    assert not index.is_analyzed(photo.path, "blur", 1)
    assert index.review_state(photo.path) is ReviewState.KEPT


def test_a_higher_file_kinds_version_recomputes_the_kind_of_every_file_row(index, monkeypatch):
    monkeypatch.setattr(index_module, "file_kind", lambda path: FileKind.ARCHIVE)
    index.record_all([PHOTO, NOTES])
    index.update_file_kinds()
    monkeypatch.undo()

    index.update_file_kinds()  # the stored version is the current one: nothing to do
    assert index.file_kind(NOTES.path) is FileKind.ARCHIVE

    monkeypatch.setattr(index_module, "FILE_KINDS_VERSION", FILE_KINDS_VERSION + 1)
    index.update_file_kinds()

    assert index.file_kind(NOTES.path) is FileKind.DOCUMENT
    assert index.file_kind(PHOTO.path) is None


def test_a_higher_file_kinds_version_rewrites_only_the_kinds_that_change(index, monkeypatch):
    archive = MediaRef(Path("/photos/b.zip"), 7, 1, MediaType.FILE)
    monkeypatch.setattr(index_module, "file_kind", lambda path: FileKind.ARCHIVE)
    index.record_all([NOTES, archive])
    monkeypatch.undo()
    monkeypatch.setattr(index_module, "FILE_KINDS_VERSION", FILE_KINDS_VERSION + 1)
    statements = []
    index._db.set_trace_callback(statements.append)

    index.update_file_kinds()

    assert [s for s in statements if s.startswith("UPDATE")] == [
        "UPDATE images SET media_type = 'file', file_kind = 'document' "
        "WHERE path = '/photos/notes.pdf'"
    ]


def duplicate(group_id):
    evidence = {GROUP_KEY: group_id, ROLE_KEY: Role.INFERIOR}
    return Signal("exact_duplicate", 1, Category.EXACT_DUPLICATE, 1.0, evidence)


def kept_groups(index, path):
    rows = index._db.execute("SELECT group_id FROM kept_signals WHERE path = ?", (str(path),))
    return [group_id for (group_id,) in rows]


def test_a_higher_file_kinds_version_flips_rows_between_file_and_audio(index, monkeypatch):
    song = replace(SONG, media_type=MediaType.FILE)  # recorded before mp3 was audio
    notes = replace(NOTES, media_type=MediaType.AUDIO)  # recorded while pdf was audio
    empty = MediaRef(Path("/music/empty.mp3"), 0, 1, MediaType.FILE)
    index.record_all([PHOTO, song, notes, empty])
    index.set_signals(song.path, "exact_duplicate", 1, [duplicate("file:abc")])
    index.set_signals(notes.path, "exact_duplicate", 1, [duplicate("audio:def")])
    index.set_review_state(song.path, ReviewState.KEPT)
    index.set_review_state(notes.path, ReviewState.KEPT)
    monkeypatch.setattr(index_module, "FILE_KINDS_VERSION", FILE_KINDS_VERSION + 1)

    index.update_file_kinds()

    assert index.images() == [empty, SONG, PHOTO, NOTES]
    assert (index.file_kind(SONG.path), index.file_kind(NOTES.path)) == (None, FileKind.DOCUMENT)
    assert index.file_kind(empty.path) is FileKind.OTHER
    # The old media type's results are stale, and what the user kept follows the new group name.
    assert not index.is_analyzed(SONG.path, "exact_duplicate", 1)
    assert not index.is_analyzed(NOTES.path, "exact_duplicate", 1)
    assert kept_groups(index, SONG.path) == ["audio:abc"]
    assert kept_groups(index, NOTES.path) == ["file:def"]
    assert index.review_state(SONG.path) is ReviewState.KEPT


def test_a_file_the_head_now_takes_as_a_photo_keeps_its_kept_groups(index):
    raw = MediaRef(Path("/photos/a.arw"), 9, 1, MediaType.FILE)  # sniffed before raw was a photo
    index.record_all([raw])
    index.set_signals(raw.path, "exact_duplicate", 1, [duplicate("file:abc")])
    index.set_review_state(raw.path, ReviewState.KEPT)

    index.record_all([replace(raw, media_type=MediaType.IMAGE)])

    # A photo's exact duplicate group has no media type prefix.
    assert kept_groups(index, raw.path) == ["abc"]
    assert index.review_state(raw.path) is ReviewState.KEPT


def kept_rows(index, path):
    rows = index._db.execute(
        "SELECT category, group_id FROM kept_signals WHERE path = ? ORDER BY category, group_id",
        (str(path),),
    )
    return rows.fetchall()


def keep_rows(index, path, *rows):
    index._db.executemany(
        "INSERT INTO kept_signals VALUES (?, ?, ?, 'inferior')",
        [(str(path), category, group) for category, group in rows],
    )


def test_a_photo_that_becomes_a_file_renames_only_its_exact_duplicate_groups(index):
    photo = MediaRef(Path("/photos/a.jpg"), 9, 1, MediaType.IMAGE)
    index.record_all([photo])
    keep_rows(
        index,
        photo.path,
        ("blurry", ""),
        ("near_duplicate", "h1"),
        ("exact_duplicate", "abc"),
        ("exact_duplicate", "audio:def"),  # already prefixed: left alone
    )

    index.record_all([replace(photo, media_type=MediaType.FILE)])

    assert kept_rows(index, photo.path) == [
        ("blurry", ""),
        ("exact_duplicate", "audio:def"),
        ("exact_duplicate", "file:abc"),
        ("near_duplicate", "h1"),
    ]


def test_a_kept_group_that_clashes_on_rename_is_dropped_for_the_one_already_there(index):
    raw = MediaRef(Path("/photos/a.arw"), 9, 1, MediaType.FILE)
    index.record_all([raw])
    keep_rows(index, raw.path, ("exact_duplicate", "file:abc"), ("exact_duplicate", "abc"))

    index.record_all([replace(raw, media_type=MediaType.IMAGE)])
    assert kept_rows(index, raw.path) == [("exact_duplicate", "abc")]

    index.record_all([raw])
    assert kept_rows(index, raw.path) == [("exact_duplicate", "file:abc")]


def test_the_walk_sniffs_the_file_rows_again_until_a_walk_with_the_head_rules_is_saved(index):
    index.record_all([PHOTO, VIDEO, NOTES, SONG])

    assert index.indexed_for_walk() == [PHOTO, VIDEO]

    index.set_head_rules_walked([Path("/photos"), Path("/videos")])  # the song is elsewhere
    assert index.indexed_for_walk() == [PHOTO, VIDEO]

    index.set_head_rules_walked([Path("/photos"), Path("/videos"), Path("/music")])
    assert index.indexed_for_walk() == [SONG, PHOTO, NOTES, VIDEO]


def test_the_head_rules_are_not_saved_while_a_file_row_lies_outside_the_walked_roots(index):
    index.record_all([PHOTO, NOTES])

    index.set_head_rules_walked([])  # no root listed in full
    index.set_head_rules_walked([Path("/videos")])  # a card that is not mounted holds the file

    assert index.indexed_for_walk() == [PHOTO]


def test_the_head_rules_are_written_once(index):
    index.record_all([PHOTO, NOTES])
    index.set_head_rules_walked([Path("/photos")])
    statements = []
    index._db.set_trace_callback(statements.append)

    index.set_head_rules_walked([Path("/photos")])

    assert [s for s in statements if "index_meta" in s and not s.startswith("SELECT")] == []


def test_a_higher_head_rules_version_sniffs_the_file_rows_again(index, monkeypatch):
    index.record_all([PHOTO, NOTES])
    index.set_head_rules_walked([Path("/photos")])

    monkeypatch.setattr(index_module, "HEAD_RULES_VERSION", HEAD_RULES_VERSION + 1)

    assert index.indexed_for_walk() == [PHOTO]


@pytest.mark.parametrize("version", [11, 999])  # 11 held audio as a file kind (#622)
def test_index_from_another_schema_version_is_refused(tmp_path, version):
    db = tmp_path / "index.sqlite"
    ImageIndex(db).close()
    with sqlite3.connect(db) as connection:
        connection.execute(f"PRAGMA user_version = {version}")
    connection.close()

    with pytest.raises(IndexVersionError):
        ImageIndex(db)


def test_protection_signals_round_trip(index):
    index.record(PHOTO)
    faces = Signal("faces", 1, Protection.FACES, 0.8, {"faces": "3"})

    index.set_signals(PHOTO.path, "faces", 1, [faces])

    assert index.signals(PHOTO.path) == [faces]
    assert index.indexed_media()[0].signals == (faces,)


def test_excluded_folders_are_listed_added_once_and_removed(index):
    index.exclude_folder(Path("/photos/b"))
    index.exclude_folder(Path("/photos/a"))
    index.exclude_folder(Path("/photos/a"))

    assert index.excluded_folders() == [Path("/photos/a"), Path("/photos/b")]

    index.remove_excluded_folder(Path("/photos/a"))

    assert index.excluded_folders() == [Path("/photos/b")]


def test_excluding_a_folder_leaves_its_images_and_their_signals_alone(index):
    index.record(PHOTO)
    index.set_signals(PHOTO.path, "blur", 1, [BLUR])

    index.exclude_folder(PHOTO.path.parent)
    index.remove_excluded_folder(PHOTO.path.parent)

    assert index.signals(PHOTO.path) == [BLUR]
    assert index.review_state(PHOTO.path) is ReviewState.UNREVIEWED

import math
from pathlib import Path

import numpy as np
import pytest

from anteater_lab.detectors import GROUP_KEY, ROLE_KEY, AnalysisContext, Role
from anteater_lab.detectors.near_duplicate import (
    VIDEO_MAX_DURATION_GAP_MS,
    VIDEO_MAX_FIRST_FRAME_DISTANCE,
    NearDuplicateDetector,
)
from anteater_lab.metadata import VideoMetadata
from anteater_lab.model import Category, MediaRef, MediaType

CAMERA = "DCIM/Camera"
SENT = "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/Sent"
SCENE = [[1, 0, 0], [0.9, 0.4, 0], [0.6, 0.8, 0]]
OTHER = [[0, 0, 1], [0, 0.4, 0.9], [0, 0.8, 0.6]]


class Videos:
    """Videos with chosen lengths, sizes and frames, and no file behind them."""

    def __init__(self):
        self.meta = {}
        self.frames = {}
        self.first = {}
        self.hashed = []

    def add(
        self,
        name,
        folder=CAMERA,
        length_ms=10000,
        side=1080,
        bitrate=8_000_000,
        frames=SCENE,
        instant=None,
        first=None,
    ):
        video = MediaRef(Path(f"/phone/{folder}/{name}.mp4"), 1000, 0, MediaType.VIDEO)
        self.meta[video] = VideoMetadata(
            side, side * 16 // 9, length_ms, 30, bitrate, True, None, False, None, instant
        )
        if frames is not None:
            self.first[video] = first
            self.frames[video] = [np.array(v, dtype=np.float32) / np.linalg.norm(v) for v in frames]
        return video

    def run(self, backwards=False):
        context = AnalysisContext(
            video_metadata=self.meta.__getitem__,
            frames=lambda v: self.frames.get(v, []),
            first_frame_hash=self.first_frame,
        )
        videos = list(self.meta)
        return NearDuplicateDetector().analyze(videos[::-1] if backwards else videos, context)

    def first_frame(self, video):
        self.hashed.append(video.path.stem)
        return self.first[video]


def at(degrees):
    """One frame turned by an angle: two of them link up to 27 degrees apart (cosine 0.891)."""
    return [[math.cos(math.radians(degrees)), math.sin(math.radians(degrees)), 0]]


def groups(signals):
    """Each group as its best copy and the names of the others."""
    members = {}
    for video, (signal,) in signals.items():
        members.setdefault(signal.evidence[GROUP_KEY], {})[video.path.stem] = signal.evidence
    return {
        next(n for n, e in group.items() if e[ROLE_KEY] == Role.BEST): {
            n for n, e in group.items() if e[ROLE_KEY] == Role.INFERIOR
        }
        for group in members.values()
    }


def roles(signals):
    return {video.path.stem: found[0].evidence[ROLE_KEY] for video, found in signals.items()}


def test_a_sent_copy_of_a_camera_video_is_an_inferior_copy_of_it():
    videos = Videos()
    original = videos.add("original")
    copy = videos.add("copy", folder=SENT, side=480, bitrate=1_000_000)

    signals = videos.run()

    assert roles(signals) == {"original": Role.BEST, "copy": Role.INFERIOR}
    [kept], [sent] = signals[original], signals[copy]
    assert (kept.category, kept.score) == (Category.NEAR_DUPLICATE, 0.0)
    assert (sent.category, sent.score) == (Category.NEAR_DUPLICATE, 1.0)
    assert kept.evidence[GROUP_KEY] == sent.evidence[GROUP_KEY]


def test_lengths_up_to_the_gap_apart_link_and_further_ones_do_not():
    videos = Videos()
    videos.add("a", length_ms=10000)
    videos.add("b", folder=SENT, length_ms=10000 + VIDEO_MAX_DURATION_GAP_MS)
    videos.add("c", folder=SENT, length_ms=10000 + 2 * VIDEO_MAX_DURATION_GAP_MS + 1)

    assert roles(videos.run()) == {"a": Role.BEST, "b": Role.INFERIOR}


START = 0xFFFFFFFF00000000
FLAT = 1 << 63


@pytest.mark.parametrize(
    ("first", "linked"),
    [
        (START, True),
        (START ^ ((1 << VIDEO_MAX_FIRST_FRAME_DISTANCE) - 1), True),
        (START ^ ((1 << VIDEO_MAX_FIRST_FRAME_DISTANCE + 1) - 1), False),
        (0, True),  # a flat first frame, or one that does not read, says nothing
        (FLAT, True),
        (None, True),
    ],
)
def test_videos_alike_in_length_and_frames_link_when_they_start_on_one_frame(first, linked):
    videos = Videos()
    videos.add("a", first=START)
    videos.add("b", folder=SENT, first=first)

    assert groups(videos.run()) == ({"a": {"b"}} if linked else {})


def test_the_first_frame_is_read_only_for_a_pair_that_passes_the_rest():
    videos = Videos()
    videos.add("a", first=START)
    videos.add("unlike", folder=SENT, frames=OTHER, first=START)
    videos.add("longer", folder=SENT, length_ms=20000, first=START)

    videos.run()

    assert videos.hashed == []


def test_videos_of_one_length_that_look_unalike_are_not_linked():
    videos = Videos()
    videos.add("a")
    videos.add("b", folder=SENT, frames=OTHER)

    assert videos.run() == {}


def test_a_video_with_no_frames_or_no_length_is_linked_to_none():
    videos = Videos()
    videos.add("a")
    videos.add("no-frames", folder=SENT, frames=None)
    videos.add("no-length", folder=SENT, length_ms=None)

    assert videos.run() == {}


def test_a_video_whose_header_does_not_read_is_linked_to_none():
    videos = Videos()
    videos.add("a")
    unreadable = videos.add("b", folder=SENT)
    del videos.meta[unreadable]
    context = AnalysisContext(
        video_metadata=videos.meta.__getitem__, frames=lambda v: videos.frames.get(v, [])
    )

    assert NearDuplicateDetector().analyze([*videos.meta, unreadable], context) == {}


def test_two_sent_copies_of_a_video_that_is_gone_keep_the_sharper_one():
    videos = Videos()
    videos.add("hd", folder=SENT, side=720, bitrate=2_000_000)
    videos.add("sd", folder=SENT, side=480, bitrate=3_000_000)

    assert roles(videos.run()) == {"hd": Role.BEST, "sd": Role.INFERIOR}


def test_the_camera_original_is_kept_over_a_larger_copy_elsewhere():
    videos = Videos()
    videos.add("original", side=720)
    videos.add("download", folder="Download", side=1080)
    videos.add("sent", folder=SENT, side=1080)

    assert roles(videos.run()) == {
        "original": Role.BEST,
        "download": Role.INFERIOR,
        "sent": Role.INFERIOR,
    }


def test_of_one_resolution_the_higher_bitrate_is_kept():
    videos = Videos()
    videos.add("low", folder=SENT, bitrate=1_000_000)
    videos.add("high", folder=SENT, bitrate=2_000_000)

    assert roles(videos.run()) == {"high": Role.BEST, "low": Role.INFERIOR}


def test_trashing_a_copy_keeps_the_group_and_roles_of_the_others():
    videos = Videos()
    videos.add("original")
    first = videos.add("first", folder=SENT, side=480)
    second = videos.add("second", folder=SENT, side=480)
    before = videos.run()[second][0].evidence

    del videos.meta[first]

    assert videos.run()[second][0].evidence == before


def test_an_hdr_original_with_fewer_frames_still_links_to_its_copy():
    # An HDR video's frames are keyframes: a short one can give two where its copy gives five.
    videos = Videos()
    videos.add("original", frames=[[1, 0.1, 0], [0.6, 0.8, 0]])
    videos.add(
        "copy",
        folder=SENT,
        side=480,
        frames=[[1, 0, 0], [0.95, 0.3, 0], [0.8, 0.6, 0], [0.7, 0.7, 0], [0.6, 0.8, 0]],
    )

    assert roles(videos.run()) == {"original": Role.BEST, "copy": Role.INFERIOR}


def test_camera_videos_captured_at_different_instants_are_takes_and_not_copies():
    videos = Videos()
    videos.add("first", instant=1_714_550_400_000)
    videos.add("second", instant=1_714_550_460_000)

    assert videos.run() == {}


def test_a_camera_copy_with_the_same_instant_or_none_is_still_a_copy():
    videos = Videos()
    videos.add("original", instant=1_714_550_400_000)
    videos.add("export", side=720, instant=1_714_550_400_000)
    videos.add("no-time", side=480)

    assert roles(videos.run()) == {
        "original": Role.BEST,
        "export": Role.INFERIOR,
        "no-time": Role.INFERIOR,
    }


def test_a_sent_copy_links_to_a_camera_video_whatever_their_instants():
    videos = Videos()
    videos.add("original", instant=1_714_550_400_000)
    videos.add("copy", folder=SENT, side=480, instant=1_714_560_000_000)

    assert roles(videos.run()) == {"original": Role.BEST, "copy": Role.INFERIOR}


def test_frames_at_the_bar_link_and_just_under_it_do_not():
    videos = Videos()
    videos.add("a", length_ms=5000, frames=[[1, 0, 0]])
    videos.add("b", folder=SENT, length_ms=5000, frames=[[0.90, (1 - 0.90**2) ** 0.5, 0]])
    videos.add("c", length_ms=9000, frames=[[1, 0, 0]])
    videos.add("d", folder=SENT, length_ms=9000, frames=[[0.88, (1 - 0.88**2) ** 0.5, 0]])

    assert roles(videos.run()) == {"a": Role.BEST, "b": Role.INFERIOR}


def test_a_copy_further_than_the_gap_from_the_best_one_is_not_grouped_through_another():
    gap = VIDEO_MAX_DURATION_GAP_MS
    videos = Videos()
    videos.add("first", length_ms=20000)
    videos.add("middle", folder=SENT, length_ms=20000 + gap * 6 // 10)
    videos.add("last", folder=SENT, length_ms=20000 + gap * 12 // 10)

    assert groups(videos.run()) == {"first": {"middle"}}


def test_a_video_unlike_the_best_copy_is_not_grouped_through_another():
    videos = Videos()
    videos.add("best", frames=at(0))
    videos.add("between", folder=SENT, side=720, frames=at(25))
    videos.add("unlike", folder=SENT, side=480, frames=at(50))

    assert groups(videos.run()) == {"best": {"between"}}


def test_videos_unlike_the_best_copy_that_match_each_other_form_their_own_group():
    videos = Videos()
    videos.add("best", frames=at(0))
    videos.add("between", folder=SENT, side=720, frames=at(25))
    videos.add("other-hd", folder=SENT, side=640, frames=at(50))
    videos.add("other-sd", folder=SENT, side=480, frames=at(51))

    assert groups(videos.run()) == {"best": {"between"}, "other-hd": {"other-sd"}}


def test_a_copy_that_matches_two_originals_joins_the_one_it_looks_most_like():
    videos = Videos()
    videos.add("a", side=2160, frames=at(0))
    videos.add("b", frames=at(40))
    videos.add("copy-of-b", folder=SENT, side=480, frames=at(22))

    assert groups(videos.run()) == {"b": {"copy-of-b"}}


def test_a_sent_copy_does_not_put_two_takes_in_one_group():
    videos = Videos()
    videos.add("take-1", side=2160, instant=1_714_550_400_000)
    videos.add("take-2", instant=1_714_550_460_000)
    videos.add("sent", folder=SENT, side=480)

    assert groups(videos.run()) == {"take-1": {"sent"}}


@pytest.mark.parametrize(
    ("cosine", "score"), [(0.8901, 0.5), (0.945, 0.75), (0.978, 0.9), (1.0, 1.0)]
)
def test_a_copy_scores_by_how_much_its_frames_look_like_the_best_ones(cosine, score):
    videos = Videos()
    videos.add("best", frames=[[1, 0, 0]])
    copy = videos.add("copy", folder=SENT, frames=[[cosine, (1 - cosine**2) ** 0.5, 0]])

    (signal,) = videos.run()[copy]

    assert signal.score == pytest.approx(score, abs=1e-3)
    assert float(signal.evidence["cosine"]) == pytest.approx(cosine, abs=1e-3)


def test_a_video_with_a_broken_frame_vector_is_linked_to_none_and_leaves_the_others_grouped():
    videos = Videos()
    videos.add("original", frames=at(0))
    videos.add("copy", folder=SENT, frames=at(0))
    videos.add("broken", folder=SENT, frames=[[math.nan, 0, 0]])

    assert groups(videos.run()) == {"original": {"copy"}}


def test_the_order_of_the_videos_does_not_change_the_groups_or_the_scores():
    videos = Videos()
    videos.add("best", frames=at(0))
    videos.add("between", folder=SENT, side=720, frames=at(25))
    videos.add("other-hd", folder=SENT, side=640, frames=at(50))
    videos.add("other-sd", folder=SENT, side=480, frames=at(51))

    assert videos.run(backwards=True) == videos.run()


@pytest.mark.parametrize("backwards", [False, True])
def test_a_copy_as_close_to_two_best_copies_joins_the_one_ranked_first(backwards):
    videos = Videos()
    videos.add("a-small", frames=[[0.92, 0.392, 0]])
    videos.add("z-large", side=2160, frames=[[0.92, -0.392, 0]])
    videos.add("copy", folder=SENT, side=480, frames=at(0))

    assert groups(videos.run(backwards)) == {"z-large": {"copy"}}

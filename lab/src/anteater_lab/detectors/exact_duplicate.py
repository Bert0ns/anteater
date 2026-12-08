"""EXACT_DUPLICATE: byte-identical files (docs/design.md, section 5)."""

from collections import defaultdict
from collections.abc import Sequence

from anteater_lab.detectors.base import AnalysisContext, Role
from anteater_lab.folders import is_camera_folder, is_messaging_folder
from anteater_lab.model import (
    GROUP_KEY,
    PHOTOS_AND_VIDEOS,
    ROLE_KEY,
    Category,
    MediaRef,
    MediaType,
    Signal,
)


class ExactDuplicateDetector:
    """Groups by media type and size first, and hashes only what shares both, so a video with no
    twin is never read and a group never mixes images, videos, audio and other files. A file or
    an audio file of 0 bytes is left out: two empty files are not copies of anything."""

    id = "exact_duplicate"
    version = 1
    category = Category.EXACT_DUPLICATE
    media_types = frozenset(MediaType)

    def analyze(
        self, images: Sequence[MediaRef], context: AnalysisContext
    ) -> dict[MediaRef, list[Signal]]:
        by_size = defaultdict(list)
        for image in images:
            by_size[image.media_type, image.size].append(image)
        by_hash = defaultdict(list)
        for (media_type, size), same_size in by_size.items():
            if len(same_size) < 2 or (media_type not in PHOTOS_AND_VIDEOS and size == 0):
                continue
            for image in same_size:
                try:
                    by_hash[image.media_type, context.content_hash(image)].append(image)
                except OSError:
                    continue  # unreadable or gone since the scan
        result = {}
        for (media_type, digest), copies in by_hash.items():
            if len(copies) < 2:
                continue
            # Photos and videos keep the digest as their group id, which their kept signals hold.
            group = digest if media_type in PHOTOS_AND_VIDEOS else f"{media_type.value}:{digest}"
            best = min(copies, key=_preference)
            for image in copies:
                role, score = (Role.BEST, 0.0) if image == best else (Role.INFERIOR, 1.0)
                evidence = {GROUP_KEY: group, ROLE_KEY: role}
                result[image] = [
                    Signal(self.id, self.version, Category.EXACT_DUPLICATE, score, evidence)
                ]
        return result


def _preference(image: MediaRef) -> tuple:
    """The copy to keep: camera folder first, messaging folders last, then the shortest path."""
    if is_messaging_folder(image.path):
        place = 2
    elif is_camera_folder(image.path):
        place = 0
    else:
        place = 1
    return place, len(image.path.parts), str(image.path)

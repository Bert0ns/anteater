"""EMPTY_TEMPORARY: empty files, and temporary or unfinished ones (docs/design.md, 5)."""

from anteater_lab.detectors.base import AnalysisContext
from anteater_lab.files import extension
from anteater_lab.model import Category, MediaRef, MediaType, Signal

TEMPORARY_EXTENSIONS = "tmp temp part crdownload partial download swp swo aria2 !ut !qb"
"""Lowercase. `cache`, `bak`, `old` and `log` are left out: they can be an app's live data or a
backup the user wants."""


class EmptyTemporaryDetector:
    """Reads the name and the size alone, so age plays no part (D5)."""

    id = "empty_temporary"
    version = 1
    category = Category.EMPTY_TEMPORARY
    media_types = frozenset({MediaType.FILE})

    def accepts(self, file: MediaRef) -> bool:
        # The walk skips .nomedia already. Trashing one would let MediaStore index its folder.
        if file.path.name.lower() == ".nomedia":
            return False
        return file.size == 0 or extension(file.path.name) in TEMPORARY_EXTENSIONS.split()

    def analyze(self, image: MediaRef, context: AnalysisContext) -> list[Signal]:
        if not self.accepts(image):
            return []
        evidence = (
            {"empty": "yes"} if image.size == 0 else {"extension": extension(image.path.name)}
        )
        return [Signal(self.id, self.version, Category.EMPTY_TEMPORARY, 1.0, evidence)]

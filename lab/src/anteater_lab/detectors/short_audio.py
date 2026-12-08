"""SHORT_AUDIO: voice notes and other audio too short to say much (docs/design.md, section 5)."""

from anteater_lab.detectors.base import AnalysisContext
from anteater_lab.model import Category, MediaRef, MediaType, Signal

SHORT_AUDIO_MAX_MS = 4500
"""Audio this long or longer gets no signal: the maintainer's cut, picked over the duration bands of
the phone's 24,021 audio files instead of from labels (docs/design.md, 5)."""
SHORT_AUDIO_FADE_MS = 9000
"""The score is 1 - duration / this, so it falls from 1 to 0.5 just before the cut and the default
threshold of 0.5 keeps every signal. A preset that asks for more takes only the shorter ones."""
EXCLUDED_FOLDERS = "ringtones notifications alarms"
"""Lowercase. A folder of any of these names, wherever it is, holds the phone's own sounds."""
_FOLDERS = frozenset(EXCLUDED_FOLDERS.split())


class ShortAudioDetector:
    """Reads the duration the scan stored and the path alone, so age plays no part (D5)."""

    id = "short_audio"
    version = 1
    category = Category.SHORT_AUDIO
    media_types = frozenset({MediaType.AUDIO})

    def accepts(self, audio: MediaRef) -> bool:
        return not any(folder.lower() in _FOLDERS for folder in audio.path.parent.parts)

    def analyze(self, image: MediaRef, context: AnalysisContext) -> list[Signal]:
        if not self.accepts(image):
            return []
        duration = context.duration(image)
        if duration is None or not 0 < duration < SHORT_AUDIO_MAX_MS:
            return []
        score = 1 - duration / SHORT_AUDIO_FADE_MS
        evidence = {"duration_ms": str(duration)}
        return [Signal(self.id, self.version, Category.SHORT_AUDIO, score, evidence)]

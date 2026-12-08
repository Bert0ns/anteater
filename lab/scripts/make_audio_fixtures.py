"""Writes the synthetic audio both duration readers are tested on: fixtures/audio/.

Run it from lab/, with ffmpeg on the PATH: uv run python scripts/make_audio_fixtures.py

Every file is a sine tone or silence, mono and short, a few KB: never a real recording.
durations.json holds the duration each reader must give, from the length each file is made with,
and `ogg` says which ones the Ogg page reader reads on its own, with no decoder behind it (the
app's JVM tests read those, the phone's MediaExtractor the rest). FFmpeg counts an Opus file's
pre-skip in its length, 6.5 ms more than the player plays, so the lab reads Ogg pages as the app
does and asks PyAV only for the other formats.
"""

import json
import subprocess
from pathlib import Path

OUT = Path(__file__).resolve().parents[2] / "fixtures/audio"


def ffmpeg(*args: str) -> None:
    subprocess.run(["ffmpeg", "-y", "-v", "error", *args], check=True)


def tone(seconds: float, rate: int = 48000) -> list[str]:
    return ["-f", "lavfi", "-i", f"sine=frequency=440:sample_rate={rate}:duration={seconds}"]


def silence(seconds: float, rate: int = 48000) -> list[str]:
    return ["-f", "lavfi", "-i", f"anullsrc=r={rate}:cl=mono", "-t", str(seconds)]


OPUS = ["-c:a", "libopus", "-b:a", "12k", "-ac", "1"]

FILES = {
    # A WhatsApp voice note is Ogg Opus, mono, at 48 kHz.
    "tone-1500ms.opus": (tone(1.5), OPUS, 1500, True),
    "silence-700ms.opus": (silence(0.7), OPUS, 700, True),
    # Longer than the tail the reader reads, so the tail starts inside a page.
    "tone-20s.opus": (tone(20), ["-c:a", "libopus", "-b:a", "6k", "-ac", "1"], 20000, True),
    "tone-2s.ogg": (tone(2, 22050), ["-c:a", "libvorbis", "-q:a", "0", "-ac", "1"], 2000, True),
    "tone-1s.wav": (tone(1, 8000), ["-c:a", "pcm_s16le", "-ac", "1"], 1000, False),
    "tone-2s.m4a": (tone(2), ["-c:a", "aac", "-b:a", "16k", "-ac", "1"], 2000, False),
}


def main() -> None:
    OUT.mkdir(parents=True, exist_ok=True)
    expected = {}
    for name, (source, codec, duration_ms, ogg) in FILES.items():
        ffmpeg(*source, *codec, str(OUT / name))
        expected[name] = {"duration_ms": duration_ms, "ogg": ogg}
    # An audio name over bytes no parser reads: no duration, and the file stays readable.
    (OUT / "broken.opus").write_bytes(b"OggS" + bytes(range(60)))
    expected["broken.opus"] = {"duration_ms": None, "ogg": True}
    (OUT / "durations.json").write_text(
        json.dumps({"tolerance_ms": 30, "audio": expected}, indent=2) + "\n"
    )


if __name__ == "__main__":
    main()

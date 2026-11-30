"""SSIM of re-encoded video copies against their original, for the bitrate table of #381 (#542).

Run it from anywhere: python3 lab/scripts/video_ssim.py ORIGINAL COPY [COPY ...]

Keep the original and the copies under lab/data/, which git ignores. The phone's
VideoEncodeExperiment writes the copies; pull them with adb. Each copy is compared with the
original scaled to the copy's size, frame by frame at the copy's times, both turned upright by
ffmpeg, so the score is the encoder's loss at the copy's size: it leaves out what the downscale
and the dropped frames lose. Prints the last two '-' parts of each copy's name (its
resolution, frame rate and bitrate), never a path. Needs ffmpeg.
"""

import re
import subprocess
import sys
from pathlib import Path

SSIM_ALL = re.compile(r"SSIM .* All:(\d+\.\d+)")


def ssim(original: Path, copy: Path) -> float:
    # ssim pairs each frame of the copy with the original's frame shown at its time, so a copy at a
    # lower frame rate needs no resampling, which would shift the frames and lower the score.
    graph = "[1:v][0:v]scale2ref=flags=bicubic[ref][copy];[copy][ref]ssim"
    result = subprocess.run(
        ["ffmpeg", "-hide_banner", "-nostats", "-i", str(copy), "-i", str(original)]
        + ["-lavfi", graph, "-f", "null", "-"],
        check=True,
        capture_output=True,
        text=True,
    )
    match = SSIM_ALL.search(result.stderr)
    if match is None:
        raise RuntimeError("ffmpeg printed no SSIM")
    return float(match.group(1))


def main() -> None:
    if len(sys.argv) < 3:
        sys.exit(__doc__)
    original = Path(sys.argv[1])
    for copy in map(Path, sys.argv[2:]):
        # The harness names a copy <source>-<size and rate>-<bitrate>; a source name can hold '-'.
        label = "-".join(copy.stem.rsplit("-", 2)[-2:])
        print(f"{label}\t{ssim(original, copy):.4f}", flush=True)


if __name__ == "__main__":
    main()

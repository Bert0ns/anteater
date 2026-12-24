# Golden fixtures

Synthetic images with the signals the Python lab gives them. The Kotlin port runs its detectors on the same files and checks that it agrees (`docs/design.md`, section 10, step 5).

Every image here is generated from fixed seeds by `lab/src/anteater_lab/fixtures.py`. **Never add personal photos**, or anything derived from them. To regenerate after a detector change (this downloads PE-Core and PP-OCRv4 if `scan` has not yet):

```bash
cd lab
uv run python -m anteater_lab.fixtures
```

## `golden/expected.json`

```jsonc
{
  "format_version": 1,
  "tolerance": {"score": 0.05, "embedding_cosine": 0.99},
  "embedding_model": "pe_core_t16_256",
  "images": {
    "DCIM/Camera/texture.jpg": {           // path relative to golden/: folders matter
      "width": 640, "height": 480,          // as displayed, EXIF orientation applied
      "has_camera_exif": true,
      "content_hash": "…",                  // xxHash3 64-bit of the file, hex
      "perceptual_hash": "…",               // 64-bit pHash, hex
      "embedding": "…",                     // base64 of 512 little-endian float32, L2-normalized
      "signals": [
        {"detector": "blur", "version": 1, "category": "blurry", "score": 0.12, "evidence": {…}}
      ]
    }
  }
}
```

Group detectors (exact and near duplicates, bursts) run over all the images at once, as they do on a phone. Decoders and resamplers differ between Pillow and Android, so scores must match within `tolerance.score` and embeddings within `tolerance.embedding_cosine`. Hashes, sizes, categories and roles must match exactly. Numbers in `evidence` are informative only.

## `decode/`

Three-frame animated GIF and WebP of 64 × 48 pixels for the android decoding tests, made by `lab/scripts/make_decode_fixtures.py`. They are not part of `expected.json`: the lab has no expected values for them. Never add personal photos here either.

## `videos/`

Synthetic videos of about a second each, ffmpeg's test pattern and a 48 kHz sine tone, a few KB each (20 KB for the ProRes one), made by `lab/scripts/make_video_fixtures.py` with ffmpeg on the PATH. `expected.json` holds what both metadata readers must read, from the parameters each file is made with: the lab's `tests/test_video_metadata.py` reads them with PyAV, and the app's `VideoMetadataDeviceTest` with the phone's parsers. Capture times are local time in the zone the file names, and `captured_instant` is the same moment as epoch milliseconds in UTC (`docs/design.md`, section 7). `ntsc.mp4` runs at 30000/1001 fps. `prores.mov` is ProRes, which the phone may not know: it reads it or marks it unreadable (`phone_may_not_read`). `clip.webm` is in `phone_frames_may_not_read`: the phone reads its metadata but may give no frame of it. `hdr.mp4` is HDR with PQ and `hlg.mp4` with HLG, the way the maintainer's camera records it. `audio.mp4` has no video track: the lab drops it, and the phone marks it unreadable. `broken.mp4` has a video head and nothing a parser can read.

`frames.json` holds the frames the lab samples from each video it reads, at the times of the rule (`docs/design.md` §5), and their PE-Core embeddings, written by `python -m anteater_lab.fixtures` with the image fixtures. The lab's `tests/test_fixtures.py` checks it, and the app's `VideoFramesDeviceTest` embeds the same frames on a phone and compares, within the cosine floors under `tolerance`. Never add personal videos here.

`takes.json` holds made-up clips, each a path, a capture instant in epoch milliseconds, a length and sometimes a few short frame vectors, with no file behind them, and the `TAKES` signals the lab gives them (`docs/design.md` §5). They cover the gap measured from the end of a take, a gap of exactly `TAKES_MAX_GAP_MS`, a short take, frames that break a chain, a sent copy, two screen recordings in `DCIM` and a clip with no time. `python -m anteater_lab.fixtures` writes it, the lab's `tests/test_fixtures.py` checks it, and the app's `TakesDetectorTest` runs its port on the same clips and must give the same signals.

`near_duplicates.json` holds made-up clips in the same way, each a path, a length, a resolution, a bitrate and sometimes a few short frame vectors and the hash of its first frame, and the `NEAR_DUPLICATE` signals the lab gives them (`docs/design.md` §5). They cover a WhatsApp copy of a camera original, a length exactly `VIDEO_MAX_DURATION_GAP_MS` longer and one past it, frames that do not match, a clip with no frames and one with no length, a video sent twice whose original is gone, an HDR original with fewer frames than its copy, frames just over and just under `VIDEO_MIN_FRAME_COSINE`, three copies whose last links only to the middle one and is left out, a chain of four that splits into two groups, a copy that links to two originals, two camera takes at different instants beside a re-export that keeps the first one's instant, and clips whose first frame is 16 bits away from the original's, 17 bits away, flat or missing. `python -m anteater_lab.fixtures` writes it, the lab's `tests/test_fixtures.py` checks it, and the app's `NearDuplicateVideoTest` runs its port on the same clips and must give the same signals.

`frame_detectors.json` holds made-up clips, each a list of the measures of the frames it would have (the Laplacian variance of the sharpest region, four luminance percentiles and the faces), with no file behind them, and the `BLURRY`, `BAD_EXPOSURE` and `FACES` signals the lab gives them (`docs/design.md` §5). They cover a clip blurry or dark in most frames, one with a single bad frame, an even number of frames, faces in some frames and a clip with no frame. `python -m anteater_lab.fixtures` writes it, the lab's `tests/test_fixtures.py` checks it, and the app's `FrameDetectorsTest` runs its port on the same measures and must give the same signals.

## `audio/`

Synthetic audio of 0.7 to 20 s, a 440 Hz sine tone or silence, mono, a few KB each, made by `lab/scripts/make_audio_fixtures.py` with ffmpeg on the PATH. **Never add real recordings here**, voice notes least of all. `durations.json` holds the duration in milliseconds both audio duration readers must give, within `tolerance_ms`, from the length each file is made with (`docs/design.md` §4). `ogg` marks the files the Ogg page reader reads on its own: Opus at 48 kHz (`tone-1500ms.opus`, `silence-700ms.opus`, and `tone-20s.opus`, longer than the tail the reader looks at first) and Vorbis at 22,050 Hz (`tone-2s.ogg`). `tone-1s.wav` and `tone-2s.m4a` need the fallback readers, PyAV in the lab and `MediaExtractor` on the phone. `broken.opus` starts like an Ogg page and holds nothing a reader can read, so its duration is `null`. The lab's `tests/test_audio_duration.py` reads them all, the app's `AudioDurationTest` reads the Ogg ones on the JVM, and `AudioDurationDeviceTest` reads them all on a phone. The file is `durations.json`, not `expected.json`, because the device tests merge `videos/` and `audio/` into one assets folder.

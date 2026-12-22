# Anteater lab

Python prototype and reference implementation of Anteater's detectors. Detectors are built, tuned, and measured here on real photos, then ported to the Android app. See [`../docs/design.md`](../docs/design.md), section 10.

## Setup

The lab uses [uv](https://docs.astral.sh/uv/). `uv.lock` pins every dependency, so commit it together with any change to `pyproject.toml`.

```bash
cd lab
uv sync                   # create .venv and install everything, dev tools included
uv run pytest             # tests
uv run ruff check         # lint
uv run ruff format        # format
```

CI runs the same checks on every pull request that touches `lab/`.

## Data

The lab works on copies of your images under `lab/data/`, which git ignores. To copy them from an Android device:

1. Enable USB debugging (Settings → Developer options) and connect the phone.
2. Check that `adb devices` lists it, then accept the prompt on the phone.
3. Run:

   ```bash
   lab/scripts/pull-device-images.sh
   ```

The script copies the images (JPEG, PNG, WebP, GIF, HEIC) from the camera, pictures, screenshots, downloads and documents folders, and from the WhatsApp, Telegram and Instagram media folders (in both their old and Android 11+ locations), into `lab/data/device/`. Videos, audio and other files stay on the device, and so do gallery thumbnail caches (`.thumbnails`). It keeps the device's folder layout, because detectors use paths as evidence, and it keeps modification times. It includes the WhatsApp folders hidden from the gallery by `.nomedia`. Running it again overwrites the copies.

To try it on a few folders first, pass them relative to `/sdcard`:

```bash
lab/scripts/pull-device-images.sh "DCIM/Screenshots" Pictures
```

Never commit anything under `lab/data/`.

### Videos

The image script leaves videos on the device. `pull_device_videos.py` copies them into the same `lab/data/device/`, with the same layout and modification times, and only reads the device:

```bash
cd lab
uv run python scripts/pull_device_videos.py --sample 20 DCIM/Camera --dry-run  # what, and its size
uv run python scripts/pull_device_videos.py --sample 20 DCIM/Camera            # 20 camera videos
```

Camera videos can take more space than the computer has, so a run must say how many videos it takes, and a run without `--sample` or `--all` stops before it reads the phone. `--sample N` takes N videos from each folder given, the same ones on every run: a larger N adds videos and keeps those already copied. `--all` takes every video, as for the messaging folders. It names the folders the phone does not have, and stops if the listing on the phone did not finish. A video already copied with the same size is skipped. Without folders it reads the folders of the image script. From WSL, `--adb adb.exe` uses the Windows adb.

### Audio

Neither script copies audio. The `SHORT_AUDIO` study (issue #626, `docs/design.md` §5) needs the voice notes and the rest of the phone's audio, about 2 GB on the maintainer's phone, copied with their folders and modification times:

```bash
mkdir -p "data/device/Android/media/com.whatsapp/WhatsApp/Media"
adb pull -a "/sdcard/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Voice Notes" \
  "/sdcard/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Audio" \
  data/device/Android/media/com.whatsapp/WhatsApp/Media/
```

Copy other audio folders the same way under `data/device/`, keeping their path from `/sdcard` (`Music`, `Recordings`, `Download`). Voice notes are personal recordings: they stay under `lab/data/`, like the images.

### From WSL

WSL2 does not see USB devices, so the Linux `adb` cannot reach a phone plugged into Windows. Forward the phone to WSL with [usbipd-win](https://github.com/dorssel/usbipd-win):

Once per computer:

1. In WSL, run `sudo apt install adb`. Besides `adb`, it installs the udev rules that let a normal user open the phone. Without them, `adb devices` shows the phone as `no permissions`. The Android SDK's `adb` lacks these rules.
2. In PowerShell, run `winget install --id dorssel.usbipd-win`.
3. In an administrator PowerShell, run `usbipd list` to find the phone's BUSID, then `usbipd bind --busid <BUSID>`. The binding survives reboots. The BUSID depends on the USB port, so bind again after switching ports.

Every time you plug the phone in:

1. Stop the Windows adb server, because it holds the device: `adb kill-server` in PowerShell, or close Android Studio.
2. Run `usbipd attach --wsl --busid <BUSID>`. A normal PowerShell is enough. From WSL, call it as `usbipd.exe`.
3. In WSL, run `adb devices`. The first time, it shows the phone as `unauthorized` until you accept the USB debugging prompt on the phone. Accepting it makes the phone reconnect, which detaches it from WSL, so attach it again. Then run the script as above.

The Windows and WSL `adb` have different keys, so a phone that already trusts the Windows one still asks again. `usbipd attach --auto-attach` attaches the phone again every time it reconnects, until you stop it with Ctrl+C.

If `usbipd attach` fails with "The VBoxUsbMon driver is not correctly installed", uninstalling VirtualBox has removed the USB driver that usbipd-win shares with it. Run `winget uninstall --id dorssel.usbipd-win` and then `winget install --id dorssel.usbipd-win`, and bind the phone again.

## Analyze

```bash
cd lab
uv run anteater-lab scan data/device    # find and analyze every image under the folder
uv run anteater-lab report              # candidates per category, top 10 paths each
```

The first `scan` downloads PE-Core-T16 (12 MB) and PP-OCRv4's text detector (5 MB) into `lab/data/models/`; `--no-embeddings` skips it. `scripts/convert_pe_core.py` makes PE-Core's file and the prompts' embeddings again. `scan` stores everything in `lab/data/index.sqlite` as it goes. Run it again after an interruption or after copying new images: it only analyzes what is new or changed, or what a newer detector version has not seen yet. Images that are gone from the folder leave the index. `--jobs` sets the number of worker processes (all cores by default). `scan` finds and records videos without opening them. `--videos` also runs the video steps after the image steps, as the app's daily scan does once "Scan videos" has run, and `--only-videos` runs the walk and the video steps alone, as "Scan videos" does (docs/design.md, section 4). The video steps read the metadata, then take five frames from each video, embed them with PE-Core and measure them for `BLURRY`, `BAD_EXPOSURE` and `FACES`, which `--no-embeddings` skips, so it gives a video none of those signals. `--zone` sets the time zone a video's capture time goes to, such as `Europe/Rome`; it defaults to the machine's, so pass the phone's zone when the machine runs in UTC. The index refuses to open if its schema version changed: delete it and scan again.

## Label

```bash
uv run anteater-lab label               # then open http://127.0.0.1:8765/
```

The page shows one image at a time from a sample of 500 (`--size`). Half of the sample are candidates, spread over every category, and half are images no detector flagged, so that recall can also be measured on what the detectors missed. Keys: `k` keep, `d` delete, `u` undo, `s` skip. A label says only whether you would keep the image: the detectors work out why. To check whether an image is really blurry, click it or press `z`: the original opens at full size, where 100% is one image pixel per screen pixel. The mouse wheel zooms, dragging moves the image, and `z` or `Esc` closes it. In a grid, `z` zooms on the image under the mouse. Labels go to `lab/data/labels.sqlite` and are keyed by content hash, so they survive copying the images again. A new run of `label` skips images that are already labeled; `--seed` draws a different sample.

`--videos` labels the videos in the index instead, one at a time: the page plays each one, and `space` plays or pauses it. The labels go to the same file, with their media type, and keys wait while a label is saved, since the server hashes the whole video.

`--audio` labels the audio files in the index instead, one at a time, with a player: `space` plays or pauses it. Run `scan` first, which reads each file's duration. The sample takes files from each duration band in turn, not from what `SHORT_AUDIO` flags (under 1 s, 1-2 s, 2-3 s, 3-5 s, 5-10 s, 10-30 s, 30 s and more, and unknown when the duration did not read), so the few short clips get as many labels as the many long voice notes. Label a file delete if you would throw it away, whatever its length. Then:

```bash
uv run python scripts/study_short_audio.py --out data/short_audio_study.txt
```

prints, for voice notes and for the other audio apart, how many files each band holds and how many of its labeled files are deletes and keeps, then, for each cut from 1 s to 30 s, the share of labeled deletes shorter than it, the keeps it would flag too, and the files it would flag in the whole index. It prints counts only, no paths, so the report can be pasted into an issue. The maintainer set the `SHORT_AUDIO` cut at 4.5 s without it (`docs/design.md` §5); it stays for checking a change to the cut. About 200 labels (`--size 200`) give each band some 25.

With `--clusters`, similar images in the sample (by PE-Core embedding) come first, as grids of up to 48: click an image to leave it out, then one key labels the rest. The images left out and those alike to no other are shown one by one afterwards, or in a later session.

## Evaluate

```bash
uv run anteater-lab evaluate            # --out data/report.txt to keep a copy
```

Prints the recall on the labeled images with the current thresholds, and the number of candidates it costs over the whole index. Per category, it counts the images labeled delete and keep that the category flags. A sticker runs neither blur nor exposure, so the `blurry` and `bad_exposure` rows count no sticker (`docs/design.md` §5). Then it suggests a threshold for every category, chosen together so that all categories at once reach 80% recall with as few candidates as it can find: copy them into `THRESHOLDS` in `anteater_lab/ranker.py`. A table of the sensitivity presets shows the recall, the keeps flagged and the candidates of each at its own thresholds (`docs/design.md` §6.1). It ends with the images labeled delete that no detector flagged. When videos have labels, the same report follows for them alone, after a `videos` line. The report lists paths of personal images, so keep it under `lab/data/`.

## Layout

| Module | Contents |
|---|---|
| `anteater_lab.model` | Core types: `MediaRef`, `Category`, `Signal` |
| `anteater_lab.sources` | `MediaSource` interface and `FilesystemMediaSource`, which finds every image and video under a folder |
| `anteater_lab.metadata` | `read_metadata`: displayed size, MIME type, camera EXIF and capture time |
| `anteater_lab.index` | `ImageIndex`: SQLite store for images, metadata, signals per detector version, and review state |
| `anteater_lab.imaging` | `load_grayscale`: downscaled luminance for content-based detectors |
| `anteater_lab.hashing` | `content_hash` (xxHash of a whole file) and `perceptual_hash` (64-bit pHash), for duplicates |
| `anteater_lab.screens` | Known screen resolutions, for screenshots |
| `anteater_lab.folders` | What a folder says about an image: camera or messaging app |
| `anteater_lab.detectors` | `Detector` interface and its implementations |
| `anteater_lab.pipeline` | `run`: scan, metadata, detectors and group detectors into the index |
| `anteater_lab.cli` | The `anteater-lab` command |
| `anteater_lab.models` | Downloads model files once into `lab/data/models/`, checked against a SHA-256 |
| `anteater_lab.assets` | Small model files committed with their license (YuNet face detector) |
| `anteater_lab.runtime` | `ModelRuntime` interface and `OnnxRuntime` |
| `anteater_lab.pe_core` | PE-Core-T16 image embeddings, zero-shot scores |
| `anteater_lab.text` | Text coverage from PP-OCRv4's text detector |
| `anteater_lab.prompts` | Zero-shot classes and prompts; their embeddings are committed in `prompt_embeddings.json` |
| `anteater_lab.labels` | `LabelStore`: keep/delete labels keyed by content hash |
| `anteater_lab.labeling` | Sampling and the local labeling web page |
| `anteater_lab.evaluation` | Recall per category, threshold sweep and missed images |
| `anteater_lab.comparison` | What a scan option that changes outputs does to the candidates, the recall and each category's order |
| `anteater_lab.ranker` | `Ranker`: per-category thresholds, sensitivity presets, candidates and the review order |

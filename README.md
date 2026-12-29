<img src="site/public/logo.png" width="96" alt="Anteater app icon">

# Anteater

Website: https://anteater.bertons.me

[Italian feature guide and screenshots](https://anteater.bertons.me/it/features/)

Find the photos and videos you can delete without losing the memories that matter.

Anteater finds photos and videos on your phone that you can delete or compress: blurry shots, duplicate copies, bursts, takes of one moment, short clips recorded by mistake, photos of lecture slides and notes, screenshots, and media scattered by messaging apps.

It suggests and you decide. Nothing is deleted without your confirmation. The button under each page moves the marked files to a trash folder on the phone, where you can restore them until the retention ends.

## What it does

Anteater is an Android app that inspects device storage, including folders marked with `.nomedia` that gallery apps skip, such as `WhatsApp Video/Sent`. It groups photos, videos, audio and other files into categories for review, compresses large camera JPEGs and videos, and draws a storage map. Raw photos (DNG, CR2, NEF, ARW and the like) count as photos wherever the scan finds them.

The detectors are tuned on one person's library, so expect some wrong suggestions and some misses. Cloud libraries such as Google Photos, iOS and desktop are not covered.

For a complete list of features go at the end of this file.

## Install and update

Download the APK from the [latest release](https://github.com/Bert0ns/anteater/releases/latest) and open it on a phone with Android 11 or newer. The [website](https://anteater.bertons.me/#install) has the steps and how to check the file.

Anteater has no network access, so it cannot look for updates. [Obtainium](https://github.com/ImranR98/Obtainium) can do that from the GitHub releases:

1. Install Obtainium from its [releases page](https://github.com/ImranR98/Obtainium/releases/latest).
2. In Obtainium, tap **Add app**, paste `https://github.com/Bert0ns/anteater` into **App source URL** and tap **+**.
3. Tap **Install**, and allow Obtainium to install apps when Android asks. If Anteater is already on the phone, Obtainium recognizes it and shows **Update** when there is a newer version.

Keep Obtainium's default settings. They pick the newest release that is not a pre-release, so the releases that hold only a model (`model-*`) are not offered as app versions.

## Screenshots

<table>
  <tr>
    <td><img src="docs/screenshots/home.png" width="250" alt="Clean home screen showing the photo categories and space savings"></td>
    <td><img src="docs/screenshots/category.png" width="250" alt="Review grid with red borders and trash icons on marked photos and a column selector in the top bar"></td>
    <td><img src="docs/screenshots/group.png" width="250" alt="Group view showing similar copies with the best copy kept"></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/full-size.png" width="250" alt="Full size photo view with the reason it was flagged"></td>
    <td><img src="docs/screenshots/videos.png" width="250" alt="Videos tab of Clean with the video categories"></td>
    <td><img src="docs/screenshots/short-clips.png" width="250" alt="Short clips page with a frame, the length and the size on each tile"></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/video-full-size.png" width="250" alt="Full size video view with play controls and a strip of five frames"></td>
    <td><img src="docs/screenshots/compress.png" width="250" alt="Storage screen with photo selection for compression or trash"></td>
    <td><img src="docs/screenshots/compress-summary.png" width="250" alt="Compression comparison before the originals move to the trash"></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/trash.png" width="250" alt="Trash screen grouped by day with the days left before deletion"></td>
    <td><img src="docs/screenshots/settings.png" width="250" alt="Settings screen grouped into Suggestions, Scan and trash, Storage and App"></td>
    <td><img src="docs/screenshots/storage-map.png" width="250" alt="Folders storage map treemap"></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/first-scan.png" width="250" alt="Clean before the first scan with a Scan now button and unknown sizes shown as ? GB"></td>
    <td><img src="docs/screenshots/storage.png" width="250" alt="Storage with a pastel breakdown bar and matching dots on the media tabs"></td>
  </tr>
</table>

Real screenshots of the app rendered in the dark theme using [AI-generated sample photos](site/src/assets/samples/provenance.json) (no personal photos) and made-up counts.

## Technical architecture

Anteater scans, runs its models and changes files on the device. The app has no network permission.

### Signals and ranking

Detectors emit `Signal` values with confidence scores, and the `Ranker` combines them into ordered candidate lists. A detector never decides on its own.

- **Recall over precision.** Showing a photo that turns out to be worth keeping is acceptable. Missing clutter is not.
- **Protections reorder without dropping.** Faces and gallery favourites lower an item in the review order and never remove it from the candidates.
- **No age signal.** The age of a photo or video is never a reason to delete it.

### On-device models

The app bundles three neural models and runs them with ONNX Runtime:

- **PE-Core-T16.** A 12 MB image encoder by Meta (Apache 2.0) that gives 512-dimensional embeddings for similar-copy search, zero-shot document and meme detection, and the five frames of each video. The text prompts are embedded in the Python lab and shipped as JSON, so the phone has no text encoder. The encoder runs on the GPU through WebGPU and falls back to the CPU.
- **YuNet.** A 230 KB face detector that protects portraits.
- **PP-OCRv4.** A text detector that measures how much of an image is text.

### Storage index and scan worker

- **Room database.** SQLite holds file metadata, hashes, embeddings (a video's frames too) and signals. A file is identified by path, size and modification time, so only new or changed files are analysed again.
- **Photo scan, five phases** ([`docs/design.md §4, §7`](docs/design.md)): the file walk, metadata, the detectors that read no embedding (`BLURRY`, `BAD_EXPOSURE`, `SCREENSHOT`, `FACES`, `STICKER` and the pHash), the embeddings with the detectors that read them (`DOCUMENT`, `FORWARDED`), and the group detectors (exact copies, similar copies, bursts).
- **Video scan, four phases.** The walk, the metadata, the five frames of each video (measured for blur, exposure and faces while they decode), and the group detectors that take videos.
- **WorkManager.** `IndexWorker` runs the daily scan, the scheduled one and the two scan buttons, one scan at a time. `CompressWorker` runs compression batches, never during a scan.

### Python lab and parity

`lab/` is the Python reference implementation of the detectors and the ranking.

- **Mirrored components.** Modules in `anteater_lab` mirror the Kotlin packages in `io.github.bert0ns.anteater`, with the same names and types.
- **Golden fixtures.** `fixtures/` holds synthetic images and videos. The Python tests and the Android unit tests read them through their own decoders, to check that scores and rankings agree.
- **Parity check.** `python3 lab/scripts/check_parity.py` compares detector ids, versions, thresholds, protection weights and constants between Python and Kotlin.

## Build and verification

### Android app

Prerequisites: JDK 21 and the Android SDK.

```bash
cd android
./gradlew ktlintCheck testDebugUnitTest lintDebug assembleDebug compileDebugAndroidTestKotlin :baselineprofile:compileNonMinifiedReleaseKotlin
```

To render the README and website screenshots:

```bash
scripts/gradle-run.sh -PreadmeScreenshots testDebugUnitTest --tests '*ReadmeScreenshots'
```

### Python lab

Prerequisites: Python 3.12 and [uv](https://docs.astral.sh/uv/).

```bash
cd lab
uv run ruff check
uv run ruff format --check
uv run pytest
```

### Website

Prerequisites: Node 24, as in `site/.nvmrc`.

```bash
cd site
npm ci
npm run check   # build, English and Italian keys, links
npm run dev     # a local server with live reload
```

### Parity verification

From the repository root:

```bash
python3 lab/scripts/check_parity.py
```

[`AGENTS.md`](AGENTS.md) has the instructions for contributors (shared Gradle locking, JDK 21), and [`android/README.md`](android/README.md) covers installing a build on a phone.

## Status and requirements

- **Android version.** Android 11 (API 30) or newer, the first version with the scoped storage rules and `MANAGE_EXTERNAL_STORAGE` that Anteater relies on.
- **Permissions.** "All files access" is required, to read folders outside MediaStore such as WhatsApp's `.nomedia` folders and to manage the trash. `QUERY_ALL_PACKAGES` lets it tell which APK files belong to an app you already have. The manifest removes `android.permission.INTERNET`.
- **Distribution.** A sideloaded APK from the [GitHub releases page](https://github.com/Bert0ns/anteater/releases). It is not on Google Play because of its storage access policy.

## Principles

- **Practical over pretty.** A clean, minimal UI whose features work.
- **Recall over precision.** Surface candidates for review. Missing clutter is worse than asking about a keeper.
- **Private by design.** Everything stays on the device, and the app cannot connect to a network.
- **Nothing is lost by accident.** A page of deletions has an Undo, a favourite asks first, a compression keeps its originals in the trash, and deleting for good asks first.

## Repository layout

| Path | Contents |
|---|---|
| [`docs/design.md`](docs/design.md) | Design document: goals, decisions, architecture, roadmap |
| [`lab/`](lab/) | Python lab: reference implementation of detectors and labeling tools |
| [`android/`](android/) | Android app: Kotlin and Jetpack Compose |
| [`fixtures/`](fixtures/) | Golden test images and videos for parity verification |
| [`site/`](site/) | Website, built with Astro, in English and Italian |
| [`docs/screenshots/`](docs/screenshots/) | Rendered application screenshots |

## Roadmap

The next steps are in [`docs/design.md`](docs/design.md#11-future-work-and-open-questions), section 11. The main one is measuring the recall of the default thresholds and the sensitivity presets on newly labeled photos and videos ([#673](https://github.com/Bert0ns/anteater/issues/673)).

## Features

On Android 12 and newer, Material You supplies the accent colors for buttons, tabs and navigation. The circular Anteater mark appears at the top of Clean and on the access and welcome screens.

On a phone, the bottom bar switches between Clean, Storage and Trash. Open Settings from the gear. On an open Fold, Settings joins the bottom bar and lists can sit beside their detail pages. Switching destinations keeps your review marks, selections and scroll positions.

### Categories and cleanup

Clean shows every category before, during and after a scan. Before the first scan, unknown sizes appear as `? GB`. Empty categories stay visible and cannot be opened.

In the Photos tab, Exact copies, Similar copies, Documents and notes, and Bursts come first when they have results, in that order. The other categories with results are ordered by how much space they can free.

- **Exact copies.** Identical files, matched with xxHash3-64.
- **Similar copies.** Recompressed, resized or edited copies, found with 64-bit DCT perceptual hashes (pHash) and PE-Core embeddings.
- **Bursts.** Photos taken at most three seconds apart.
- **Blurry.** Low Laplacian sharpness on the subject, so intentional portrait blur is not flagged.
- **Too dark or too bright.** Pocket shots, black frames and blown-out images, from luminance histograms.
- **Screenshots.** Directory, display dimensions and missing camera metadata.
- **Documents and notes.** Slides, whiteboards, handwriting, receipts and printed pages, from PP-OCRv4 text coverage and zero-shot classification.
- **Forwarded.** Memes and greeting images in messaging folders that lack camera metadata.
- **WhatsApp stickers.** Files in messaging apps' sticker folders.

A photo category opens into a grid with the suggested deletions already marked by a red border and a red trash icon. The image stays fully visible. A tap flips a mark, a long press or the expand icon opens the image at full size with the reasons it was flagged, and a menu sorts by day, week, month or size. The button under the grid moves the marked images to the trash and shows an Undo snackbar. Finishing a category opens a summary page that undoes the whole category in one tap and offers the next heaviest category of the same type.

Tap the grid icon in Clean, Storage or Trash to cycle through 4, 3, 2 and 1 columns. Anteater remembers the choice separately for the closed and open Fold layouts.

At full size you can change the mark with the Keep or Trash switch, share the file or add it to the gallery favourites. One swipe down closes a photo, and a tap hides or shows the bar. Swiping up while the bar is shown, or tapping its info button, opens the file details. You can see the name, folder, size, type, resolution, dates and the length of a video.

### Duplicate and burst groups

Exact copies, similar copies and bursts open as groups. The app picks the best copy to keep, such as the highest resolution or the sharpest shot, and shows it beside the others. At full size, a "Show the best" switch flips to the best copy on a phone, and an unfolded Fold shows both copies side by side with synchronized zoom.

### Videos

The Videos tab of Clean has its own scan, counts and total. Exact copies, Similar copies, Takes of one moment, Short clips and Blurry come first when they have results. The other categories with results are ordered by how much space they can free.

- **Exact copies.** Same size and content hash.
- **Similar copies.** Videos of nearly the same length (within 100 ms) whose five PE-Core frame embeddings match and that start on the same frame, by its perceptual hash. Every copy in a group matches the one that is kept. It finds the re-encoded copy WhatsApp keeps in `Sent` and keeps the camera original. It has a threshold of its own.
- **Blurry** and **Too dark or too bright.** The median over the five frames, with thresholds of their own.
- **Forwarded.** Every video in a messaging app's folder, `Sent` included.
- **Takes of one moment.** Camera videos that start within five minutes of the previous one's end, split where the frames differ. There is no best take, so nothing is preselected.
- **Short clips.** Clips under 15 seconds, scored higher when a camera photo was taken beside them, they are a failed take, they are dark or blurred, or they are silent clips in a chat folder.

A tile shows a frame, the length and the size. In the video lists some tiles move, muted, so you can decide at a glance: two play their clip and the others cycle through frames. In a video category a video's score is multiplied by its size, so large videos come first.

Holding a tile opens the video in the app (Media3 ExoPlayer), where it starts muted and loops, with a strip of five frames to jump to. The bar hides while it plays. Swiping up brings it back, and swiping down while it is hidden closes the view. Holding a finger on a playing video opens a speed slider from 0.25x to 4x, and a swipe sideways locks the speed.

### Audio

The Audio tab of Clean lists categories found by the normal scan, with results ordered by how much space they can free.

- **Exact copies.** Same size and content hash. A copy outside the messaging app folders is kept first.
- **Short audio.** Recordings under 4.5 seconds, marked for the trash. Files in `Ringtones`, `Notifications` and `Alarms` folders are never flagged.

Each row has a play button, and a mini-player above the buttons shows a seek bar, the length and a 1x, 1.5x or 2x speed, then moves on to the next file. Holding a row opens the file at full size, where a live spectrum moves with the sound while it plays.

### Files

The Files tab of Clean orders categories with results by how much space they can free. "Exact copies" holds identical files, "Empty and temporary files" holds the files of 0 bytes and the unfinished or temporary ones (`.part`, `.crdownload`, `.tmp` and the like), and "Installed APKs" holds the `.apk` files whose app is already installed at the same or a newer version. Holding a file opens it at full size with its name, folder, size and date, and an "Open with" button for every kind but APKs.

Files and audio in WhatsApp's `Databases`, `Backups` and sticker backup folders, and in folders whose name starts with a dot, stay hidden. Each has a switch in Settings that starts on, and turning it off shows them.

### Storage and compression

**Storage** lists every photo, video, audio file and other file largest first, with nothing preselected, plus the **Folders** storage map and **Organize Downloads** on Files. From Storage you can trash big files directly or compress large photos and videos. Active and scheduled batches appear in a **Compressions** queue row.

A horizontal pastel bar shows how much space photos, videos, audio, files, apps and the system use. The dots on the media tabs match their segments.

#### Photos

- **Three levels.** High quality is JPEG 90 at full resolution. Balanced is JPEG 85 and scales photos above 50 MP down to 50 MP. Smallest is JPEG 80 and scales photos above 12 MP down to 12 MP. Balanced saved a median 47% on one phone's camera photos in the lab.
- **Split comparison.** A slider compares the original with the real recompressed result before you confirm, and zooms down to single pixels.
- **Metadata.** The copy keeps the standard EXIF tags (date taken, camera and lens, orientation), GPS and, on Android 14 and newer, the Ultra HDR gain map. It loses the original XMP (except the new gain map's), the Samsung SEF trailer, C2PA credentials, IPTC, the EXIF thumbnail and the shooting mode info, and maker notes are not guaranteed. The summary says so before you confirm. If the photo was a gallery favourite, Android asks you, through a system dialog, to mark the copy as a favourite again.
#### Videos

- **Caps.** You pick the highest resolution (Original, 1440p, 1080p or 720p) and frame rate (30 or 60 fps) of the copies, 1080p and 60 fps at first. The phone's HEVC encoder re-encodes them (Media3 Transformer), and nothing is upscaled.
- **Which videos.** A video scan has to read them first. Only `.mp4` files with one video track and at most one audio track qualify, and only when their bitrate is at least 1.5 times the target for the chosen caps. MOV files and videos saved by Samsung's editor stay out.
- **HDR.** HLG stays HDR, on a phone with an HDR encoder (Android 13 or newer). HDR10 and HDR10+ videos are left as they are.
- **What is lost.** The date, the place and the rotation are kept. Samsung's recording data is lost, and a slow motion video loses Samsung's slow motion editing.
- **Checked first.** A copy replaces its original only if it is smaller and passes checks on its codec, length, frame count and first and last frames. Before confirming, a slider plays a 3-second clip of the original next to the compressed copy with synchronized zoom.

#### Batches

- **Reversible.** Originals go to the trash, and one button undoes the whole batch.
- **Background.** A batch holds photos or videos and runs with a notification that opens the Compressions queue. A photo batch pauses while the phone is severely hot, and a video batch does not.
- **Pause and resume.** Pause waits for the photo in progress. A video in progress stops and starts again from the beginning on Resume. A paused batch can also be ended.
- **Later.** A new or paused batch can be scheduled after a time, with the option to wait for the charger.
- **Kept across restarts.** The batch is saved after each file, so one that Android kills, or that a reboot interrupts, goes on later.

### Trash and undo

- **By day.** The trash screen groups removed files by the day they were trashed, with tabs inside each day for All, Photos, Videos, Stickers, Audio and Files.
- **Where.** A `.anteater-trash` folder at the root of each storage volume, with a `.nomedia` file. Moving is a rename on the same volume, never a copy, and the folder survives an uninstall.
- **Retention.** 30 days by default, or 7, 14, 60 or 90 days in Settings. The scan purges expired files, and so does opening the app while the daily scan is off. Files are deleted for good only when the retention ends, when you delete them from the trash, or when you tap "Free X now". The last two ask first.
- **Restore.** A file goes back to its original path, and is not restored over another file.
- **Freeing space now.** After a page that trashes more than 1 GB, the snackbar offers "Free 2.3 GB now". It asks first, then deletes only the files of that page.

### Favourites and protection

- **Gallery favourites.** Photos and videos you hearted in the gallery show a heart and start unticked. You can heart or unheart one from the full-size view.
- **Confirmation.** A page that marks a favourite for the trash asks first.
- **Recall over precision.** Protections never hide a candidate. They only move it down the order.

### Background scans

After granting All files access, tap **Scan now** in Clean to start the first scan. The scan icon starts or stops the scan for the current tab. The last-scan time opens the scan sheet to schedule a photo or video scan or manage the daily scan. A running scan shows a notification that opens the app and offers a stop button.

- **Daily scan.** Once a day, at 02:00 at first and while the phone charges. The scan sheet shows its switch and opens the Daily scan page to change the time or what it analyses. It runs only in the 4 hours after the chosen time, and otherwise skips the day.
- **Scheduled scan.** "Schedule" plans one photo or video scan after a time you pick, optionally waiting for the charger.
- **Photos.** The normal scan finds and records videos but never opens them, so you do not pay for the video steps.
- **Videos.** The daily scan analyses new videos only after you ran "Scan videos" once.
- **Switches.** Settings turns the daily scan off and on, and has "Analyse images in the daily scan" and "Analyse videos in the daily scan", both on by default. With both off, the daily run only empties the expired trash.
- **Heat.** The scan shows a line when the phone is hot enough to slow it down, and does not pause for it.

### Settings and storage map

- **Trash retention**, **Daily scan**, **Haptics**, and **Language** on Android 13 and newer.
- **Detection thresholds.** A slider for each category except Exact copies, WhatsApp stickers, Takes of one moment and the file categories, with live candidate counts. Similar copies, Blurry and Too dark or too bright have a second slider for videos, Short clips has one for videos only, and Short audio one for audio. Three presets, Conservative, Balanced and Aggressive, set every slider at once for a shorter or a deeper review.
- **Excluded folders.** Folders and their subfolders left out of the review and the map.
- **Hidden app folders.** One switch per preset folder rule that matches something on the phone. It starts on, which hides the rule's files and audio, and turning it off shows them.
- **Storage map.** A treemap of the space per folder, with lines for videos, audio and other files. Tap a block for its size and file count, open it, or exclude the folder.
- **Organize Downloads.** Opens from Settings and from the Files tab of Storage, before the first scan too. Moves the photos, videos, audio and documents sitting directly in `Download/` to `Pictures/`, `Movies/`, `Music/` and `Documents/` on the same volume. Nothing is preselected and nothing is overwritten: a file whose name is taken stays in `Download/`. Subfolders, archives, APKs, other files, empty and temporary files, and files modified in the last 5 minutes stay put.
- **Scan report.** The last scan, the steps that have not covered every file, what the app takes on the phone, and Space freed, the history of what deletions and compression gave back.

### Home screen widgets

Anteater provides home screen widgets that show how much space you can free and open the matching review page in one tap:

- **Total.** The space you can free across photos, videos, audio and files. Tapping opens the heaviest tab of Clean.
- **One category.** One category you choose, or the heaviest one across all four types, with its drawing and size. Tapping opens that category.
- **Nest.** The total for one type (or the heaviest type) with bubbles sized by the space of its five heaviest categories. Tapping a large bubble opens its category, and tapping elsewhere opens the tab.
- **Where to start.** The total for one type (or the heaviest type) over its first categories, in the order of Clean, with their count and size. Tapping a row opens its category, Start opens the first one, and tapping elsewhere opens the tab.

Widgets show no personal photos, thumbnails, file names or paths, and never delete files. They update when your figures change and have no periodic refresh.

## License

Anteater is free software, released under the [GNU General Public License v3.0](LICENSE).

# Anteater for Android

Kotlin and Jetpack Compose (`docs/design.md`, D1). Android 11 (API 30) or newer, the first version with the storage rules the design relies on (§4, §9). The code mirrors the [Python lab](../lab/): the same component names and the same types, so a detector moves from one to the other mostly by translation.

## Build

You need JDK 21 or newer (Robolectric needs it for the unit tests on SDK 37) and the Android SDK (Android Studio installs both). Point `ANDROID_HOME` at the SDK, or write `sdk.dir=/path/to/sdk` in `android/local.properties`.

```bash
cd android
./gradlew ktlintCheck assembleDebug testDebugUnitTest lintDebug compileDebugAndroidTestKotlin :baselineprofile:compileNonMinifiedReleaseKotlin
```

`./gradlew ktlintFormat` fixes the formatting that `ktlintCheck` reports (rules in `.editorconfig`).

Every build takes its version code and name from [`version.properties`](version.properties), which changes only when a release bumps it (see Release), so a local build, the release workflow and F-Droid give a commit the same version.

Unit tests run on the JVM with Robolectric, so they need no phone. CI runs the same tasks on every pull request that changes `android/`, `fixtures/`, `lab/src/` or the workflow itself (`.github/workflows/android.yml`, `.github/actions/`), in three jobs side by side: the tests of the package `ui` (`-PtestPart=ui`), all the other tests (`-PtestPart=rest`), and the rest of the command, which keeps the debug APK as an artifact. The required check `android` passes when all three do, or when nothing of that changed and they were skipped.

A run filtered to one test used to abort the JVM now and then with `Class not found: java/nio/FloatBuffer` (or `ShortBuffer`, exit 134) before any test reported (#377). Robolectric's native runtime builds Android's `JniConstants` on the first native graphics call, with a `JNIEnv` that is not the calling thread's, and when that call came from a worker thread (a scan decoding on `Dispatchers.Default`) the lookup failed. `WarmedNativeRuntimeLoader` (`src/test`, registered in `META-INF/services`) makes that first call on the test thread when the runtime loads (native graphics tests on SDK 36 and later). A test that decodes images off the test thread needs no setup of its own.

Detector tests compare with the lab's golden fixtures (`fixtures/golden`), decoding them with Android's own decoders through Robolectric's native graphics.

Instrumented tests run on a connected phone. The app trash tests move files on its real shared storage under `Pictures/anteater-test` and place a temporary sentinel in the real device trash to verify it survives, cleaning up after themselves:

```bash
./gradlew connectedDebugAndroidTest
```

That task installs the debug app over any installed Anteater and uninstalls it when it ends. On a phone you use, build with `-PapplicationIdSuffix=.heiccheck`, which installs beside Anteater, and run the test by hand: `HeicRotationDeviceTest` lists the commands.

The build command above compiles these tests (`compileDebugAndroidTestKotlin`) without running them, so a change that breaks one fails CI.

## Offline builds

The build downloads PP-OCRv4 from Hugging Face and PE-Core-T16 from a release of this repository that holds only the model (`DownloadModel` in `app/build.gradle.kts`), each checked against a pinned SHA-256. YuNet comes from `lab/src/anteater_lab/assets/`. For a build with no network during Gradle, such as F-Droid's, fetch the files first and point `-Panteater.modelsDir` at them:

```bash
./gradlew --offline -Panteater.modelsDir=/path/to/models assembleRelease
```

The directory holds each file at the name it has under `app/build/generated/<task>/` (`ppocr/ch_PP-OCRv4_det_infer.onnx`, `pe_core_t16_256.onnx`). The URL and SHA-256 of each are in the `files` of `downloadPpocr` and `downloadPeCore`. With the property set, the build copies the files after checking their hash and never opens a connection. A missing file stops it with the URL to fetch it from, and a hash that does not match stops it as well. Gradle's own dependencies still need the Gradle cache (or `--offline` once it is warm).

`assembleRelease` succeeded this way with no network at all (`unshare -rn`, which leaves only the loopback) and the Gradle cache already warm (#652).

## Dependency updates

Dependabot opens pull requests once a month ([`dependabot.yml`](../.github/dependabot.yml)), one group for each ecosystem. ONNX Runtime and Media3 are left out of the groups, so each comes in its own pull request. A green CI is not enough to merge these two: try them on a phone first. ONNX Runtime can change the embeddings and the other models' results, and Media3 can change the video encodes, previews and playback.

cryptohash stays at 1.0.2. 2.0.0 brings in `com.appmattus.uint:uint128`, which calls `Runtime.version()` when it loads. Android has no such method, so R8 fails on the release build and hashing would crash on a phone ([appmattus/crypto#191](https://github.com/appmattus/crypto/issues/191)). Neither the JVM tests nor CI's debug build show it, so run `assembleRelease` on an update of a library that also ships a plain JVM artifact.

A Gradle update that adds a runtime dependency from a group `GenerateLicenses` does not know fails the build until its license is added to `app/build.gradle.kts`.

## Install (sideload)

Enable USB debugging on the phone (see the [lab README](../lab/README.md#data); from WSL, forward the phone with usbipd-win first), then:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Benchmark build

A debug build runs the Kotlin image preprocessing about three times slower than a release one (`docs/design.md` §5), so measure on this one. It is the release build, not debuggable, with `profileable` in its manifest so the shell can profile it, and signed with the debug key, so it needs no release keystore:

```bash
./gradlew assembleBenchmark
adb install -r app/build/outputs/apk/benchmark/app-benchmark.apk
```

It keeps the debug build's application id and signature, so it installs over a debug build and keeps its index. A release build has another signature: uninstall it first, which drops its index. CI does not build it.

### README screenshots

`ReadmeScreenshots` renders the home, review pages, groups, the full size view, the video tabs and review pages, the photos of Storage, the compare page, the trash, settings and the storage map on the JVM in the dark theme at `xhdpi` (`822x1782`), with the real composables and theme, using the sample photos in `site/src/assets/samples/`. `-PreadmeScreenshots` makes it write `docs/screenshots/*.png` and `site/screenshots/en/*.png` in English, and `site/screenshots/it/*.png` in Italian. Without the property Gradle leaves the test out, so a normal run leaves the files alone and CI does not depend on them:

```bash
./gradlew -PreadmeScreenshots testDebugUnitTest --tests '*ReadmeScreenshots'
```

### UI gallery

`UiGallery` renders every screen and key state of the app to PNG files, for a review of the UI by someone who cannot hold the phone. It drives the real `App` (the navigation bar, the top bar, the snackbar and the dialogs) with the real view models, over a library drawn in code: no photo and no file from a device is involved. It makes more than 300 images, in Italian and in English, and some of them in the dark theme, with a font scale of 1.5 and on an unfolded Fold. `-PuiGallery` turns it on, and without it Gradle leaves the test out. The `ui-council` skill (`.agents/skills/ui-council/`) runs such a review with two models. The images go to `/tmp/anteater-ui-gallery`, or to the folder given as `-PuiGallery=<folder>`, with an `index.md` that says what each one shows:

```bash
scripts/gradle-run.sh -PuiGallery testDebugUnitTest --tests '*UiGallery*'
```

A run renders in four parts side by side when 14 GB of memory are free (`scripts/gradle-run.sh` decides), and takes about eight minutes then, longer with less. It starts by removing the images of the run before. To render only some scenes, name them in the filter: `--tests '*UiGallery*trash-day*'`. Nothing it writes belongs in the repository. Compare two runs by rendering into two folders. A few images always differ: the paths of audio and files hold a random folder name, and files that went into the trash together come in any order. Every scene is a `Scene` in `GalleryScenes.kt`, and a new one needs only its id, its text for `index.md` and the steps that reach it.

A few things come out different from the phone. The test window has no status bar or gesture bar. A dialog is as wide as the screen, where the phone leaves a margin on each side. The paths in the full size view start with a folder in `/tmp`.

### Compose compiler reports

`-PcomposeReports` makes the Kotlin compile write the Compose compiler's stability reports and metrics to `app/build/compose_compiler`: `app-composables.txt` (which composables skip, and the stability of each parameter), `app-classes.txt` (the stability of each class) and `<variant>/app-module.json` (the totals). It is off by default. Gradle's build cache restores a compile without running it, and then writes no reports, so rerun the compile task:

```bash
./gradlew -PcomposeReports compileBenchmarkKotlin --rerun
```

The compiler runs with strong skipping, so a parameter that the report does not mark `stable` is compared by identity and the composable still skips when the same instance comes back.

### Trace sections

The code names its heavy steps with `androidx.tracing`, so a Perfetto trace of the benchmark build shows them. The names are stable, because the measurement script looks them up. A step that suspends is an async section, and the others are plain ones.

| Section | Where |
|---|---|
| `Index.indexedMedia` | `ImageIndex.indexedMedia`: reading every image and signal |
| `Ranker.rank` | `Review`'s calls of `Ranker.rank` |
| `Review.overview`, `Review.counts`, `Review.page` | the three `Review` loads, each with the two above inside |
| `Pipeline.walk`, `Pipeline.metadata`, `Pipeline.jpegHeaders`, `Pipeline.detectors`, `Pipeline.embeddings`, `Pipeline.embeddedDetectors`, `Pipeline.groupDetectors` | the phases of `Pipeline.run`, with the same times as the `scan-time` log. The detectors that read the embeddings run beside the embeddings (`embedAndClassify`), so `Pipeline.embeddings` holds their first part, from the start of the two to the last batch stored, and `Pipeline.embeddedDetectors` the rest. The sum of the two is the classification phase. The log's `embeddings` time also holds what comes just before the trace's `Pipeline.embeddings`: the reads of the stored embeddings and of the analyzed paths, and the first `Pipeline.tasks` section |
| `Imaging.decode` | one image's decode at one sample size, with its bounds read the first time. In the detectors phase an image's steps share their decodes (`Pixels`), so an image has one for each sample size its steps need: 1 for a sticker, a PNG or a small JPEG, up to 3 for a JPEG whose drafts at 640, 512 and 256 all differ |
| `Text.preprocess`, `PeCore.preprocess` | one image's preprocessing, each with `Imaging.decode` inside |
| `Onnx.run.yunet`, `Onnx.run.ppocr`, `Onnx.run.pecore` | one `ModelRuntime.run` call of `OnnxRuntime`, named after the model it runs (the faces, the text coverage and the embeddings) |
| `Imaging.exif`, `Imaging.gray` | one `orientation` read of the EXIF, once per image in the detectors phase, and one grayscale at one side computed from a decode: in the detectors phase, one at 512 for `blur` and one at 256 that `exposure` and the perceptual hash share. Each holds the `Imaging.decode` and `Imaging.exif` it is the first of its image to need |
| `Detector.<id>.image`, `Detector.<id>.sticker` | one per-image detector's `analyze` call on one image, for each of `blur`, `exposure`, `faces`, `screenshot`, `sticker`, `document` and `forwarded`. `.sticker` is for an image in a sticker folder, so stickers can be split out. An async section. The detectors of an image run from the largest draft side down (`faces` at 640, `blur` at 512, `exposure` at 256), and a decode shows inside the first one that needs it, so a later one that shares it is shorter by that much |
| `Pipeline.phash.image`, `Pipeline.phash.sticker` | one perceptual hash. It reads the grayscale `exposure` computed, so it holds no decode unless exposure did not run on the image |
| `Pipeline.tasks` | the building of the detectors' tasks: the index reads that tell what each image still needs. In the detectors phase one section for all of them; in the classification one for the images whose embedding was stored already, then one for each batch of embeddings |
| `Pipeline.store` | the collector's writes of `STORE_BATCH` images' results at most, in one transaction (`storeOutcome` for each image) |
| `Pipeline.storeMetadata`, `Pipeline.storeJpegs` | one transaction of the metadata or the JPEG headers phase, `STORE_BATCH` images at most. The reads run on 4 to 8 threads outside these sections |
| `Walk.list`, `Walk.stat` | the walk's `listFiles` of one folder, and the `readAttributes` of all its entries (one section for the folder, not for each entry) |
| `Walk.mediaStore` | the MediaStore pass: the query, and the stat of each row's file the walk did not find. Not the emits, which wait for the collector |
| `Index.recordAll` | `ImageIndex.recordAll`: one transaction of the walk, `RECORD_BATCH` images at most |
| `Group.<id>.analyze`, `Group.<id>.store` | a group detector's `analyze`, and the writes of its signals and fingerprint, for `exact_duplicate`, `near_duplicate` and `burst` |
| `Trash.items` | `AppTrash.items()`: reading every item folder of the trash, six at a time. It runs inside the calls that list, purge or restore, not the scan's `purgeExpired` |
| `Trash.purge`, `Trash.unheld` | the scan worker's `purgeExpired`, which reads the trash one item after another, and the paths it left unheld, taken from that read with no second listing |
| `Compress.list` | `CompressViewModel.refresh`: reading the photos, the favourites and the retention for the compare page and the Compressions page |
| `Tile.wait`, `Tile.decode <bucket>` | one grid tile's decode (Storage, trash and review tiles, `TileDecoder`): the wait for one of its permits, and the decode holding it. The permits are the cores minus two, from 2 to 6; the full size views keep Coil's default 4 and have no such section. The bucket is the file's size rounded up to 1, 2, 4, 8, 16 or 32 MB (`<=8MB`, `>32MB`), never a name. On a hit of the tiles' disk cache the file is the thumbnail, so `<=1MB`. Both are async sections, so how many `Tile.decode` overlap at one time is the parallelism |
| `Tile.hit`, `Tile.miss` | one grid tile's lookup in the tiles' disk cache (`TileCache`), a section of no length: a hit decodes the thumbnail, a miss the original. A file under 1 MB, and a tile Coil's memory cache serves, has neither. Never a name |
| `Tile.store` | the JPEG encode and the write of a miss's thumbnail, right after its `Tile.decode` |
| `Tile.prepare` | one load of the job that fills the tiles' disk cache after a scan (`TilePrepareWorker`), like `Storage.tile` |
| `Storage.tile` | one Storage photo tile's image load, from Coil's request start to its success, error or cancel. The tiles of a screen overlap, so the time to the first screen of tiles is from the first start to the last end |
| `Review.tile` | one review tile's image load, like `Storage.tile` |
| `Compressor.preview` | one `Compressor.preview`, the before and after of the compare page, inside its lock (not the wait for the one before) |
| `Trash.list` | `ReviewViewModel.openTrash`: reading the trash's list, after the screen is already up and loading |
| `Trash.tile` | one trash tile's image load, like `Storage.tile` |
| `StorageMap.build` | `ReviewViewModel.openStorageMap`: reading the images that are not in the trash and building the folder tree |
| `StorageMap.layout` | `layoutTreemap` for the map on screen, in the composition, so it runs again when the folder or the size changes |
| `FullSize.image` | the image load of the review's and the trash's full size view (`ZoomableImage`), from Coil's request start to its end |
| `TiledImage.base` | the base image load of a `TiledImage` (Storage's full size photo and the compare page's before and after), like `FullSize.image` |
| `TiledImage.prefetch` | the load of the next photo's base image while Storage's full size view shows the current one (`FullSizeLoader.prefetch`), like `TiledImage.base`. It starts after the shown photo's base ends, and a swipe that lands on it finds the image in the cache, or waits for the prefetch to end, so its `TiledImage.base` is short |
| `FullSize.placeholder.hit`, `FullSize.placeholder.miss` | a full size view's lookup of its file's grid tile in Coil's memory cache, a section of no length: a hit draws the tile at once, a miss leaves the view blank until the image arrives. Never a name |
| `TiledImage.tile` | one `BitmapRegionDecoder.decodeRegion` of a `TiledImage`: a view's missing tiles are one decode of their bounding box, so it is one for the view, not for each tile |
| `Video.start`, `Video.seek` | the full size player (`VideoPlayback`): from a new video's start, and from a seek, to the first frame the player draws (`onRenderedFirstFrame`). An async section, and only one of each is open at a time: a new start or seek ends the one before |
| `Video.build`, `Video.stop`, `Video.detach`, `Video.release` | the full size player's calls: building it, `stop` and `clearMediaItems` when it moves to another video, `clearVideoSurfaceView` (which waits for the player to let go of the surface), and `release`. They run on the main thread, so each blocks it that long |
| `Frame.wait`, `Frame.decode`, `Frame.retry` | one video frame's decode (`QueuedFrameDecoder`, every video frame the app shows): the wait for one of its 2 permits (`FRAME_DECODES`), still frames before slideshow frames, the decode holding it, and the second decode of a frame whose first one failed, which runs alone. Async sections, so how many `Frame.decode` overlap at one time is the parallelism. A load section (`Videos.tile`, `Review.slideshow`, ...) holds its frame's wait and decode |
| `Frame.hit`, `Frame.miss` | one video frame's lookup in the frames' disk cache (`TileCache.frames`), a section of no length: a hit decodes the stored JPEG as a tile does (`Tile.wait`, `Tile.decode`), with no `Frame.wait`; a miss decodes the video. A frame Coil's memory cache serves has neither. Never a name |
| `Frame.store`, `Frame.skip` | after a miss, on the frames' own thread: the JPEG encode and the write of its frame, or a section of no length for a frame that is not stored (a transparent pixel, a colour space other than sRGB, or a config other than ARGB_8888 and RGB_565) |
| `Clip.start` | a tile's loop (`ClipLoop`): from a play to the loop's first frame, like `Video.start` |
| `Clip.build`, `Clip.detach`, `Clip.release` | the same calls for a tile's loop. The loops run on their own thread, not the main one |
| `Preview.make` | one transcode of a video larger than 1080p into the preview its tile loops (`VideoPreviews`, #482), made by the job after a scan or on a tile's first view, holding one of the 2 frame decode permits. An async section: its `Frame.wait` comes before it, and a view that leaves cancels it |

Sections are per image at the finest, never per pixel or row. Perfetto shows the async sections on process tracks and the others on thread tracks, so a query for a name must read both.

### Measuring

`scripts/measure.sh` measures the benchmark build on a connected phone, and prints one line per number:

- `cold start`: `TotalTime` of `am start -W`.
- `home ready`: from the start of the process to the end of the last `Review.overview` before the category opens, from a Perfetto trace.
- `category open`: the length of the first `Review.page`, from the same trace.
- `scroll frames`, `scroll janky frames`, `scroll p90`, `scroll p99`: `dumpsys gfxinfo` over ten flings on the category page.
- `storage open`: from the start of the first `Storage.tile` to the end of the last one of the first screen, after the tap on the Photos tab of Storage. The first screen's tiles are the loads that start within a second of the first one, since a list composes them together and the script scrolls seconds later. The page is opened right after the category, so its tiles load from a cold image cache.
- `storage tiles`: how many tile loads the first screen started, the slowest one, and the most open at once. A count of loads in flight, to tell a slow decode from a queue.
- `storage tile cache`: the `Tile.hit` and `Tile.miss` sections while the first screen loaded. The tiles' disk cache outlives the process, so a cold start still opens the page warm when an earlier run, a scan's preparing job or the user loaded those tiles. To time it with the cache cleared, clear the app's cache first (App info, Storage, Clear cache; `adb shell pm trim-caches 999G` does it for every app on the phone).
- `storage scroll frames`, `storage scroll janky frames`, `storage scroll p90`, `storage scroll p99`: as `scroll`, over ten flings on the photos of Storage.
- `trash open`, `trash tiles`, `trash tile cache` and `trash scroll ...`: the same for the trash, from the first `Trash.list` to the last `Trash.tile` of the first screen.
- `storage map open`: from the first `StorageMap.build` to the end of the `StorageMap.layout` that follows it.
- `indexed images` and `last scan` with the new or changed files, the time of each phase and the group detectors that ran or skipped: what the last scan logged under the `scan-time` tag (`adb logcat -s scan-time`), while the log still holds it. Scan status in Settings shows the total time of the last scan.
  The `last scan` lines also hold, after the new or changed files and before the phase times:
  - `walk folders`, `walk entries`, `walk sniffed`, `walk mediaStoreRows` and `walk duplicates`: the folders and entries listed, the files whose head the walk read, the MediaStore rows, and the photos and videos MediaStore found that the walk already had, which it leaves out before their stat;
  - `files`: the files the scan found that are neither photos nor videos, which it records with their kind (docs/design.md §4);
  - `walk unknownContainers` and `walk unknownBrand '<brand>'`: the `ftyp` and EBML files the walk sniffed and turned away because it did not know their brand, in all and for each brand (an `ftyp` major brand, or `ebml/` and the DocType). A brand there may be a video format the list misses (docs/design.md §4). The walk records such a file as a file and does not sniff it again, so it is counted only by the scan that first sniffs it;
  - `trash items`: the items the trash held when the scan listed it;
  - `detectors tasks`, `embeddings tasks` and `embedded_detectors tasks`: the images each step worked on (the last two run at once, as one phase), and `detectors sticker tasks` and `embedded_detectors sticker tasks`, how many of them are stickers; `stickers` is the stickers among all the readable images;
  - `<group detector> rewritten`: the images a group detector that ran wrote again, the others keeping their rows. An image in two groups is written again at every run by each of their detectors, since each one's rows end up before the other's;
  - after the phase times, `thermal <phase> <status>`: `PowerManager.currentThermalStatus` (0 none, 1 light, 2 moderate, 3 severe, up to 6 shutdown), read once when the phase starts.

It needs the phone unlocked with its screen on, and [uv](https://docs.astral.sh/uv/), which installs the `perfetto` Python package for `scripts/trace_times.py` and downloads Perfetto's `trace_processor` the first time. It records one Perfetto trace of the whole run, which takes about two and a half minutes since the trace has a fixed length. It starts the app cold, opens one category from the home, scrolls it and goes back, then opens the photos of Storage, the storage map and the trash, and scrolls the photos and the trash. It opens "Similar copies" (or "Copie simili"), or the category named in its arguments, which must have something to review. It refuses a name that is not a category title, and stops before the flings if the category screen did not open. It taps the title on the tab of Clean that is open, and Clean opens on the tab used last, so to measure a video category, such as "Short clips" with its tiles playing (#398), open the Videos tab by hand before the run. A Storage or a trash with nothing in it is not scrolled and has no number.

The taps are all in the header of the script and in `measure.sh -h`, and they are all it makes:

- the title of one category on the home;
- "Storage" in the navigation bar, and its "Photos" tab;
- "Folders" on Storage, which opens the storage map, a screen that only reads;
- "Trash" in the navigation bar, which opens the trash (it is not a Trash button), and "Clean".

Besides those it swipes to scroll the category, Storage and the trash, and presses Back. It never taps a tile, a checkbox, Compress, Trash on a selection, Keep, Skip, Undo, Exclude or Scan now. It only goes on from the home, which it recognises by the gear and the category's title, and stops when a screen is not the one it expects.

**By hand: the full size view and the summary.** Both need a tile, so the script leaves them out. Start `scripts/measure.sh --by-hand 120` instead: it makes no tap and no swipe, starts the app cold and records for that many seconds while you use it. In that time open the full size view of a review image or a trash image (long press a tile), swipe to the next one, and for the photos of Storage long press one and zoom, or select photos, tap Compress and wait for the previews. When the trace ends it prints:

- `summary previews`: the length of each `Compressor.preview`, in order. The first one is the time to the first before and after, from the moment the compare page opens, since the page starts it at once.
- `full size image`: each `FullSize.image`, the load of the review's and the trash's full size view.
- `zoom base image`: each `TiledImage.base`, the base image of Storage's full size photo and of the compare page's slider.
- `zoom prefetch`: each `TiledImage.prefetch`, the next photo's base image, loaded while the current one shows. After a swipe to a prefetched photo, its `TiledImage.base` is a few ms.
- `full size placeholder`: how many full size views found their grid tile (`FullSize.placeholder.hit`) and how many did not.
- `grid tile loads after the first full size view`: the `Storage.tile`, `Review.tile` and `Trash.tile` loads that start after the first full size image of the trace. Open the view, swipe, press Back and touch nothing else: 0 means the grid kept its tiles in memory.
- `zoom tile decodes`: how many `TiledImage.tile` decodes the zooms made and the slowest. One decode reads the bounding box of a view's missing tiles.

**The Videos tab: `--videos [SECTION...]`.** `scripts/measure.sh --videos` measures one category of the Videos tab with its tiles moving, "Short clips" by default or the video category named in its arguments (which must have something in it). It records a longer trace, 200 seconds long, with the scheduler, the frames and the codecs too, and does the following after the cold start:

- opens the Videos tab, then the category, and waits for the first tiles;
- 10 s idle, then flings over the grid;
- a long press on the first tile, which opens its full size view without selecting or marking it;
- 3 swipes to the next videos, a swipe up that brings back the bar (it hides while a video plays) and keeps it, 2 taps on frames of the strip, and a tap in the centre of the video to pause it and another to play it;
- Back twice: out of the full size view, then out of the section.

It never taps a checkbox, the heart, "Exclude folder", Trash, Keep or Continue. At each step (`grid`, `grid-after-scroll`, `full-size-playing`, `full-size-after-paging`, `after-full-size` and `left-section`) it prints the app's memory summary from `dumpsys meminfo`, and saves the full `meminfo` and `dumpsys media.resource_manager` (the codecs in use) in a folder under `/tmp`, which it names on its last line (`kept:`) and which also holds the trace and the logcat. Keep them there: the logcat may hold a path. It prints the frames of the idle grid, of the flings and of the full size view and Back, from `dumpsys gfxinfo`, and the lines of `scripts/trace_times.py --videos` for the saved trace:

- `video grid open`, `video grid frames`, `slideshow frames`, `video frames at once`: from the first grid frame load to the end of the last one of the first screen, the still frames the grid loaded, the slideshow frames, and the most frame loads open together. A frame is one load of Coil's `VideoFrameDecoder`, with one `MediaMetadataRetriever` and one codec each;
- `full size frame` and `full size strip`: the still frame of each full size page, and the strip's 5 frames under each video;
- `video start` and `video seek`: each `Video.start` and `Video.seek`, the time to the first frame;
- `frame waits`, `frame decodes`, `frame retries`: the `Frame.wait`, `Frame.decode` and `Frame.retry` sections, so a load's time splits into its wait for a permit and its decode, and a retry shows that a frame failed once;
- `frame cache`: the `Frame.hit`, `Frame.miss`, `Frame.store` and `Frame.skip` sections of the run. The frames' disk cache outlives the process, so a cold start with a warm cache shows hits, and a `skip` count above 0 shows frames the cache does not take;
- `video build, stop, detach, release` and `clip start, build, detach, release`: the `Video.*` and `Clip.*` sections of the full size player and of the tiles' loops;
- `grid frame loads after the full size view`: the grid frame loads that start after the full size player's release, where 0 means Back found every frame in the memory cache;
- `main thread stalls`: the app's main thread slices over 50 ms, the longest first.

Last, `logcat <pattern>` counts the lines of the run's logcat for the codec and memory troubles: `reclaim`, `NO_MEMORY`, `CodecException`, `lowmemorykiller|lmkd`, `wrong thread`, `abandoned`, `MetadataRetriever|FrameDecoder` and `ExoPlaybackException`. `scripts/trace_times.py --videos TRACE [PACKAGE]` reads a trace of such a run again.

Name a photo by its size in megapixels only, never by its name or path, and keep the trace in `/tmp`.

A cold start force-stops the app, which would kill a running scan. The script stops instead when a scan is running (WorkManager's job or foreground service in `dumpsys activity services`), so start it when the scan is done:

```bash
android/scripts/measure.sh
android/scripts/measure.sh Screenshots
```

`ADB` overrides the adb command. Under WSL with the Windows adb, run it from a folder Windows can reach, since adb gets its files through a temporary folder under the current directory:

```bash
cd /mnt/c/Users/Public
ADB='cmd.exe /c C:\Users\<you>\AppData\Local\Android\Sdk\platform-tools\adb.exe' <repo>/android/scripts/measure.sh
```

The times grow with the library, so write down `indexed images` with every number.

### Baseline Profile

`app/src/main/baselineProfiles/baseline-prof.txt` lists the code of the cold start, the home, a category opening and its scroll, so ART compiles it ahead of time instead of running it interpreted the first times. It is committed, and every build reads it from `main`: R8 rewrites its names for the minified builds, and the APKs of `release` and `benchmark` carry the result in `assets/dexopt/baseline.prof`, next to the rules the libraries ship. No build generates it, so a build needs no phone.

**On a sideloaded install.** Without Google Play nothing applies the profile at install time. `androidx.profileinstaller` does it from inside the app: about five seconds after the first frame of the first start after an install or update, it writes the profile to where ART looks for it. That changes nothing yet. Android compiles the app with it at its next background dexopt, which needs the phone idle and charging, so usually overnight. Until then the app runs as if it had no profile. A measurement can't wait for that, so force both steps after installing:

```bash
adb shell am broadcast -a androidx.profileinstaller.action.INSTALL_PROFILE io.github.bert0ns.anteater/androidx.profileinstaller.ProfileInstallReceiver
adb shell cmd package compile -f -m speed-profile io.github.bert0ns.anteater
adb shell cmd package dump io.github.bert0ns.anteater | grep 'status='
```

The broadcast answers `result=1` when it wrote the profile and `result=2` when the app had already done so, and the last line must say `status=speed-profile`. Do the same on the build you compare with, since that one has the libraries' rules and would otherwise start from a different state.

**Regenerating.** Do it after a change that moves much code on these paths, such as a new home or a new grid. It holds the screen for a few minutes, and the phone must stay unlocked with its screen on:

```bash
./gradlew :app:assembleNonMinifiedRelease :baselineprofile:assembleNonMinifiedRelease
scripts/generate_profile.sh
```

`ADB` overrides the adb command, and under WSL with the Windows adb the script runs from a folder Windows can reach, as `measure.sh` does. Check the new profile before committing it: it lists class and method names only.

`:baselineprofile` holds the generator, `HomeAndCategoriesGenerator`, an instrumented test that starts the app, opens a plain and a grouped category and scrolls them, then visits Storage (scrolling Photos), Trash and Settings. It never taps anything else. It runs against the plugin's `nonMinifiedRelease` build, which differs from a build for users in three ways, so it can run on a phone that has the real app with a real library:

- Its application id is `io.github.bert0ns.anteater.profile`, so it installs beside the real app and the script uninstalls it at the end.
- Its manifest drops `MANAGE_EXTERNAL_STORAGE`, so it can't reach a real image or the real trash, and a scan stops at once. The script refuses a build that asks for it.
- `app/src/nonMinifiedRelease` adds `ProfileSeed`, which only that build has. It lets the app past its permission screen through the `Permissions` hook, and fills the index with 300 flat-colored images in the package's private storage, with made-up signals. It runs before the collection starts, and the generator filters its classes out, so it stays out of the profile.

Use the script and not the plugin's `generateBaselineProfile`. That task only reaches a phone on the local adb, and it writes to a folder that `release` reads and `benchmark` does not, since the plugin takes a build type named `benchmark` for one of its own.

## Release

Releases are manual: on GitHub, Actions → release → Run workflow, on `main`. Before it, merge to `main` a change that sets `versionName` (`MAJOR.MINOR.PATCH`) and `versionCode` in [`version.properties`](version.properties) and adds `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` and the `it-IT` one (at most 500 characters each, and not empty), where the version code is `MAJOR * 10000 + MINOR * 100 + PATCH`, so 4.2.0 is 40200: F-Droid shows them as the release notes. The workflow refuses a version that is not above the latest release, a version code that does not match the name, or a missing changelog, builds the signed APK without running the tests again (they ran on the PR before it merged), and publishes `anteater-X.Y.Z.apk` and its SHA-256 as the release `vX.Y.Z`. Install it with `adb install -r`, or open it on the phone.

Every release is signed with the same key, so each one installs over the previous one. It lives in the repository secrets `ANDROID_KEYSTORE_BASE64` (the PKCS12 keystore, in base64), `ANDROID_KEYSTORE_PASSWORD` and `ANDROID_KEY_ALIAS`. Keep a copy of the keystore and its password outside GitHub: with a lost key, the next release can only be installed after uninstalling the app, which drops its index. The trash is on shared storage and survives.

A debug build is signed with another key, so it can't be installed over a release, or the other way round, without uninstalling first.

### F-Droid

The release APK builds reproducibly, so the `fdroiddata` recipe can list `Binaries:`, and F-Droid then ships the APK signed with the release key, which installs over a GitHub release. What was checked (#653):

- Two clean `assembleRelease` builds of the same commit, from different folders, give the same unsigned APK byte for byte.
- A rebuild of the `v4.1.0` tag on a developer machine (Ubuntu's OpenJDK 21) passes `apksigcopier compare` against the `anteater-4.1.0.apk` that the release workflow built with Temurin 21. F-Droid's buildserver uses Debian's OpenJDK 21, the same OpenJDK build line as Ubuntu's, so it should match too, but only the first F-Droid build of a release confirms it (#655).

The recipe needs:

- `UpdateCheckMode: Tags ^v`, since the `model-*` tags are not versions of the app, `AutoUpdateMode: Version` and `UpdateCheckData: android/version.properties|versionCode=(\d+)|.|versionName=([0-9.]+)`. The version name pattern stops at the digits, since `checkupdates` does not strip it.
- `subdir: android/app`, `gradle: [yes]`, and `Binaries: https://github.com/Bert0ns/anteater/releases/download/v%v/anteater-%v.apk` with `AllowedAPKSigningKeys` set to the release key's SHA-256.
- No `gradleprops`, since the version comes from `version.properties`.
- No ABI field. `abiFilters` keeps only `arm64-v8a`, so the APK holds only that ABI of ONNX Runtime's native library, and F-Droid reads its `nativecode` from the APK's `lib/` folder.

F-Droid's buildserver (fdroidserver `buildserver/`, Debian trixie) supports the toolchain:

- JDK 21, from `default-jdk-headless`.
- Gradle 9.9.4, from the wrapper, whose `gradle-9.9.4-bin.zip` checksum is in F-Droid's `gradle-transparency-log`.
- AGP 9.5.3, which Gradle downloads from Google's Maven repository like any other plugin.
- The SDK 37.1 platform (`compileSdk`; `targetSdk` stays 37), which is not preinstalled (the image stops at `android-33`). Its SDK folder has the licenses accepted and is writable, so AGP downloads the platform during the build.

## Layout

| Package | Contents | Lab counterpart |
|---|---|---|
| `io.github.bert0ns.anteater.model` | Core types: `MediaRef`, `Category`, `Protection`, `Signal`, `IndexedMedia` | `anteater_lab.model` |
| `io.github.bert0ns.anteater.ranker` | `Ranker`, `Candidate`, thresholds and protection weights | `anteater_lab.ranker` |
| `io.github.bert0ns.anteater.index` | Room tables and `ImageIndex`, with the lab's schema | `anteater_lab.index` |
| `io.github.bert0ns.anteater.metadata` | `ImageMetadata` and `readMetadata` | `anteater_lab.metadata` |
| `io.github.bert0ns.anteater.trash` | `Trash` and `AppTrash`: the only code that deletes files (`docs/design.md` §9) | none: the lab never deletes |
| `io.github.bert0ns.anteater.sources` | `MediaSource`: the deep scan, MediaStore, and both merged | `anteater_lab.sources` |
| `io.github.bert0ns.anteater.diagnostics` | The diagnostic report and the stored crashes (`docs/design.md` §8) | none: Android only |
| `io.github.bert0ns.anteater.ui` | Compose screens | `anteater_lab.labeling` (the lab's only UI) |
| `io.github.bert0ns.anteater.detectors` | `Detector`, `GroupDetector`, `AnalysisContext`, and the detectors ported so far | `anteater_lab.detectors` |
| `io.github.bert0ns.anteater.compress` | `Compressor` for photos, `VideoCompressor` for videos, and `CompressBatch` with its WorkManager job (`docs/design.md` §9) | none: compression is Android only |
| `io.github.bert0ns.anteater.frames` | The frames sampled from a video, and their blur, exposure and face measures | `anteater_lab.frames`, `anteater_lab.frame_measures` |
| `io.github.bert0ns.anteater.hashing`, `.folders` | Content hash (xxHash3), camera and messaging folders | `anteater_lab.hashing`, `anteater_lab.folders` |
| `io.github.bert0ns.anteater.runtime` | `ModelRuntime` and `OnnxRuntime`: on-device models behind one interface | `anteater_lab.runtime` |
| `io.github.bert0ns.anteater.pecore`, `.prompts` | PE-Core-T16 image embeddings, and the zero-shot classes with the prompts' stored embeddings | `anteater_lab.pe_core`, `anteater_lab.prompts` |
| `io.github.bert0ns.anteater.text` | `textCoverage`: PP-OCRv4 text detection, the share of the image covered by text | `anteater_lab.text` |
| `io.github.bert0ns.anteater.imaging` | `loadGrayscale`: Pillow's decoding, luminance and Lanczos thumbnail, step by step | `anteater_lab.imaging` |
| `io.github.bert0ns.anteater.review` | `Review`: pages of candidates, and decisions applied to the trash and the index together | none |
| `io.github.bert0ns.anteater.pipeline` | `Pipeline`, and `IndexWorker` running it with WorkManager | `anteater_lab.pipeline` |
| `io.github.bert0ns.anteater.tracing` | `traceSuspend`: a trace section around code that suspends | none |
| `io.github.bert0ns.anteater.baselineprofile` (`:baselineprofile`) | The generator of the Baseline Profile | none |

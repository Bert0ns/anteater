# Anteater redesign for 6.0

This folder is the design reference for the new interface of the Android app, asked for in [#703] and proposed in [#712]. It holds 128 drawn screens, the code that
draws them, and this page: what changes, why, which documented decisions it replaces, and the order to build it in.

- The images are **drawings, not the app**. Numbers, file names and dates are invented, and the photos are generated ([`SOURCES.md`](SOURCES.md)).
- The text inside the images is Italian. The table of names below translates it.
- `docs/design.md` stays the source of truth. The first step of the plan records this design there.
- Where a drawing and this page disagree, follow this page.

**Contents:** [Names](#names) · [In short](#in-short) · [Page by page](#page-by-page) · [Open Fold](#the-open-fold) · [Decisions replaced](#documented-decisions-this-replaces) ·
[Where every function goes](#where-every-function-of-today-goes) · [Build plan](#build-plan) · [Notes for the code](#notes-for-the-code) · [TalkBack](#talkback) ·
[Sizes and colours](#sizes-and-colours) · [Checks](#what-was-checked) · [Still to test](#still-to-be-tested-on-the-phone) · [Rebuild the images](#rebuild-the-images) · [Gallery](#gallery)

## Names

| In the images | In English | | In the images | In English |
|---|---|---|---|---|
| Pulisci | Clean | | Copie simili, Copie identiche | Similar copies, Exact copies |
| Spazio | **Storage** (new name) | | Raffiche | Bursts |
| Cestino | Trash | | Sfocate | Blurry |
| Opzioni | Settings | | Troppo scure o troppo chiare | Too dark or too bright |
| Cartelle | Folders (the storage map) | | Documenti e appunti | Documents and notes |
| Foto, Video, Audio, File | Photos, Videos, Audio, Files | | Inoltrate, Inoltrati | Forwarded |
| Inizia, Continua | Start, Continue | | Sticker di WhatsApp | WhatsApp stickers |
| Cestina, Tieni | Trash (verb), Keep | | Riprese dello stesso momento | Takes of one moment |
| Salta, Annulla | Skip, Undo or Cancel | | Clip brevi, Audio brevi | Short clips, Short audio |
| Migliore | Best | | File vuoti e temporanei | Empty and temporary files |
| Comprimi | Compress | | APK già installati | Installed APKs |
| Ripristina, Svuota | Restore, Empty | | Organizza Download | Organize Downloads |
| a posto, da scansionare | all done, to scan | | Libera ora | Free now |

## In short

Three questions, three pages. **Clean**: what can I remove? **Storage**: what takes the most space? **Trash**: what is about to go away?

- **Clean is split by type.** Photos, Videos, Audio and Files each have their own total and their own list, from the heaviest category ([03](screens/v6-03-pulisci.webp), [75](screens/v6-75-pulisci-video.webp)).
- **Storage is new.** It lists every file from the largest, and is the one place to compress or trash big files ([18](screens/v6-18-spazio-video.webp), [19](screens/v6-19-spazio-selezione.webp)). It replaces the Compress page and the "Largest" lists.
- **Trash is a destination**, grouped by the day the files were trashed ([29](screens/v6-29-cestino.webp)). Settings opens from a gear.
- **A category ends on a page** that says what was done, undoes all of it, and offers the next one ([14](screens/v6-14-fine-categoria.webp)).
- **The open Fold has its own design**: a foldable list on the left, the review page ready on the right, and one bar at the bottom with the pages and the actions ([34](screens/v6-34-fold-pulisci.webp), [90](screens/v6-90-fold-elenco-ridotto.webp)).
- **Colours come from the icon**: black, cream and one red.

Checking three categories of photos takes 19 taps on the phone and 17 on the open Fold, against 21 today. 15 of them are the page confirmations, which stay.

### Principles that do not change

- The app suggests, the user decides. Nothing is deleted automatically, except what expires in the trash.
- Nothing is preselected for compression.
- Deletion only goes through the trash, with its retention and Undo.
- The age of a file is never a reason to delete it.
- Protection signals only change the order. They never hide a candidate.

## Page by page

### Navigation

Three destinations at the bottom on the phone and on the closed Fold: Clean, Storage, Trash. Settings opens from the gear in the top bar. On the open Fold all four are at the left of [one bar at the bottom](#navigation-on-the-open-fold), with the actions of the page at the right.

### Clean

- Four tabs, always in the same order: Photos, Videos, Audio, Files. Each says how much it can free. The total, the list and Start belong to the open tab. The app reopens on the tab used last.
- Categories go from the heaviest. Empty ones are not shown. A category that exists for two types, such as Similar copies, is in both tabs with its own files.
- A cleanup never moves from one type to another without a tap.
- When a type has nothing left, the tab says "a posto" ([17](screens/v6-17-niente-da-pulire.webp), [78](screens/v6-78-tutto-a-posto.webp)).
- Videos have their own scan. Until it has run, the tab says "da scansionare" and offers to scan or schedule ([77](screens/v6-77-video-da-scansionare.webp)). New videos that wait for a scan are counted under the total ([75](screens/v6-75-pulisci-video.webp)). Tapping that line opens the scan sheet.

### Scan

- The date and the icon belong to the open tab. They are at the top of Clean on the phone, and at the foot of the list on the open Fold: the video scan in Videos, the other scan in the other three. A running scan shows in every tab ([04](screens/v6-04-pulisci-scansione.webp)).
- The icon starts the scan and becomes "stop" while it runs. The date opens the scan sheet ([05](screens/v6-05-scansione-pannello.webp)), which schedules both scans or cancels a scheduled one ([63](screens/v6-63-scansione-programmata.webp)).
- "Scansione giornaliera" (daily scan) opens its own page, with today's two switches for images and videos ([123](screens/v6-123-scansione-giornaliera.webp)). With both off, the night only deletes what expired in the trash.
- After the permission, the first scan starts by itself ([01](screens/v6-01-prima-apertura.webp), [02](screens/v6-02-prima-scansione.webp)). A type whose step has not run shows "…" and not "0 MB".
- The scan line shaped like the tongue of an anteater is used only on the first opening and beside the scan icon while it runs. Everywhere else, the standard Material bar.

### Review pages

- **Grids of single photos** ([09](screens/v6-09-griglia.webp)): a photo marked for the trash is dimmed and has the red bin. A kept photo has a green check in the same corner. No border.
- **Groups of copies** ([06](screens/v6-06-copie-simili.webp), [07](screens/v6-07-copie-simili-video.webp)): every copy has the same size and crop, with its resolution and size. The best one has a green ring and the label "Migliore", the marked ones a red ring. "Tieni tutte" clears the marks of a group.
- The button counts everything on the page, best copies too: "Cestina 31, tieni 15".
- Every tile has an expand icon at the bottom right. A long press still works. The favourite heart is at the top left.
- One sentence explains the marks. It is the first item of the grid on the first page of a category, so it scrolls away. The "i" icon shows it again.
- Audio and files are lists ([53](screens/v6-53-categoria-audio.webp), [54](screens/v6-54-categoria-file.webp)). Confirming a page stops the player. If another audio starts, the snackbar sits above the player ([79](screens/v6-79-audio-annulla-e-ascolto.webp)).
- The confirmation for favourites stays as it is today ([08](screens/v6-08-preferito-conferma.webp)).
- After each page, the snackbar undoes that page. "Libera ora" comes second, and only above 1 GB. The snackbar never covers "Cestina".

### Full size

- A large Keep or Trash switch at the bottom changes the mark ([10](screens/v6-10-schermo-intero.webp)). A line under it says the mark applies when the page is confirmed.
- Details, "never suggest this folder" and "move to trash after sharing" are in the menu ([11](screens/v6-11-schermo-intero-menu.webp)).
- On a copy, "Vedi la migliore" shows the best one with the same zoom and position, and back ([12](screens/v6-12-confronto-copia.webp), [13](screens/v6-13-confronto-migliore.webp)). On the open Fold the two are side by side ([35](screens/v6-35-fold-confronto.webp)). There, Share is in the menu of each photo, so it is clear which one is shared.

### End of a category

- It says how much went to the trash and offers the next category **of the same type** ([14](screens/v6-14-fine-categoria.webp)). Undo covers the whole category, not only the last page.
- At the end of a type, the main button goes back to Clean. The second one goes to the heaviest type that is ready ([15](screens/v6-15-fine-foto.webp)). Videos never scanned are not offered ([126](screens/v6-126-fine-foto-senza-video.webp)). If nothing else is ready there is one button.
- There is nothing to tap in the place where "Cestina" was, so one tap too many does nothing.

### Storage

- Four tabs with the space of each type, a thin bar with the proportions, then every file from the largest ([18](screens/v6-18-spazio-video.webp)).
- While files are selected, only ×, the total, the menu and the actions stay ([19](screens/v6-19-spazio-selezione.webp)). Scroll the grid by the height that was removed, so the tile stays under the finger.
- "Comprimi" shows when at least one selected file can get smaller, and says how many. A photo already compressed counts, if a smaller level exists: "1 per la seconda volta" ([125](screens/v6-125-spazio-ricomprimi.webp)). Otherwise "Tieni" takes its place ([81](screens/v6-81-spazio-niente-da-comprimere.webp)), as for audio and files.
- Audio and Files have one filter menu with the size of each kind ([82](screens/v6-82-spazio-audio-filtro.webp), [124](screens/v6-124-spazio-file-filtro.webp)). An active filter fills the chip and shows its size ([83](screens/v6-83-spazio-audio-filtrato.webp)).
- Files marked as kept stay in the list, with the label "Tenuta".
- Running compressions are one row, which opens the queue. The row exists until "Fatto" (done) ([25](screens/v6-25-spazio-cestinati.webp)).
- "Cartelle" opens the storage map with its list ([28](screens/v6-28-cartelle.webp)).

**Organize Downloads** stays in the Files tab, as in [#679]. It is the first row of the list on the phone ([128](screens/v6-128-spazio-file.webp), [130](screens/v6-130-piccolo-spazio-file.webp), [131](screens/v6-131-piccolo-testo15-spazio-file.webp)) and a button beside the menu on the open Fold ([129](screens/v6-129-fold-spazio-file.webp), [132](screens/v6-132-fold-testo15-spazio-file.webp)):

- First and not last, because the list of Storage is long and a last row would never be seen. On the phone it scrolls away with the files.
- It must not look like a file: its own icon, a chevron, a line under it, no size and no expand icon. No count either, because counting would read the Download folder every time.
- Hidden while files are selected. Shown before the first scan too, because the page reads the folder itself.
- The page is also in Settings. Back returns to the place it was opened from.

### Compress

- Select files in Storage, then compare, then choose. For photos, the level is chosen under the comparison ([23](screens/v6-23-comprimi-foto.webp)). For videos there are three seconds of before and after ([21](screens/v6-21-comprimi-video.webp), [22](screens/v6-22-comprimi-video-fine.webp)).
- Every warning of today stays: slow motion, HDR, videos that cannot be compressed, and what is lost.
- The queue has its own page ([24](screens/v6-24-compressioni.webp)). When the phone may stop a scheduled compression to save battery, the card says so and offers to allow background use ([52](screens/v6-52-compressione-programmata.webp)), as today.

### Trash

- The space still in use and Empty at the top, then one block for each day, with Restore for the whole day ([29](screens/v6-29-cestino.webp)). Empty always asks.
- A day opens to choose single files, with a tab for each type it holds ([30](screens/v6-30-cestino-giorno.webp)). Stickers stay apart from photos ([60](screens/v6-60-cestino-ripristinati.webp)).
- Restoring many files shows a snackbar with Undo and no dialog.

### Settings

Every option of today, in four groups: suggestions, scan and trash, storage, app ([32](screens/v6-32-opzioni.webp), [33](screens/v6-33-opzioni-fine.webp)).

## The open Fold

Drawn at 750 by 832 dp, and 411 by 960 dp closed. These come from the published pixel sizes of the Fold7 at 420 dpi. **The real values must be read on the phone** (step 2).

### List and detail

- **Clean** ([34](screens/v6-34-fold-pulisci.webp), [90](screens/v6-90-fold-elenco-ridotto.webp)): the panel holds the total, the types and the categories. The detail is the real review page. There is no Start and no back arrow. The heaviest category is selected at the start.
- **The panel** is 300 dp open, 72 dp folded, and 320 dp open with large text. The icon, the thumbnails and the rows (60 dp) are in the same place in both states, so the same spot folds and unfolds it. The state is remembered, one value for all pages. It starts under the status bar, and its foot stays in place while the list scrolls.
- **Folded**, the types become one cell with the name and the size, which opens a menu ([114](screens/v6-114-fold-menu-tipo.webp)). The selected thumbnail has the same bar and background as the open row. A long press shows the name.
- **The scan** is at the foot of the panel in Clean: the button in the column of the thumbnails, then the date, which opens the sheet ([34](screens/v6-34-fold-pulisci.webp), [103](screens/v6-103-fold-scansione.webp)). While it runs: the line, the stage, the time left and "stop" ([89](screens/v6-89-fold-scansione-in-corso.webp), [134](screens/v6-134-fold-prima-scansione.webp)).
  Folded, only the button stays, in the same place. While a scan runs it is "stop" inside a ring that fills, with the minutes left ([133](screens/v6-133-fold-scansione-ridotto.webp)). The sheet is then reached from the last row of the type menu ([114](screens/v6-114-fold-menu-tipo.webp)) or with a long press on the button.
- **Rows** say where the user is: "Pagina 2 di 3 · 334 MB", or a check and "205 nel cestino" ([115](screens/v6-115-fold-elenco-in-corso.webp)). A finished row stays in its place and opens its end page, with Undo.
- Marks and page are kept for each category while the user moves around. "Cestina" applies only to the page on screen.
- **Trash** has the days in the panel, and "Svuota il cestino" (empty the trash) at its foot ([37](screens/v6-37-fold-cestino.webp), [119](screens/v6-119-fold-cestino-ridotto.webp)). It always asks, and it is off while files are selected, so it cannot be taken for "Elimina 3". When the trash is empty there is no panel ([127](screens/v6-127-fold-cestino-vuoto.webp)). **Settings** has its entries ([102](screens/v6-102-fold-opzioni.webp), [120](screens/v6-120-fold-opzioni-ridotto.webp)), and each one needs a page, also "Feedback tattile", which on the phone is only a switch.
- **Folders** ([101](screens/v6-101-fold-cartelle.webp)) does not fold, because every icon would be the same. A back arrow takes the place of the panel icon.
- **Storage** has no list and detail, so no panel ([97](screens/v6-97-fold-spazio.webp)). "Cartelle" is at the right of the first line. While files are selected, that line becomes ×, the total and the menu ([36](screens/v6-36-fold-spazio-selezione.webp)). Photos are in four columns of 176 dp, audio in two columns read across ([98](screens/v6-98-fold-spazio-audio.webp)).

### Columns

| | Panel open | Panel folded |
|---|---|---|
| Portrait | 3 of 137 dp ([112](screens/v6-112-fold-sfocate.webp)) | 4 of 158 dp ([91](screens/v6-91-fold-sfocate-ridotto.webp)) |
| Landscape | 3 of 164 dp ([88](screens/v6-88-fold-orizzontale.webp)) | 5 of 142 dp ([93](screens/v6-93-fold-orizzontale-ridotto.webp)) |

Use an adaptive minimum of about 136 dp and one spacing of 4 dp, with no gutter at the crease. Groups: two copies in two columns, otherwise three. With large text the panel is 20 dp wider, so lower the minimum by the same
share or fix three columns while the panel is open.

### Navigation on the open Fold

There is no row at the top. **One bar at the bottom**, 93 dp high with the gesture area, holds everything:

- **At the left the four destinations**, icon over name as on the phone, 75 dp each. Together they are as wide as the open panel. They never move: not when the list folds, not from page to page, not while files are selected.
- **At the right the actions of the page**, also in the same place with the list open or folded:

| Page | Actions |
|---|---|
| Review pages | "Cestina 45, tieni 3" and "Salta" ([112](screens/v6-112-fold-sfocate.webp), [91](screens/v6-91-fold-sfocate-ridotto.webp)) |
| Storage, files selected | "Comprimi 2 di 3" and "Cestina 3" ([36](screens/v6-36-fold-spazio-selezione.webp)) |
| Compress | "Comprimi 3 foto" and "Programma" ([99](screens/v6-99-fold-comprimi-foto.webp), [100](screens/v6-100-fold-comprimi-video.webp)) |
| Trash | "Ripristina 41" ([119](screens/v6-119-fold-cestino-ridotto.webp)), or "Ripristina 3" and "Elimina 3" with files selected ([37](screens/v6-37-fold-cestino.webp)) |
| Storage, Folders, Settings, videos never scanned, nothing to clean, empty trash | None. The right side stays empty ([97](screens/v6-97-fold-spazio.webp), [101](screens/v6-101-fold-cartelle.webp), [102](screens/v6-102-fold-opzioni.webp), [116](screens/v6-116-fold-video-da-scansionare.webp), [105](screens/v6-105-fold-niente-da-pulire.webp), [127](screens/v6-127-fold-cestino-vuoto.webp)) |
| End of a category or of a type | None. Where "Cestina" was there is nothing to tap, and Undo is in the middle of the page ([58](screens/v6-58-fold-fine-categoria.webp), [96](screens/v6-96-fold-fine-foto.webp)) |

- Full size, the comparison and the first opening have no destinations ([94](screens/v6-94-fold-schermo-intero.webp), [35](screens/v6-35-fold-confronto.webp), [104](screens/v6-104-fold-prima-apertura.webp)).
- The player and the snackbar float above the bar, the snackbar on top ([121](screens/v6-121-fold-audio.webp), [122](screens/v6-122-fold-annulla.webp), [136](screens/v6-136-fold-audio-annulla.webp)). They never cover an action.
- **"Cestina" is now near the destinations**, and this is accepted: 82 dp from "Opzioni" and about 160 dp from "Cestino". A wrong tap on a destination loses nothing, because marks and page are kept. A wrong tap on "Cestina" has its Undo.
- With two wide actions the first one is closer to "Opzioni": 18 dp for "Comprimi" ([36](screens/v6-36-fold-spazio-selezione.webp), [99](screens/v6-99-fold-comprimi-foto.webp)), 56 for "Ripristina" ([37](screens/v6-37-fold-cestino.webp)). It is always the harmless one. "Cestina 3" and "Elimina 3" are at the far right.
- After a confirmation or an Undo, ignore taps on the bar and on the photos until the new page is drawn (about 500 ms). A double tap then confirms one page and not two.
- Pages with actions gain about 60 dp of height for the photos. The others stay about the same.
- Not chosen: a row at the top, which is far from the thumbs. Two bars one above the other. A rail beside the panel, which makes two columns of icons and takes 80 dp from the photos.

**With large text** destinations and actions still fit in 750 dp at 1.5 ([87](screens/v6-87-fold-testo15-pulisci.webp), [92](screens/v6-92-fold-testo15-ridotto.webp), [135](screens/v6-135-fold-testo15-selezione.webp)). What gives way, in this order:

1. The icons inside the action buttons, except the red bin of "Cestina", and the fixed widths of the buttons.
2. The height. The destinations become 80 dp wide, as wide together as the panel, and the bar grows upwards by 4 to 6 dp.
3. Above 1.5 (tried, not drawn): the text of an action goes on two lines and the bar grows more. The names of the destinations stop growing at the 1.5 size, or they would touch each other.

Targets never go under 48 dp, and TalkBack always reads the full names.

### Movement of the panel

- The width goes from 300 to 72 dp in about 300 ms, with the emphasized easing ([113](screens/v6-113-fold-transizione.webp)). The names fade out in the first 100 ms, and fade in during the last 100 ms when opening. The panel icon, the thumbnails, the scan button and the whole bar stay still.
- The number of columns changes once, at the start. Photos slide to their new place and their size follows the width. The first visible photo stays in the first row.
- With reduced motion, or if it stutters with 48 photos, use a cross fade of 150 ms.

### Opening and closing in the middle of a page

- The page, the marks, the selection, the open sheet or menu and the audio stay as they are ([106](screens/v6-106-passaggio-chiuso.webp), [107](screens/v6-107-passaggio-aperto.webp), [118](screens/v6-118-passaggio-richiuso.webp)). The first visible photo stays at the top.
- Closing after the user has touched a category, a mark or the scroll shows its review page, with a back arrow. Untouched, it shows the list with Start ([108](screens/v6-108-chiuso-pulisci.webp)). The same goes for a day and for a setting.
- Opening from the list selects the heaviest category. Opening from a review page selects that category.
- A copy at full size goes from "Vedi la migliore" ([12](screens/v6-12-confronto-copia.webp)) to side by side ([35](screens/v6-35-fold-confronto.webp)) and back, with the same zoom and centre.

## Documented decisions this replaces

The first pull request changes `docs/design.md` and says why.

| Where | What no longer holds | Why |
|---|---|---|
| `docs/design.md` §8 | The bar with Clean, Compress and Settings. The rail on the unfolded Fold. The trash as an icon in every top bar | The app now handles videos, audio and files too. Settings is rarely opened, and took a third of the bar. On the unfolded Fold one bar at the bottom holds destinations and actions, near the thumbs, and leaves the width to the photos |
| `docs/design.md` §8 | Categories in a fixed order, and empty ones listed | The heaviest first is where the space is. A row with nothing to do is noise |
| `docs/design.md` §8 | "Largest videos", "Largest files" and "Largest audio" in Clean. The Compress page with its tabs | The same video is in two lists today, with two selections. Both become Storage |
| `docs/design.md` §8 | The button does not count the best copies | "Cestina 31, tieni 15" adds up to what is on screen |
| `docs/design.md` §8 | Organize Downloads as the last row of the Files tab ([#679]) | It stays in the Files tab, now in Storage, as the first row |
| [#321] | The navigation, the storage map inside Settings, the last scan next to "Scan now", the compression level on the Compress page | They follow from the new pages |
| [#321] | A red border and a badge on every marked photo | With 45 red borders on a page nobody looks at the photos. The badge stays, the border goes in single photo grids |
| [#321] | The checkbox and the folder button at full size | The checkbox is the point farthest from the thumb |
| [#321] | The dark theme keeps the baseline palette | The new colours come from the icon |
| [#329] | A1, the stop button in the scan block | The scan is one icon with its date: in the top bar on the phone, at the foot of the list on the open Fold |
| [#329] | A5, the hint about gestures stays for good | The expand icon makes the gesture visible |
| [#329] | A8, the unfolded Fold keeps its layouts | The open Fold gets its own design |
| [#329] | B1 and B2: a kept tile has no check badge, and a marked tile is not dimmed | In a review grid the green check now means "kept" and dimmed means "goes away". In Storage, where nothing is marked, a black check (white in the dark theme) still means "selected" |
| [#387] | The two uses of the Videos page: "Largest videos" and the video categories | The first moves to Storage, the second stays in Clean |
| [#526] | The tabs of the trash at the top of the page | They move inside each day. The Stickers tab stays |

These stay as they are: the favourites confirmation, "Free now" only above 1 GB (§9), page sizes, retention, the ranker and its order inside a category, and all detectors.

## Where every function of today goes

Nothing is lost. Each row must be true before the old entry points are removed in step 12.

| Today | In the new design |
|---|---|
| Scan now (photos, audio, files) | Clean, the icon at the top in Photos, Audio and Files. On the open Fold, at the foot of the list |
| Scan videos | Clean, the same icon in Videos, or the scan sheet |
| Schedule a scan, or cancel it | The scan sheet: tap the date. With the list folded, the type menu or a long press on the scan button |
| Daily scan, with a switch for images and one for videos | The scan sheet and Settings open the same page |
| Stop a scan | The same icon, which becomes "stop", or the scan sheet |
| Categories | Clean, in the tab of their type |
| "N videos not analyzed yet" | Clean, Videos, under the total |
| Largest videos, audio and files | Storage: it is the main list |
| Kinds of file: documents, archives, APK, other | Storage, Files, the filter menu |
| Order of the pages | The sort icon at the top of a category |
| Keep a photo, or a whole group | A tap on the photo, "Tieni tutte" on the group |
| Full size, details, favourite, share | The expand icon or a long press. With two copies side by side, Share is in the menu of each |
| Exclude a folder | The menu at full size, Folders, Settings |
| Move to trash after sharing | The menu at full size |
| Undo, Free now | The snackbar after each page. Undo also at the end of a category |
| Compress photos and videos, levels | Storage: select the files, then Compress |
| What can be compressed, and why not | Storage, the ⋮ menu |
| Compress again a photo already compressed | Storage: select it, then Compress, if a smaller level exists |
| Queue, pause, scheduled compressions | The row in Storage, while there is one |
| Battery warning for a scheduled compression | The queue, and when scheduling |
| Play an audio, speed, filters, order | Storage, Audio. The player is also in the categories |
| Storage map and its list | Storage, Folders |
| Trash: restore, delete, empty, tabs by type | Trash. The tabs are inside the day, stickers apart from photos. On the open Fold, Empty is at the foot of the list |
| Days in the trash | Settings |
| Thresholds, excluded folders, hidden app folders | Settings, suggestions |
| Space freed, Anteater's data | Settings, storage |
| Organize Downloads | Storage, Files. Also in Settings, storage |
| Language, haptic feedback, diagnostic report, about | Settings, app |

## Build plan

The redesign lives in **its own long branch**, `redesign`, made of small issues. Everything ships together as **6.0**.

- Each issue is a pull request **into that branch**. The workflows run on every pull request, whatever its base. A push to the branch alone runs nothing.
- `main` keeps today's interface. Urgent fixes go there and ship as 5.x.
- **Merge `main` into the branch** right after every fix or release on `main`, before starting a large step, and at least once a week if it changed. Merge and do not rebase, because the branch is shared. Do it through a pull request, so the checks run.
- A **database migration** on `main` enters the branch the same day, or both would use the same version number.
- `redesign` has the same rules as `main`: a pull request with all the checks, no force push, no deletion. Repository admins can bypass them.
- "Closes #N" works only for pull requests into `main`, so close each issue by hand after its merge.
- After each step the app in the branch can be used, and every function has a way to reach it.
- Each step with new text adds English and Italian strings, and updates the UI gallery, Fold sizes included.
- At the end the branch enters `main` once, with every check passed.

| | Step | What | Try on the phone | Size |
|---|---|---|---|---|
| 1 | Decisions | Record this design in `docs/design.md` and close the replaced decisions listed above | | small |
| 2 | Measures of the Fold | Real size open and closed, display zoom, position of the crease. Add `androidx.window`, which is not in the version catalog. A test page with the real bar: four destinations at the left, "Cestina" and "Salta" at the right, and the foot of the panel | Do both thumbs reach their half of the bar? How often is "Opzioni" or "Cestino" tapped by mistake for "Cestina", and the other way round? Is the foot of the list too close to the bar? | small |
| 3 | Theme and shared parts | Colours, fonts, corners, tabs with sizes, action bar (also as the right half of the bar of the open Fold), red and green marks | Photos that are already dark, dimmed and with the red mark | medium |
| 4 | Base for the Fold | The foldable list with the detail and its foot, the bar with room for the actions, the adaptive columns, the gallery at 750 by 832, 832 by 750 and 411 by 960. Until step 12 the bar holds today's destinations. It comes before the pages, so each one is built for closed and open | Is the movement smooth with 48 photos? | large |
| 5 | Review pages | Grids, similar copies, audio and files, the hint and "i". Reached from today's categories | Open and close in the middle of a page: do the place and the marks stay? | large |
| 6 | Full size and comparison | Keep or Trash at the bottom, the strip, "Vedi la migliore", two copies side by side when open | How two copies with different crops line up. Try it before writing the page | large |
| 7 | End of a category, and Undo | Undo of a whole category joins the confirmations made, always through the trash | | medium |
| 8 | Storage | The new page, with filters, selection, audio, Folders and Organize Downloads in Files. Until step 12 it is reached from the "Largest" rows of Clean | Scrolling with many videos | large |
| 9 | Compress | Comparison, levels, the queue in Storage, battery warning, second compression. The old Compress destination **stays** until step 12 | A scheduled compression, with the screen off | medium |
| 10 | Trash by day | Days, tabs with stickers, selection, Undo after a restore, which must keep the old date | | medium |
| 11 | Clean by type | Four tabs, the scan at the top and its sheet, waiting videos. When open, list and category together, with the scan at the foot of the list. The destinations are still today's | A real cleanup, closed and open | large |
| 12 | New navigation and Settings | Three destinations when closed, four in the bar when open, Settings in four groups with Organize Downloads here too, the daily scan page with its two switches. Only this step removes the old Compress destination and the "Largest" rows | Every row of [Where every function goes](#where-every-function-of-today-goes) | large |
| 13 | First opening and empty pages | Permission, first scan, nothing to clean, the tongue | A fresh installation | small |
| 14 | Finish and release | TalkBack, text at 1.5 and 2, dark theme, Fold half open. Then the branch enters `main`, with the site images, the release notes and version 6.0 | TalkBack and the whole path, on a phone with many photos | medium |

Steps 6, 7, 8 and 10 can run in parallel after 5. Step 9 comes after 8, and 11 after 7. Step 12 comes after 8, 9, 10 and 11: it removes the old ways in, so it is the most delicate one.
The sizes are estimates.

## Notes for the code

### Undo of a whole category

`ReviewViewModel.undo(decision)` works today only for the last decision, so an older Undo cannot follow a newer page. `Review.undo` brings back `decision.trashed` from the trash and restores the previous states.

- Keep the list of `Decision`s made since the category was opened.
- On the end page, merge them into one: all of `trashed`, `kept`, `failed` and `items`, and for `previous` the oldest state of each path.
- Pass the merged decision to the same `Review.undo`, so files still come back only through the trash.
- Drop the list when the user leaves the end page. Leave out files already restored or deleted for good, as "Free now" does with `stillTrashed`.
- If Android closes the app the list is lost. The way back is then Restore in the trash.

Undo of one page stays as it is. **Undo of a restore** does not exist: `restoreSelected` is one way. It needs a move back to the trash that keeps the old date, or the days would start again.

### Pages

- Page sizes stay as they are in every layout: 48 images, 50 audio or files, 16 videos where tiles move, 15 groups of video copies. Never derive them from the number of columns, or the page and the count on the button would change when the Fold opens.
- In Storage a page of videos holds 16, as "Largest videos" does today.

### Fold

- 750 dp is a Medium width (600 to 839), so do not wait for Expanded. Suggested rule: panel and detail from 700 dp of width and 600 dp of height. Phones in landscape stay out, because they are too low.
- The panel is a plain `Row` with an animated width. `ListDetailPaneScaffold` shows or hides a pane and has no narrow strip.
- `NavigationSuiteScaffold` cannot put the actions of a page beside the destinations. Use it when closed. When open, draw one bar by hand, once, outside the pages: each page only gives its actions. This is what keeps the bar still.
- The bar draws behind the gesture area and adds its inset. The panel, the player and the snackbar end above it.
- Keep the marks, page, selection, open sheet and playback in the `ViewModel`, by file and not by position.
- Save the index of the first visible photo, not an offset in pixels.
- `FoldingFeature` is only needed for the half open posture, which is not drawn.

## TalkBack

One stop for each tile, row or header, unless the table says otherwise. Both languages are proposals, to be tried on the phone.

| Element | Italian | English | Actions |
|---|---|---|---|
| Photo tile | "Sfocata, il soggetto non è a fuoco. 4,1 MB. Segnata per il cestino." A kept one ends with "Tenuta". A favourite adds "Preferita" | "Blurry, the subject is out of focus. 4.1 MB. Marked for the trash." A kept one ends with "Kept". A favourite adds "Favourite" | Keep, or Mark for the trash. Open full size |
| Tile in a group | "Copia migliore, 12 megapixel, 4,1 MB. Tenuta." "Copia 1 di 2, 2 megapixel, 380 kB. Segnata per il cestino." | "Best copy, 12 megapixels, 4.1 MB. Kept." "Copy 1 of 2, 2 megapixels, 380 kB. Marked for the trash." | The same two |
| Tile in Storage | "Video, 6 minuti e 12 secondi, 2,9 GB. Non selezionato." It adds "Compresso", "Tenuto", "Preferito" or "Non leggibile" | "Video, 6 minutes 12 seconds, 2.9 GB. Not selected." It adds "Compressed", "Kept", "Favourite" or "Unreadable" | Select or Deselect. Open full size |
| Group header | "3 foto simili, intestazione. 2 segnate per il cestino." Then a second stop: "Tieni tutte, 3 foto simili, pulsante." | "3 similar photos, heading. 2 marked for the trash." Then a second stop: "Keep all, 3 similar photos, button." | |
| Keep or Trash switch | "Tieni, non selezionato, 1 di 2." "Cestina, selezionato, 2 di 2. Il segno si applica quando confermi la pagina." After a change: "Segnata per il cestino" | "Keep, not selected, 1 of 2." "Trash, selected, 2 of 2. The mark applies when you confirm the page." After a change: "Marked for the trash" | |
| Category row | "Copie simili, 217 foto, 950 MB. Pulsante." | "Similar copies, 217 photos, 950 MB. Button." | |
| Audio or file row | "Registrazione 12, 1 secondo, 0,8 MB, cartella Recordings. Segnato per il cestino." | "Registrazione 12, 1 second, 0.8 MB, Recordings folder. Marked for the trash." | Play. Keep, or Mark for the trash. Open full size |
| Organize Downloads row | "Organizza Download. Pulsante." | "Organize Downloads. Button." | |
| Show the best copy | "Vedi la migliore, interruttore, disattivato." After a tap: "Stai vedendo la migliore" | "Show the best, switch, off." After a tap: "You are seeing the best" | |
| Scan card | "Video. Ultima scansione: oggi, 03:48. È più lenta. Programmata dopo le ore 23:00, durante la ricarica." Then its buttons, which name the kind: "Scansiona i video", "Annulla la scansione dei video programmata" | "Videos. Last scan: today, 03:48. It is slower. Scheduled after 23:00, while charging." Then its buttons, which name the kind: "Scan videos", "Cancel the scheduled video scan" | |
| Folder row | "WhatsApp, 14 GB, 6.204 file, selezionata" | "WhatsApp, 14 GB, 6,204 files, selected" | |
| Type tab in Storage | "Video, 61 GB, scheda, 2 di 4, selezionata" | "Videos, 61 GB, tab, 2 of 4, selected" | |
| Type tab in Clean | "Foto, 2,8 GB da liberare, scheda, 1 di 4, selezionata". Others: "a posto", "da scansionare" | "Photos, 2.8 GB to free, tab, 1 of 4, selected". Others: "all done", "to scan" | |
| "i" icon in a category | "Cosa vogliono dire i segni, pulsante" | "What the marks mean, button". Then the sentence, in a small dialog | |
| Audio or file filter | "Filtro: Messaggi vocali, 1,1 GB, attivo. Pulsante, apre un menu" | "Filter: Voice notes, 1.1 GB, on. Button, opens a menu" | |
| Panel icon, open Fold | "Riduci l'elenco, pulsante" "Espandi l'elenco, pulsante". After a tap: "Elenco ridotto" or "Elenco espanso" | "Fold the list, button" "Unfold the list, button". After a tap: "List folded" or "List unfolded" | |
| Category in the panel, open or folded | "Sfocate, 128 foto, 522 MB, selezionata, 2 di 9." "Pagina 2 di 3, restano 334 MB." "Finita, 117 foto nel cestino." | "Blurry, 128 photos, 522 MB, selected, 2 of 9." "Page 2 of 3, 334 MB left." "Done, 117 photos in the trash." The same when folded, where the name is not on screen | |
| Type cell, panel folded | "Tipo: Foto, 2,8 GB. Pulsante, apre un menu" | "Type: Photos, 2.8 GB. Button, opens a menu" | |
| Scan button, open Fold | "Scansiona foto, audio e file, pulsante". While it runs: "Ferma la scansione, fase 3 di 5, circa 11 minuti, pulsante" | "Scan photos, audio and files, button". While it runs: "Stop the scan, stage 3 of 5, about 11 minutes, button" | Open the scan sheet |
| Date of the scan, open Fold | "Ultima scansione: oggi, 03:12. Pulsante, apre il pannello della scansione" | "Last scan: today, 03:12. Button, opens the scan sheet" | |
| Empty, at the foot of Trash | "Svuota il cestino, 3,7 GB, pulsante". With files selected: "non attivo" | "Empty the trash, 3.7 GB, button". With files selected: "disabled" | |
| Destination in the bar | "Pulisci, scheda, 1 di 4, selezionata" | "Clean, tab, 1 of 4, selected" | |
| Day in the panel of Trash | "18 dicembre, 64 file, 410 MB, 24 giorni rimasti, selezionato" | "18 December, 64 files, 410 MB, 24 days left, selected" | |
| Two copies side by side | "Migliore, 12 megapixel, 4,1 MB, cartella Camera" | "Best, 12 megapixels, 4.1 MB, Camera folder". Then heart, menu and switch. The right half follows in the same order | Share is in each menu |

- **Order in a grid:** back, title with the page, "i", sort, hint (first page only), tiles by row, "Cestina 45, tieni 3", "Salta".
- **Order at full size:** close, position, heart, share, menu, photo, reason and facts, strip, switch.
- **Order on the open Fold:** the panel (icon, total, types, categories, scan or Empty), the detail as on the phone, the player, then the actions, and the destinations last. Panel, detail and bar have a pane title each, so the user can jump between them. Tapping a category moves the focus to the title of the detail.
- Not read, because the text already says it: the bin, the green check, the expand icon, the ring, the storage bar, the bars in the folder list, the stacked thumbnails.
- A double tap on a tile changes its mark, a double tap and hold opens it, as today.
- After "Cestina", the focus goes to the title of the next page or of the end page.
- When a selection starts, announce the total: "1 video selezionato, 2,9 GB", "1 video selected, 2.9 GB".

## Sizes and colours

**Spacing:** 16 dp margins, 4 dp between tiles, 8 dp between cards. **Targets:** at least 48 by 48 dp.

**Corners:** 12 dp for tiles, menus and snackbars, 20 for cards, 28 for sheets and dialogs, 8 for chips and labels. Buttons are pills.

**Text:** Roboto at 12, 14 and 16 sp. Bricolage Grotesque, the font of the site, for titles (22), sheets and large numbers (22, 30 and 50, and 28 for the total in the panel).

**Heights:** 64 dp top bar, 56 dp main buttons, 48 dp small buttons, 60 dp rows of the panel, 55 dp foot of the panel (69 during a scan).

**Bar of the open Fold:** 93 dp high, 24 of them for the gesture area. Destinations 75 dp wide and 60 high (80 wide with large text). "Cestina" is 248 dp wide and "Salta" 96, with 8 dp between them and 16 at the edge.

| Token | Light | Dark | Used for |
|---|---|---|---|
| `bg` | `#fafaf8` | `#121619` | background |
| `card` | `#efefeb` | `#1d2327` | cards, navigation bar, panel |
| `raised` | `#e2e2dc` | `#2f383d` | selected row, tonal button |
| `line` | `#d5d5cf` | `#3a4349` | divider |
| `track` | `#cfcfc8` | `#4a555c` | empty part of a bar |
| `sys` | `#9a9d9d` | `#7a8388` | apps and system in the storage bar |
| `outline` | `#74787b` | `#8a9196` | border of buttons and chips |
| `text` | `#14181b` | `#f4f1ea` | text |
| `muted` | `#54585b` | `#b7b4ab` | secondary text |
| `pri` | `#14181b` | `#f4f1ea` | main action, selected tab |
| `onpri` | `#fafaf8` | `#14181b` | text on it |
| `red` | `#d32f2f` | `#d93a36` | mark for the trash |
| `redtext` | `#b3261e` | `#ff8a85` | red text |
| `redc` | `#fbe0dc` | `#54211f` | delete button |
| `onredc` | `#7a1712` | `#ffdad6` | text on it |
| `keep` | `#0b6b5d` | `#7fd1bf` | mark for kept |
| `keepc` | `#cfe8e1` | `#1e4a42` | keep button, best copy |
| `onkeepc` | `#06382f` | `#cdf1e8` | text on it |
| `snack` | `#2a2f33` | `#e6e3dc` | snackbar |
| `onsnack` | `#f4f1ea` | `#14181b` | text on it |

The values are in [`screens/v6.css`](screens/v6.css). Material roles are chosen in step 3. Over photos: a dimmed photo has 36% of near black on it, and labels are white on 76% of near black.

## Taps

| Task | Today | Phone | Open Fold |
|---|---|---|---|
| Only the photos: similar copies, blurry, screenshots (15 pages) | 21 | 19 | 17 |
| Only the videos: takes, similar copies (2 pages) | 7 | 6 | 4 |
| The four heaviest, photos and videos (17 pages) | 28 | 25 | 21 |
| The same, then empty the trash | 31 | 28 | 24 |
| Trash 2 large videos and compress 2 more | 12 | 8 | |
| Compress 2 videos | 6 | 5 | |
| Keep every copy in a group of three | 2 | 1 | |
| Filter the audio by kind | 1 | 2 | |

Counted from the code of today, starting in Clean on Photos. For the two tasks with compression, Storage is already on Videos. Opening the map (2), emptying the trash (3), starting and stopping a scan (1 each) do not change. The filter costs one
tap more, and that is accepted.

## What was checked

`build.sh` measures these in the rendered pages, on all 128 screens. They hold for the drawings, not for the app.

- **Targets:** 3,455 targets, none under 48 by 48 dp, and no two overlap. The expand target sits inside its tile on purpose.
- **Contrast:** the lowest text is 5.52 (limit 4.5), the lowest border or mark 3.49 (limit 3). Text over photos is computed on a white photo and on a black one. Disabled controls are not counted.
- **Text:** none cut and none overlapping, at normal size and at 1.5.
- **Grids:** the gap between photos is 4 dp everywhere, also across the crease.
- **Numbers:** the totals on different screens agree.
- **Crease:** on [58](screens/v6-58-fold-fine-categoria.webp), [96](screens/v6-96-fold-fine-foto.webp) and [36](screens/v6-36-fold-spazio-selezione.webp) the text of one wide button crosses the middle of the screen. Accepted, because the screen is flat.

## Still to be tested on the phone

- The real size in dp of the Fold, open and closed, and the position of the crease.
- The bar of the open Fold: whether both thumbs reach it, and how often "Cestina" and the destinations are taken one for the other.
- The movement of the panel with 48 photos, and opening and closing in the middle of a page.
- Two copies side by side. Copies with a different crop will not line up.
- Photos that are already dark, dimmed and with the red mark.
- Scrolling Storage with thousands of videos.
- How long "risparmi circa 3,8 GB" takes to compute with many files selected.
- A scheduled compression with the screen off.
- TalkBack, on every page. Text at 2, above all in the bar of the open Fold.
- A phone with few resources, and a fresh installation.

**Not drawn:** the Fold half open, split screen, thresholds on the phone, scan status, Anteater's data, the time picker, the compression queue on the open Fold, file categories on the open Fold (same rows as [121](screens/v6-121-fold-audio.webp)), an audio
that cannot be played at full size.

## Rebuild the images

Needs Python 3.12, a Bash shell and Chromium. It uses the headless shell installed by Playwright, or the browser in `CHROME`. No Python packages.

```sh
./build.sh                 # check the numbers, draw everything, measure it (under a minute)
./render.sh 'v6-(06|34)-'  # draw only some screens
CHROME=/usr/bin/chromium ./build.sh
```

The scripts write `png/`, `screens/*.html` and the reports `*.txt`, which are not committed. The images here are WebP copies of the PNG files, with the same names:

```sh
for f in png/*.png; do ffmpeg -y -v error -i "$f" -c:v libwebp -quality 82 "screens/$(basename "$f" .png).webp"; done
```

| File | What it does |
|---|---|
| `data.py` | the main numbers on screen, and the checks that they agree |
| `parts.py`, `gen.py`, `screens/v6.css` | the phone screens |
| `fold.py` | the open Fold and the closed one |
| `contrast.py` | contrast of the colours |
| `audit.py`, `audit.js` | targets, overlaps, cut text, contrast and gaps, measured in each page |
| `chrome.sh`, `shot.sh`, `render.sh`, `build.sh` | find the browser, draw, run everything |

When a screen changes, change the generator and render it again, so the drawings and the numbers stay in step.

## Gallery

Tap an image to see it whole. Light theme unless the caption says dark. Photos at full size are on black in both themes.

### First opening and scan

<table>
<tr><td valign="top" width="216"><a href="screens/v6-01-prima-apertura.webp"><img src="screens/v6-01-prima-apertura.webp" width="200" alt="First opening: why the permission is needed"></a><br><sub><b>01</b> First opening: why the permission is needed</sub></td>
<td valign="top" width="216"><a href="screens/v6-02-prima-scansione.webp"><img src="screens/v6-02-prima-scansione.webp" width="200" alt="First scan, dark. Categories arrive while it runs, and Start already works"></a><br><sub><b>02</b> First scan, dark. Categories arrive while it runs, and Start already works</sub></td>
<td valign="top" width="216"><a href="screens/v6-04-pulisci-scansione.webp"><img src="screens/v6-04-pulisci-scansione.webp" width="200" alt="A scan running in Clean, dark: stage, count, time left, stop icon"></a><br><sub><b>04</b> A scan running in Clean, dark: stage, count, time left, stop icon</sub></td>
<td valign="top" width="216"><a href="screens/v6-05-scansione-pannello.webp"><img src="screens/v6-05-scansione-pannello.webp" width="200" alt="The scan sheet: photos, audio and files, videos, daily scan"></a><br><sub><b>05</b> The scan sheet: photos, audio and files, videos, daily scan</sub></td>
</tr>
<tr><td valign="top" width="216"><a href="screens/v6-49-scansione-in-corso.webp"><img src="screens/v6-49-scansione-in-corso.webp" width="200" alt="The scan sheet while a scan runs, dark"></a><br><sub><b>49</b> The scan sheet while a scan runs, dark</sub></td>
<td valign="top" width="216"><a href="screens/v6-63-scansione-programmata.webp"><img src="screens/v6-63-scansione-programmata.webp" width="200" alt="The scan sheet with a scheduled scan and its Cancel"></a><br><sub><b>63</b> The scan sheet with a scheduled scan and its Cancel</sub></td>
<td valign="top" width="216"><a href="screens/v6-123-scansione-giornaliera.webp"><img src="screens/v6-123-scansione-giornaliera.webp" width="200" alt="Daily scan page: one switch for images, one for videos"></a><br><sub><b>123</b> Daily scan page: one switch for images, one for videos</sub></td>
</tr>
</table>

### Clean, by type

<table>
<tr><td valign="top" width="216"><a href="screens/v6-03-pulisci.webp"><img src="screens/v6-03-pulisci.webp" width="200" alt="Photos: total, Start, categories from the heaviest"></a><br><sub><b>03</b> Photos: total, Start, categories from the heaviest</sub></td>
<td valign="top" width="216"><a href="screens/v6-75-pulisci-video.webp"><img src="screens/v6-75-pulisci-video.webp" width="200" alt="Videos, with 12 not analyzed yet"></a><br><sub><b>75</b> Videos, with 12 not analyzed yet</sub></td>
<td valign="top" width="216"><a href="screens/v6-80-pulisci-audio.webp"><img src="screens/v6-80-pulisci-audio.webp" width="200" alt="Audio"></a><br><sub><b>80</b> Audio</sub></td>
<td valign="top" width="216"><a href="screens/v6-76-pulisci-file.webp"><img src="screens/v6-76-pulisci-file.webp" width="200" alt="Files, dark"></a><br><sub><b>76</b> Files, dark</sub></td>
</tr>
<tr><td valign="top" width="216"><a href="screens/v6-77-video-da-scansionare.webp"><img src="screens/v6-77-video-da-scansionare.webp" width="200" alt="Videos never scanned: scan now or schedule"></a><br><sub><b>77</b> Videos never scanned: scan now or schedule</sub></td>
<td valign="top" width="216"><a href="screens/v6-16-pulisci-dopo.webp"><img src="screens/v6-16-pulisci-dopo.webp" width="200" alt="After three categories: what is left"></a><br><sub><b>16</b> After three categories: what is left</sub></td>
<td valign="top" width="216"><a href="screens/v6-17-niente-da-pulire.webp"><img src="screens/v6-17-niente-da-pulire.webp" width="200" alt="Nothing left among the photos, dark"></a><br><sub><b>17</b> Nothing left among the photos, dark</sub></td>
<td valign="top" width="216"><a href="screens/v6-78-tutto-a-posto.webp"><img src="screens/v6-78-tutto-a-posto.webp" width="200" alt="Nothing left in any type"></a><br><sub><b>78</b> Nothing left in any type</sub></td>
</tr>
</table>

### Review pages

<table>
<tr><td valign="top" width="216"><a href="screens/v6-09-griglia.webp"><img src="screens/v6-09-griglia.webp" width="200" alt="Blurry, first page, with the hint above the photos"></a><br><sub><b>09</b> Blurry, first page, with the hint above the photos</sub></td>
<td valign="top" width="216"><a href="screens/v6-65-annulla-tra-pagine.webp"><img src="screens/v6-65-annulla-tra-pagine.webp" width="200" alt="Second page: no hint, snackbar with Undo"></a><br><sub><b>65</b> Second page: no hint, snackbar with Undo</sub></td>
<td valign="top" width="216"><a href="screens/v6-06-copie-simili.webp"><img src="screens/v6-06-copie-simili.webp" width="200" alt="Similar copies: same crop, resolution and size on each"></a><br><sub><b>06</b> Similar copies: same crop, resolution and size on each</sub></td>
<td valign="top" width="216"><a href="screens/v6-07-copie-simili-video.webp"><img src="screens/v6-07-copie-simili-video.webp" width="200" alt="Similar copies of videos"></a><br><sub><b>07</b> Similar copies of videos</sub></td>
</tr>
<tr><td valign="top" width="216"><a href="screens/v6-08-preferito-conferma.webp"><img src="screens/v6-08-preferito-conferma.webp" width="200" alt="Confirming when one of the files is a favourite"></a><br><sub><b>08</b> Confirming when one of the files is a favourite</sub></td>
<td valign="top" width="216"><a href="screens/v6-53-categoria-audio.webp"><img src="screens/v6-53-categoria-audio.webp" width="200" alt="Short audio"></a><br><sub><b>53</b> Short audio</sub></td>
<td valign="top" width="216"><a href="screens/v6-64-categoria-audio-ascolto.webp"><img src="screens/v6-64-categoria-audio-ascolto.webp" width="200" alt="Short audio while one plays"></a><br><sub><b>64</b> Short audio while one plays</sub></td>
<td valign="top" width="216"><a href="screens/v6-79-audio-annulla-e-ascolto.webp"><img src="screens/v6-79-audio-annulla-e-ascolto.webp" width="200" alt="The snackbar sits above the player"></a><br><sub><b>79</b> The snackbar sits above the player</sub></td>
</tr>
<tr><td valign="top" width="216"><a href="screens/v6-54-categoria-file.webp"><img src="screens/v6-54-categoria-file.webp" width="200" alt="Exact copies of files, dark"></a><br><sub><b>54</b> Exact copies of files, dark</sub></td>
</tr>
</table>

### Full size and comparison

<table>
<tr><td valign="top" width="216"><a href="screens/v6-10-schermo-intero.webp"><img src="screens/v6-10-schermo-intero.webp" width="200" alt="Full size: Keep or Trash under the thumb"></a><br><sub><b>10</b> Full size: Keep or Trash under the thumb</sub></td>
<td valign="top" width="216"><a href="screens/v6-11-schermo-intero-menu.webp"><img src="screens/v6-11-schermo-intero-menu.webp" width="200" alt="The menu, on a favourite"></a><br><sub><b>11</b> The menu, on a favourite</sub></td>
<td valign="top" width="216"><a href="screens/v6-12-confronto-copia.webp"><img src="screens/v6-12-confronto-copia.webp" width="200" alt="A copy, with the button that shows the best one"></a><br><sub><b>12</b> A copy, with the button that shows the best one</sub></td>
<td valign="top" width="216"><a href="screens/v6-13-confronto-migliore.webp"><img src="screens/v6-13-confronto-migliore.webp" width="200" alt="The best copy, same zoom and position"></a><br><sub><b>13</b> The best copy, same zoom and position</sub></td>
</tr>
<tr><td valign="top" width="216"><a href="screens/v6-55-non-leggibile.webp"><img src="screens/v6-55-non-leggibile.webp" width="200" alt="A video that cannot be opened"></a><br><sub><b>55</b> A video that cannot be opened</sub></td>
</tr>
</table>

### End of a category or of a type

<table>
<tr><td valign="top" width="216"><a href="screens/v6-14-fine-categoria.webp"><img src="screens/v6-14-fine-categoria.webp" width="200" alt="End of a category: Undo for all of it, then the next one"></a><br><sub><b>14</b> End of a category: Undo for all of it, then the next one</sub></td>
<td valign="top" width="216"><a href="screens/v6-15-fine-foto.webp"><img src="screens/v6-15-fine-foto.webp" width="200" alt="End of the photos, dark. The second button goes to the videos"></a><br><sub><b>15</b> End of the photos, dark. The second button goes to the videos</sub></td>
<td valign="top" width="216"><a href="screens/v6-126-fine-foto-senza-video.webp"><img src="screens/v6-126-fine-foto-senza-video.webp" width="200" alt="The same when videos were never scanned: it offers the files"></a><br><sub><b>126</b> The same when videos were never scanned: it offers the files</sub></td>
</tr>
</table>

### Storage

<table>
<tr><td valign="top" width="216"><a href="screens/v6-18-spazio-video.webp"><img src="screens/v6-18-spazio-video.webp" width="200" alt="Videos, largest first, dark"></a><br><sub><b>18</b> Videos, largest first, dark</sub></td>
<td valign="top" width="216"><a href="screens/v6-19-spazio-selezione.webp"><img src="screens/v6-19-spazio-selezione.webp" width="200" alt="Three videos selected: compress 2 of 3, or trash 3, dark"></a><br><sub><b>19</b> Three videos selected: compress 2 of 3, or trash 3, dark</sub></td>
<td valign="top" width="216"><a href="screens/v6-50-spazio-selezione-menu.webp"><img src="screens/v6-50-spazio-selezione-menu.webp" width="200" alt="The menu of a selection, dark"></a><br><sub><b>50</b> The menu of a selection, dark</sub></td>
<td valign="top" width="216"><a href="screens/v6-20-spazio-foto-filtro.webp"><img src="screens/v6-20-spazio-foto-filtro.webp" width="200" alt="Photos, with the filter open"></a><br><sub><b>20</b> Photos, with the filter open</sub></td>
</tr>
<tr><td valign="top" width="216"><a href="screens/v6-51-spazio-fine-pagina.webp"><img src="screens/v6-51-spazio-fine-pagina.webp" width="200" alt="End of a page of photos"></a><br><sub><b>51</b> End of a page of photos</sub></td>
<td valign="top" width="216"><a href="screens/v6-62-spazio-menu.webp"><img src="screens/v6-62-spazio-menu.webp" width="200" alt="The menu beside the filter, dark"></a><br><sub><b>62</b> The menu beside the filter, dark</sub></td>
<td valign="top" width="216"><a href="screens/v6-81-spazio-niente-da-comprimere.webp"><img src="screens/v6-81-spazio-niente-da-comprimere.webp" width="200" alt="Nothing to compress: Keep and Trash"></a><br><sub><b>81</b> Nothing to compress: Keep and Trash</sub></td>
<td valign="top" width="216"><a href="screens/v6-25-spazio-cestinati.webp"><img src="screens/v6-25-spazio-cestinati.webp" width="200" alt="After trashing two videos, with a compression running, dark"></a><br><sub><b>25</b> After trashing two videos, with a compression running, dark</sub></td>
</tr>
<tr><td valign="top" width="216"><a href="screens/v6-125-spazio-ricomprimi.webp"><img src="screens/v6-125-spazio-ricomprimi.webp" width="200" alt="A photo already compressed can be made smaller again"></a><br><sub><b>125</b> A photo already compressed can be made smaller again</sub></td>
<td valign="top" width="216"><a href="screens/v6-26-spazio-audio.webp"><img src="screens/v6-26-spazio-audio.webp" width="200" alt="Audio, with the player"></a><br><sub><b>26</b> Audio, with the player</sub></td>
<td valign="top" width="216"><a href="screens/v6-82-spazio-audio-filtro.webp"><img src="screens/v6-82-spazio-audio-filtro.webp" width="200" alt="Audio, the filter menu with sizes"></a><br><sub><b>82</b> Audio, the filter menu with sizes</sub></td>
<td valign="top" width="216"><a href="screens/v6-83-spazio-audio-filtrato.webp"><img src="screens/v6-83-spazio-audio-filtrato.webp" width="200" alt="Audio, a filter on"></a><br><sub><b>83</b> Audio, a filter on</sub></td>
</tr>
<tr><td valign="top" width="216"><a href="screens/v6-66-spazio-audio-selezione.webp"><img src="screens/v6-66-spazio-audio-selezione.webp" width="200" alt="Audio, three selected"></a><br><sub><b>66</b> Audio, three selected</sub></td>
<td valign="top" width="216"><a href="screens/v6-128-spazio-file.webp"><img src="screens/v6-128-spazio-file.webp" width="200" alt="Files, with Organize Downloads as the first row"></a><br><sub><b>128</b> Files, with Organize Downloads as the first row</sub></td>
<td valign="top" width="216"><a href="screens/v6-124-spazio-file-filtro.webp"><img src="screens/v6-124-spazio-file-filtro.webp" width="200" alt="Files, the filter menu, dark"></a><br><sub><b>124</b> Files, the filter menu, dark</sub></td>
<td valign="top" width="216"><a href="screens/v6-27-spazio-file.webp"><img src="screens/v6-27-spazio-file.webp" width="200" alt="Files, two selected, dark"></a><br><sub><b>27</b> Files, two selected, dark</sub></td>
</tr>
<tr><td valign="top" width="216"><a href="screens/v6-28-cartelle.webp"><img src="screens/v6-28-cartelle.webp" width="200" alt="Folders: the storage map and its list"></a><br><sub><b>28</b> Folders: the storage map and its list</sub></td>
</tr>
</table>

### Compress

<table>
<tr><td valign="top" width="216"><a href="screens/v6-23-comprimi-foto.webp"><img src="screens/v6-23-comprimi-foto.webp" width="200" alt="Photos: comparison, then the level, then what you lose"></a><br><sub><b>23</b> Photos: comparison, then the level, then what you lose</sub></td>
<td valign="top" width="216"><a href="screens/v6-21-comprimi-video.webp"><img src="screens/v6-21-comprimi-video.webp" width="200" alt="Videos: three seconds of before and after"></a><br><sub><b>21</b> Videos: three seconds of before and after</sub></td>
<td valign="top" width="216"><a href="screens/v6-22-comprimi-video-fine.webp"><img src="screens/v6-22-comprimi-video-fine.webp" width="200" alt="Videos, end of the page"></a><br><sub><b>22</b> Videos, end of the page</sub></td>
<td valign="top" width="216"><a href="screens/v6-24-compressioni.webp"><img src="screens/v6-24-compressioni.webp" width="200" alt="The queue: running, paused, waiting and done"></a><br><sub><b>24</b> The queue: running, paused, waiting and done</sub></td>
</tr>
<tr><td valign="top" width="216"><a href="screens/v6-52-compressione-programmata.webp"><img src="screens/v6-52-compressione-programmata.webp" width="200" alt="A scheduled compression, with the battery warning"></a><br><sub><b>52</b> A scheduled compression, with the battery warning</sub></td>
</tr>
</table>

### Trash

<table>
<tr><td valign="top" width="216"><a href="screens/v6-29-cestino.webp"><img src="screens/v6-29-cestino.webp" width="200" alt="Trash by day, with Restore on each day"></a><br><sub><b>29</b> Trash by day, with Restore on each day</sub></td>
<td valign="top" width="216"><a href="screens/v6-30-cestino-giorno.webp"><img src="screens/v6-30-cestino-giorno.webp" width="200" alt="One day open, three files selected, dark"></a><br><sub><b>30</b> One day open, three files selected, dark</sub></td>
<td valign="top" width="216"><a href="screens/v6-60-cestino-ripristinati.webp"><img src="screens/v6-60-cestino-ripristinati.webp" width="200" alt="A day with stickers, after a restore, with Undo"></a><br><sub><b>60</b> A day with stickers, after a restore, with Undo</sub></td>
<td valign="top" width="216"><a href="screens/v6-31-cestino-vuoto.webp"><img src="screens/v6-31-cestino-vuoto.webp" width="200" alt="Empty trash"></a><br><sub><b>31</b> Empty trash</sub></td>
</tr>
</table>

### Settings

<table>
<tr><td valign="top" width="216"><a href="screens/v6-32-opzioni.webp"><img src="screens/v6-32-opzioni.webp" width="200" alt="Settings, dark"></a><br><sub><b>32</b> Settings, dark</sub></td>
<td valign="top" width="216"><a href="screens/v6-33-opzioni-fine.webp"><img src="screens/v6-33-opzioni-fine.webp" width="200" alt="Settings, end of the page, dark"></a><br><sub><b>33</b> Settings, end of the page, dark</sub></td>
</tr>
</table>

### Open Fold: Clean

<table>
<tr><td valign="top" width="286"><a href="screens/v6-34-fold-pulisci.webp"><img src="screens/v6-34-fold-pulisci.webp" width="270" alt="List open, Similar copies on the right"></a><br><sub><b>34</b> List open, Similar copies on the right</sub></td>
<td valign="top" width="286"><a href="screens/v6-90-fold-elenco-ridotto.webp"><img src="screens/v6-90-fold-elenco-ridotto.webp" width="270" alt="List folded, same page"></a><br><sub><b>90</b> List folded, same page</sub></td>
<td valign="top" width="286"><a href="screens/v6-112-fold-sfocate.webp"><img src="screens/v6-112-fold-sfocate.webp" width="270" alt="Blurry, list open: 3 columns"></a><br><sub><b>112</b> Blurry, list open: 3 columns</sub></td>
</tr>
<tr><td valign="top" width="286"><a href="screens/v6-91-fold-sfocate-ridotto.webp"><img src="screens/v6-91-fold-sfocate-ridotto.webp" width="270" alt="Blurry, list folded: 4 columns"></a><br><sub><b>91</b> Blurry, list folded: 4 columns</sub></td>
<td valign="top" width="286"><a href="screens/v6-113-fold-transizione.webp"><img src="screens/v6-113-fold-transizione.webp" width="270" alt="Halfway through the movement"></a><br><sub><b>113</b> Halfway through the movement</sub></td>
<td valign="top" width="286"><a href="screens/v6-114-fold-menu-tipo.webp"><img src="screens/v6-114-fold-menu-tipo.webp" width="270" alt="List folded: choosing the type, with the scan as last row"></a><br><sub><b>114</b> List folded: choosing the type, with the scan as last row</sub></td>
</tr>
<tr><td valign="top" width="286"><a href="screens/v6-115-fold-elenco-in-corso.webp"><img src="screens/v6-115-fold-elenco-in-corso.webp" width="270" alt="One category done, one started, one open"></a><br><sub><b>115</b> One category done, one started, one open</sub></td>
<td valign="top" width="286"><a href="screens/v6-122-fold-annulla.webp"><img src="screens/v6-122-fold-annulla.webp" width="270" alt="After a page: Undo above the bar"></a><br><sub><b>122</b> After a page: Undo above the bar</sub></td>
<td valign="top" width="286"><a href="screens/v6-58-fold-fine-categoria.webp"><img src="screens/v6-58-fold-fine-categoria.webp" width="270" alt="End of a category"></a><br><sub><b>58</b> End of a category</sub></td>
</tr>
<tr><td valign="top" width="286"><a href="screens/v6-96-fold-fine-foto.webp"><img src="screens/v6-96-fold-fine-foto.webp" width="270" alt="End of the photos, dark"></a><br><sub><b>96</b> End of the photos, dark</sub></td>
<td valign="top" width="286"><a href="screens/v6-86-fold-pulisci-video.webp"><img src="screens/v6-86-fold-pulisci-video.webp" width="270" alt="Videos, dark"></a><br><sub><b>86</b> Videos, dark</sub></td>
<td valign="top" width="286"><a href="screens/v6-116-fold-video-da-scansionare.webp"><img src="screens/v6-116-fold-video-da-scansionare.webp" width="270" alt="Videos never scanned"></a><br><sub><b>116</b> Videos never scanned</sub></td>
</tr>
<tr><td valign="top" width="286"><a href="screens/v6-121-fold-audio.webp"><img src="screens/v6-121-fold-audio.webp" width="270" alt="Audio, with the player above the bar"></a><br><sub><b>121</b> Audio, with the player above the bar</sub></td>
<td valign="top" width="286"><a href="screens/v6-136-fold-audio-annulla.webp"><img src="screens/v6-136-fold-audio-annulla.webp" width="270" alt="Undo and player, one above the other"></a><br><sub><b>136</b> Undo and player, one above the other</sub></td>
<td valign="top" width="286"><a href="screens/v6-105-fold-niente-da-pulire.webp"><img src="screens/v6-105-fold-niente-da-pulire.webp" width="270" alt="Nothing left among the photos"></a><br><sub><b>105</b> Nothing left among the photos</sub></td>
</tr>
<tr><td valign="top" width="286"><a href="screens/v6-89-fold-scansione-in-corso.webp"><img src="screens/v6-89-fold-scansione-in-corso.webp" width="270" alt="A scan running, at the foot of the list, dark"></a><br><sub><b>89</b> A scan running, at the foot of the list, dark</sub></td>
<td valign="top" width="286"><a href="screens/v6-133-fold-scansione-ridotto.webp"><img src="screens/v6-133-fold-scansione-ridotto.webp" width="270" alt="The same with the list folded: ring and minutes"></a><br><sub><b>133</b> The same with the list folded: ring and minutes</sub></td>
<td valign="top" width="286"><a href="screens/v6-134-fold-prima-scansione.webp"><img src="screens/v6-134-fold-prima-scansione.webp" width="270" alt="First scan: categories arrive while it runs"></a><br><sub><b>134</b> First scan: categories arrive while it runs</sub></td>
</tr>
<tr><td valign="top" width="286"><a href="screens/v6-103-fold-scansione.webp"><img src="screens/v6-103-fold-scansione.webp" width="270" alt="The scan sheet"></a><br><sub><b>103</b> The scan sheet</sub></td>
<td valign="top" width="286"><a href="screens/v6-104-fold-prima-apertura.webp"><img src="screens/v6-104-fold-prima-apertura.webp" width="270" alt="First opening"></a><br><sub><b>104</b> First opening</sub></td>
</tr>
</table>

### Open Fold: full size and comparison

<table>
<tr><td valign="top" width="286"><a href="screens/v6-94-fold-schermo-intero.webp"><img src="screens/v6-94-fold-schermo-intero.webp" width="270" alt="Full size"></a><br><sub><b>94</b> Full size</sub></td>
<td valign="top" width="286"><a href="screens/v6-35-fold-confronto.webp"><img src="screens/v6-35-fold-confronto.webp" width="270" alt="A copy beside the best one, same zoom"></a><br><sub><b>35</b> A copy beside the best one, same zoom</sub></td>
</tr>
</table>

### Open Fold: Storage and Compress

<table>
<tr><td valign="top" width="286"><a href="screens/v6-97-fold-spazio.webp"><img src="screens/v6-97-fold-spazio.webp" width="270" alt="Photos, 4 columns"></a><br><sub><b>97</b> Photos, 4 columns</sub></td>
<td valign="top" width="286"><a href="screens/v6-36-fold-spazio-selezione.webp"><img src="screens/v6-36-fold-spazio-selezione.webp" width="270" alt="Three videos selected: both actions in the bar, dark"></a><br><sub><b>36</b> Three videos selected: both actions in the bar, dark</sub></td>
<td valign="top" width="286"><a href="screens/v6-98-fold-spazio-audio.webp"><img src="screens/v6-98-fold-spazio-audio.webp" width="270" alt="Audio, two columns"></a><br><sub><b>98</b> Audio, two columns</sub></td>
</tr>
<tr><td valign="top" width="286"><a href="screens/v6-129-fold-spazio-file.webp"><img src="screens/v6-129-fold-spazio-file.webp" width="270" alt="Files, with Organize Downloads beside the menu"></a><br><sub><b>129</b> Files, with Organize Downloads beside the menu</sub></td>
<td valign="top" width="286"><a href="screens/v6-99-fold-comprimi-foto.webp"><img src="screens/v6-99-fold-comprimi-foto.webp" width="270" alt="Compress photos: before and after"></a><br><sub><b>99</b> Compress photos: before and after</sub></td>
<td valign="top" width="286"><a href="screens/v6-100-fold-comprimi-video.webp"><img src="screens/v6-100-fold-comprimi-video.webp" width="270" alt="Compress videos, dark"></a><br><sub><b>100</b> Compress videos, dark</sub></td>
</tr>
<tr><td valign="top" width="286"><a href="screens/v6-101-fold-cartelle.webp"><img src="screens/v6-101-fold-cartelle.webp" width="270" alt="Folders"></a><br><sub><b>101</b> Folders</sub></td>
</tr>
</table>

### Open Fold: Trash and Settings

<table>
<tr><td valign="top" width="286"><a href="screens/v6-37-fold-cestino.webp"><img src="screens/v6-37-fold-cestino.webp" width="270" alt="Trash, three files selected. Empty is at the foot of the list, off for now, dark"></a><br><sub><b>37</b> Trash, three files selected. Empty is at the foot of the list, off for now, dark</sub></td>
<td valign="top" width="286"><a href="screens/v6-119-fold-cestino-ridotto.webp"><img src="screens/v6-119-fold-cestino-ridotto.webp" width="270" alt="Trash, list folded"></a><br><sub><b>119</b> Trash, list folded</sub></td>
<td valign="top" width="286"><a href="screens/v6-127-fold-cestino-vuoto.webp"><img src="screens/v6-127-fold-cestino-vuoto.webp" width="270" alt="Empty trash"></a><br><sub><b>127</b> Empty trash</sub></td>
</tr>
<tr><td valign="top" width="286"><a href="screens/v6-102-fold-opzioni.webp"><img src="screens/v6-102-fold-opzioni.webp" width="270" alt="Settings, dark"></a><br><sub><b>102</b> Settings, dark</sub></td>
<td valign="top" width="286"><a href="screens/v6-120-fold-opzioni-ridotto.webp"><img src="screens/v6-120-fold-opzioni-ridotto.webp" width="270" alt="Settings, list folded"></a><br><sub><b>120</b> Settings, list folded</sub></td>
</tr>
</table>

### Open Fold: landscape and large text

<table>
<tr><td valign="top" width="286"><a href="screens/v6-88-fold-orizzontale.webp"><img src="screens/v6-88-fold-orizzontale.webp" width="270" alt="Landscape, list open: 3 columns"></a><br><sub><b>88</b> Landscape, list open: 3 columns</sub></td>
<td valign="top" width="286"><a href="screens/v6-93-fold-orizzontale-ridotto.webp"><img src="screens/v6-93-fold-orizzontale-ridotto.webp" width="270" alt="Landscape, list folded: 5 columns"></a><br><sub><b>93</b> Landscape, list folded: 5 columns</sub></td>
<td valign="top" width="286"><a href="screens/v6-95-fold-orizzontale-confronto.webp"><img src="screens/v6-95-fold-orizzontale-confronto.webp" width="270" alt="Landscape, two copies side by side"></a><br><sub><b>95</b> Landscape, two copies side by side</sub></td>
</tr>
<tr><td valign="top" width="286"><a href="screens/v6-87-fold-testo15-pulisci.webp"><img src="screens/v6-87-fold-testo15-pulisci.webp" width="270" alt="Text at 1.5, list open"></a><br><sub><b>87</b> Text at 1.5, list open</sub></td>
<td valign="top" width="286"><a href="screens/v6-92-fold-testo15-ridotto.webp"><img src="screens/v6-92-fold-testo15-ridotto.webp" width="270" alt="Text at 1.5, list folded, dark"></a><br><sub><b>92</b> Text at 1.5, list folded, dark</sub></td>
<td valign="top" width="286"><a href="screens/v6-135-fold-testo15-selezione.webp"><img src="screens/v6-135-fold-testo15-selezione.webp" width="270" alt="Text at 1.5, a selection: destinations and two actions"></a><br><sub><b>135</b> Text at 1.5, a selection: destinations and two actions</sub></td>
</tr>
<tr><td valign="top" width="286"><a href="screens/v6-132-fold-testo15-spazio-file.webp"><img src="screens/v6-132-fold-testo15-spazio-file.webp" width="270" alt="Text at 1.5, Files, dark"></a><br><sub><b>132</b> Text at 1.5, Files, dark</sub></td>
</tr>
</table>

### Opening and closing in the middle of a page

<table>
<tr><td valign="top" width="216"><a href="screens/v6-106-passaggio-chiuso.webp"><img src="screens/v6-106-passaggio-chiuso.webp" width="200" alt="Closed, in the middle of a page"></a><br><sub><b>106</b> Closed, in the middle of a page</sub></td>
<td valign="top" width="216"><a href="screens/v6-107-passaggio-aperto.webp"><img src="screens/v6-107-passaggio-aperto.webp" width="200" alt="Opened: same rows. One more photo is kept here"></a><br><sub><b>107</b> Opened: same rows. One more photo is kept here</sub></td>
<td valign="top" width="216"><a href="screens/v6-118-passaggio-richiuso.webp"><img src="screens/v6-118-passaggio-richiuso.webp" width="200" alt="Closed again: the choice is still there"></a><br><sub><b>118</b> Closed again: the choice is still there</sub></td>
</tr>
</table>

### Closed Fold

<table>
<tr><td valign="top" width="216"><a href="screens/v6-108-chiuso-pulisci.webp"><img src="screens/v6-108-chiuso-pulisci.webp" width="200" alt="Clean"></a><br><sub><b>108</b> Clean</sub></td>
<td valign="top" width="216"><a href="screens/v6-109-chiuso-copie.webp"><img src="screens/v6-109-chiuso-copie.webp" width="200" alt="Similar copies"></a><br><sub><b>109</b> Similar copies</sub></td>
<td valign="top" width="216"><a href="screens/v6-110-chiuso-schermo-intero.webp"><img src="screens/v6-110-chiuso-schermo-intero.webp" width="200" alt="Full size"></a><br><sub><b>110</b> Full size</sub></td>
<td valign="top" width="216"><a href="screens/v6-111-chiuso-spazio.webp"><img src="screens/v6-111-chiuso-spazio.webp" width="200" alt="Storage, dark"></a><br><sub><b>111</b> Storage, dark</sub></td>
</tr>
</table>

### Phone in landscape

<details>
<summary>2 images</summary>

<table>
<tr><td valign="top" width="416"><a href="screens/v6-56-orizzontale-griglia.webp"><img src="screens/v6-56-orizzontale-griglia.webp" width="400" alt="A grid"></a><br><sub><b>56</b> A grid</sub></td>
<td valign="top" width="416"><a href="screens/v6-57-orizzontale-schermo-intero.webp"><img src="screens/v6-57-orizzontale-schermo-intero.webp" width="400" alt="Full size"></a><br><sub><b>57</b> Full size</sub></td>
</tr>
</table>

</details>

### Small phone, 360 by 640 dp

<details>
<summary>8 images</summary>

<table>
<tr><td valign="top" width="196"><a href="screens/v6-38-piccolo-pulisci.webp"><img src="screens/v6-38-piccolo-pulisci.webp" width="180" alt="Clean"></a><br><sub><b>38</b> Clean</sub></td>
<td valign="top" width="196"><a href="screens/v6-39-piccolo-copie.webp"><img src="screens/v6-39-piccolo-copie.webp" width="180" alt="Similar copies"></a><br><sub><b>39</b> Similar copies</sub></td>
<td valign="top" width="196"><a href="screens/v6-40-piccolo-griglia.webp"><img src="screens/v6-40-piccolo-griglia.webp" width="180" alt="A grid"></a><br><sub><b>40</b> A grid</sub></td>
<td valign="top" width="196"><a href="screens/v6-41-piccolo-spazio.webp"><img src="screens/v6-41-piccolo-spazio.webp" width="180" alt="Storage, with a selection, dark"></a><br><sub><b>41</b> Storage, with a selection, dark</sub></td>
</tr>
<tr><td valign="top" width="196"><a href="screens/v6-61-piccolo-fine-categoria.webp"><img src="screens/v6-61-piccolo-fine-categoria.webp" width="180" alt="End of a category"></a><br><sub><b>61</b> End of a category</sub></td>
<td valign="top" width="196"><a href="screens/v6-67-piccolo-file-selezione.webp"><img src="screens/v6-67-piccolo-file-selezione.webp" width="180" alt="Files selected, dark"></a><br><sub><b>67</b> Files selected, dark</sub></td>
<td valign="top" width="196"><a href="screens/v6-69-piccolo-scansione.webp"><img src="screens/v6-69-piccolo-scansione.webp" width="180" alt="The scan sheet"></a><br><sub><b>69</b> The scan sheet</sub></td>
<td valign="top" width="196"><a href="screens/v6-130-piccolo-spazio-file.webp"><img src="screens/v6-130-piccolo-spazio-file.webp" width="180" alt="Files, with Organize Downloads"></a><br><sub><b>130</b> Files, with Organize Downloads</sub></td>
</tr>
</table>

</details>

### Text at 1.5

<details>
<summary>4 images</summary>

<table>
<tr><td valign="top" width="216"><a href="screens/v6-42-testo15-pulisci.webp"><img src="screens/v6-42-testo15-pulisci.webp" width="200" alt="Clean"></a><br><sub><b>42</b> Clean</sub></td>
<td valign="top" width="216"><a href="screens/v6-43-testo15-copie.webp"><img src="screens/v6-43-testo15-copie.webp" width="200" alt="Similar copies"></a><br><sub><b>43</b> Similar copies</sub></td>
<td valign="top" width="216"><a href="screens/v6-44-testo15-griglia.webp"><img src="screens/v6-44-testo15-griglia.webp" width="200" alt="A grid"></a><br><sub><b>44</b> A grid</sub></td>
<td valign="top" width="216"><a href="screens/v6-45-testo15-spazio.webp"><img src="screens/v6-45-testo15-spazio.webp" width="200" alt="Storage, with a selection, dark"></a><br><sub><b>45</b> Storage, with a selection, dark</sub></td>
</tr>
</table>

</details>

### Small phone and text at 1.5

<details>
<summary>6 images</summary>

<table>
<tr><td valign="top" width="196"><a href="screens/v6-48-piccolo-testo15-pulisci.webp"><img src="screens/v6-48-piccolo-testo15-pulisci.webp" width="180" alt="Clean"></a><br><sub><b>48</b> Clean</sub></td>
<td valign="top" width="196"><a href="screens/v6-47-piccolo-testo15-copie.webp"><img src="screens/v6-47-piccolo-testo15-copie.webp" width="180" alt="Similar copies"></a><br><sub><b>47</b> Similar copies</sub></td>
<td valign="top" width="196"><a href="screens/v6-59-piccolo-testo15-spazio.webp"><img src="screens/v6-59-piccolo-testo15-spazio.webp" width="180" alt="Storage, dark"></a><br><sub><b>59</b> Storage, dark</sub></td>
<td valign="top" width="196"><a href="screens/v6-68-piccolo-testo15-audio-selezione.webp"><img src="screens/v6-68-piccolo-testo15-audio-selezione.webp" width="180" alt="Audio selected"></a><br><sub><b>68</b> Audio selected</sub></td>
</tr>
<tr><td valign="top" width="196"><a href="screens/v6-85-testo15-audio-filtrato.webp"><img src="screens/v6-85-testo15-audio-filtrato.webp" width="180" alt="Audio with a filter, dark"></a><br><sub><b>85</b> Audio with a filter, dark</sub></td>
<td valign="top" width="196"><a href="screens/v6-131-piccolo-testo15-spazio-file.webp"><img src="screens/v6-131-piccolo-testo15-spazio-file.webp" width="180" alt="Files, with Organize Downloads, dark"></a><br><sub><b>131</b> Files, with Organize Downloads, dark</sub></td>
</tr>
</table>

</details>

[#321]: https://github.com/Bert0ns/anteater/issues/321
[#329]: https://github.com/Bert0ns/anteater/issues/329
[#387]: https://github.com/Bert0ns/anteater/issues/387
[#526]: https://github.com/Bert0ns/anteater/issues/526
[#679]: https://github.com/Bert0ns/anteater/issues/679
[#703]: https://github.com/Bert0ns/anteater/issues/703
[#712]: https://github.com/Bert0ns/anteater/issues/712

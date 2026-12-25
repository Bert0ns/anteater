# Sources and licenses

Everything in this folder that was not written for it, and what the folder holds:

| Files | What they are |
|---|---|
| `README.md`, `SOURCES.md`, `.gitignore` | text written for this folder |
| `*.py`, `*.sh`, `audit.js`, `screens/v6.css` | the generator, written for this folder. The icon shapes inside `parts.py`, `gen.py` and `fold.py` are described below |
| `img/` | 16 generated photos and the app icon |
| `screens/fonts/` | two fonts with their licenses |
| `screens/*.webp` | WebP copies of the PNG files that the generator draws, with the same names. They contain the photos, fonts and icons listed here, and nothing else |

## Photos

**None of the photos is personal, and none shows a real person.** Each of the 16 files was looked at. They show cats, food, landscapes, streets, objects, a whiteboard, notes, a receipt and a cartoon sticker.

The files in `img/*.webp` are byte for byte the ones in `site/src/assets/samples/` of this repository. `provenance.json` in that folder says they are AI-generated sample images for the demos of the website ([#486](https://github.com/Bert0ns/anteater/issues/486)),
and gives the tool, the date and the prompt of each one. That file is the only source of the claim.

| File | Shows |
|---|---|
| `doc-handwritten-notes.webp` | a notebook with formulas |
| `doc-receipt-cafe.webp` | a receipt from an invented cafe |
| `doc-whiteboard-diagram.webp` | a diagram on a whiteboard |
| `food-espresso-pastry.webp` | a coffee and a croissant |
| `food-pasta-lunch.webp` | a plate of pasta |
| `forwarded-greeting-flowers.webp` | sunflowers and a cup |
| `forwarded-meme-cat.webp` | a cat at a table, with "?!" |
| `landscape-coast-hills.webp` | a path on the coast |
| `landscape-sunset-park.webp` | a park at sunset |
| `objects-books-plant.webp` | books and a plant |
| `objects-desk-flatlay.webp` | a desk from above |
| `pet-cat-window.webp` | a cat at a window |
| `scene-fountain-pigeons.webp` | a fountain with pigeons |
| `sticker-cartoon.webp` | a cartoon cat |
| `street-cobblestone-alley.webp` | an alley |
| `street-crosswalk-rain.webp` | a wet crossing |

**License:** `provenance.json` names none. The files are already published in this repository, which is under GPL v3. The copyright status of AI-generated images varies by country and **was not established**.

The blurred, dark and cropped versions are made by CSS from the same files. The screenshots of chats are shapes drawn by code (`chat()` in `parts.py`), with no names and no text.

## App icon

`img/icon.png` is the same file as `site/public/icon-192.png`, the project's own icon.

## Fonts

In `screens/fonts/`:

| File | Font | License | Source |
|---|---|---|---|
| `Bricolage.woff2` | Bricolage Grotesque, variable, latin | SIL Open Font License 1.1, `LICENSE-Bricolage.txt` | npm `@fontsource-variable/bricolage-grotesque` 5.3.2, unchanged |
| `roboto-latin-*.woff2`, `roboto-math-*.woff2`, weights 400, 500 and 700 | Roboto | SIL Open Font License 1.1, `LICENSE-Roboto.txt` | npm `@fontsource/roboto` 5.3.1, unchanged |

The license texts are the `LICENSE` files of the two packages. They must stay beside the fonts.

The packages come from `registry.npmjs.org`. The sha256 of each `.tgz`:

- `@fontsource/roboto` 5.3.1: `d46077283a3cb59a489a1693d073c872b9a2dfb67ae4b0d8c996ab225d3677dd`
- `@fontsource-variable/bricolage-grotesque` 5.3.2: `fb4cf592e32dabc927cd1bd872d0e45081cb9b87e50d6f79fad5072de2cda74d`

## Icons

SVG paths inside `parts.py`, `gen.py` and `fold.py`.

- Most are Google's Material Icons, Apache License 2.0, recognised by their shape. They **were not compared one by one** with the official files. `move`, used for Organize Downloads, has the shape of `drive_file_move`, and `empty`, used for Empty the trash, the shape of `delete_forever`.
- The Android robot and the document match `ic_file_apk.xml` and `ic_file_document.xml` in `android/`.
- `broom`, `compress`, `stop` and `panel` were drawn for these mockups. So were the tongue and the badges, which are plain CSS shapes.

## Data

File names, folders, dates, sizes and counts are invented. "WhatsApp", "Samsung Gallery" and other product names appear only as text, because the app names those folders and features.

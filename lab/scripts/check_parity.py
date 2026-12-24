"""Checks that lab/ and android/ agree on detector ids, versions, media types and thresholds.

Run it from anywhere: python3 lab/scripts/check_parity.py

It reads the sources with regular expressions, so it needs no dependencies. Per detector (matched
by id) it compares the version, the media types it accepts (images only when it declares none, and
it fails on a declaration it cannot read) and every numeric constant with an UPPER_CASE name and
every list of extensions or folder names; for the ranker, the thresholds, the video and audio
thresholds, the sensitivity presets' tables, the protection weights and its constants. Everything
must exist on both sides, except what LAB_ONLY (detectors not ported yet), ANDROID_ONLY (detectors
the lab cannot run) and ONE_SIDED (implementation details) list.
It also compares the ids of the detectors a sticker skips, SKIPPED_ON_STICKERS in each pipeline,
the constants of the frames sampled from a video (frames.py and frames/Frames.kt), those of the
walk, HEAD_RULES_VERSION among them, and its brand lists (sources.py and
sources/MediaSource.kt), the extension table of the file kinds and the audio extensions with its
FILE_KINDS_VERSION (files.py and files/FileKinds.kt), the values of MediaType (model.py and
model/Model.kt), the hidden app folder rules (folders.py and folders/Folders.kt): their ids and
the folders they match, and the constants of the audio duration reader (metadata.py and
metadata/AudioDuration.kt), its Ogg tails among them, and what identifies the image encoder and
feeds it (pe_core.py and pecore/PeCore.kt): its id, version, input side, dimensions and scale, and
the SHA-256 of its file (pe_core.py and app/build.gradle.kts).
"""

import re
import sys
from itertools import accumulate
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
LAB = ROOT / "lab/src/anteater_lab"
ANDROID = ROOT / "android/app/src/main/kotlin/io/github/bert0ns/anteater"

LAB_ONLY: set[str] = set()
"""Ids of detectors the lab has and the app does not yet. Empty when they are all ported."""
ANDROID_ONLY = {"installed_apk"}
"""Ids of detectors only the app has, since the lab cannot see the installed packages. Each is also
the name of its category, whose threshold only the app's ranker has."""
ONE_SIDED = {"near_duplicate.CHUNK", "near_duplicate.ROWS_PER_TASK", "frames.HDR_GAIN"}
"""Constants only one side defines, such as a chunk size that bounds the lab's memory, or the lab's
HDR tone mapping, which copies the one the phone's platform does."""

NUMBER = r"(-?\d+(?:\.\d+)?)"
LAB_ID = re.compile(r'^\s+id = "(\w+)"', re.M)
LAB_VERSION = re.compile(r"^\s+version = (\d+)", re.M)
LAB_CONSTANT = re.compile(rf"^_?([A-Z][A-Z0-9_]*) = {NUMBER}\s*(?:#.*)?$", re.M)
ANDROID_ID = re.compile(r'override val id = "(\w+)"')
ANDROID_VERSION = re.compile(r"override val version = (\d+)")
ANDROID_CONSTANT = re.compile(
    rf"\bval ([A-Z][A-Z0-9_]*)(?::\s*\w+)? = {NUMBER}f?\s*(?://.*)?$", re.M
)
# Any declaration of a detector's media types, and the forms of one this script can read: every
# type (group 1), or the ones listed (group 2). A form is read up to the end of its line, so
# "every type but audio" is not taken for every type, and one the formatter wraps is read whole.
LAB_DECLARES = re.compile(r"^\s+(?:def )?media_types\b\s*[(:=]", re.M)
ANDROID_DECLARES = re.compile(r"\boverride va[lr] mediaTypes\b")
LISTED = r"\s*(MediaType\.\w+(?:\s*,\s*MediaType\.\w+)*)\s*,?\s*"
LAB_MEDIA_TYPES = re.compile(
    r"^\s+media_types\b[^=\n]*=\s*"
    rf"(?:(frozenset\(MediaType\))|(?:frozenset\(\s*)?\{{{LISTED}\}}(?:\s*\))?)[ \t]*(?:#.*)?$",
    re.M,
)
ANDROID_MEDIA_TYPES = re.compile(
    r"\boverride val mediaTypes\b[^=]*=\s*"
    rf"(?:(MediaType\.entries\.toSet\(\))|setOf\({LISTED}\))[ \t]*(?://.*)?$",
    re.M,
)
# A list of extensions or folder names in one string, which the numbers above leave out.
EXTENSION_LIST = re.compile(r'\b([A-Z_]+_(?:EXTENSIONS|FOLDERS)) = "([^"]*)"')
SKIPPED = re.compile(r"^(?:val )?SKIPPED_ON_STICKERS\b.*$", re.M)
# The tables of the ranker besides THRESHOLDS: the videos', the audio's and the sensitivity
# presets'.
OTHER_THRESHOLDS = re.compile(
    r"^(?:val )?((?:VIDEO|AUDIO)_THRESHOLDS"
    r"|(?:CONSERVATIVE|AGGRESSIVE)(?:_VIDEO|_AUDIO)?_THRESHOLDS)\b"
    r"[^=\n]*=.*?^[)}]",
    re.M | re.S,
)
WEIGHT = re.compile(rf"\b((?:Category|Protection)\.\w+)\s*(?::|to)\s*{NUMBER}")
# One row of the extension table: a kind, then its extensions in one string, maybe in brackets.
FILE_KIND = re.compile(r'\bFileKind\.(\w+)\s*(?::|to)\s*\(?\s*"([^"]*)"')


def values(source: str, id_re, version_re, constant_re, owner=None) -> dict[str, str]:
    """Maps "<owner>.<name>" to a number, where the owner is the detector id or "ranker"."""
    if owner is None:
        ids = id_re.findall(source)
        if not ids:
            return {}  # not a detector file
        owner = ids[0]
    found = {f"{owner}.{name}": number for name, number in constant_re.findall(source)}
    if version := version_re.search(source):
        found[f"{owner}.version"] = version.group(1)
    if owner == "ranker":
        # The other tables hold the same categories, so each is kept apart, as "ranker.video."
        # or "ranker.aggressive_video.".
        for table in OTHER_THRESHOLDS.finditer(source):
            prefix = table.group(1).removesuffix("_THRESHOLDS").lower()
            found |= {f"ranker.{prefix}.{n}": v for n, v in WEIGHT.findall(table.group(0))}
        rest = OTHER_THRESHOLDS.sub("", source)
        found |= {f"ranker.{name}": number for name, number in WEIGHT.findall(rest)}
    else:
        found[f"{owner}.media_types"] = accepted_types(source, owner, id_re is LAB_ID)
        for name, extensions in EXTENSION_LIST.findall(source):
            found[f"{owner}.{name}"] = " ".join(sorted(extensions.split()))
    return found


def accepted_types(source: str, owner: str, lab: bool) -> str:
    """A detector's media types: "all", or their names in order, and images when it declares none.
    Exits on a declaration it cannot read, which would otherwise pass as images on both sides."""
    declares, readable = (
        (LAB_DECLARES, LAB_MEDIA_TYPES) if lab else (ANDROID_DECLARES, ANDROID_MEDIA_TYPES)
    )
    if not declares.search(source):
        return "image"
    declared = readable.search(source)
    if not declared:
        side = "lab" if lab else "android"
        sys.exit(f"parity: cannot read the media types of {owner} in {side}/")
    every, listed = declared.groups()
    if every:
        return "all"
    return ",".join(sorted({name.lower() for name in re.findall(r"MediaType\.(\w+)", listed)}))


def collect(files, id_re, version_re, constant_re) -> dict[str, str]:
    found = {}
    for file in files:
        owner = "ranker" if file.stem.lower() == "ranker" else None
        found |= values(file.read_text(), id_re, version_re, constant_re, owner)
    return found


def mismatches(lab: dict[str, str], android: dict[str, str]) -> list[str]:
    problems = []
    thresholds = {f"ranker.Category.{owner.upper()}" for owner in ANDROID_ONLY}
    for key in sorted(lab.keys() | android.keys()):
        if key.split(".")[0] in LAB_ONLY | ANDROID_ONLY or key in ONE_SIDED | thresholds:
            continue
        if key not in lab or key not in android or not _same(lab[key], android[key]):
            lab_value, android_value = lab.get(key, "missing"), android.get(key, "missing")
            problems.append(f"{key}: lab {lab_value}, android {android_value}")
    return problems


def _same(lab: str, android: str) -> bool:
    """Numbers by value, so 0.5 and 0.50 agree; anything else, such as the media types, by text."""
    try:
        return float(lab) == float(android)
    except ValueError:
        return lab == android


def skipped_on_stickers(source: str) -> set[str] | None:
    """The ids in the one-line SKIPPED_ON_STICKERS definition, or None when there is none."""
    line = SKIPPED.search(source)
    return set(re.findall(r'"(\w+)"', line.group())) if line else None


def skipped_mismatch(lab: set[str] | None, android: set[str] | None) -> list[str]:
    if lab is not None and lab == android:
        return []

    def show(ids):
        return "missing" if ids is None else ", ".join(sorted(ids)) or "none"

    return [f"SKIPPED_ON_STICKERS: lab {show(lab)}, android {show(android)}"]


# The tails the audio duration reader reads, as products of integers.
OGG_TAILS = re.compile(r"\bOGG_TAILS\b[^=\n]*=\s*(?:listOf)?\(([^)]*)\)")


def audio_duration(source: str, constant_re) -> dict[str, str]:
    """The numbers of the audio duration reader, as "audio.<NAME>", and its Ogg tails in bytes.
    Exits when it cannot read the tails, which would otherwise match as empty on both sides."""
    tails = ",".join(OGG_TAILS.findall(source)).split(",")
    sizes = [str(eval_product(t)) for t in tails if t.strip()]
    if not sizes:
        sys.exit("parity: cannot read OGG_TAILS of the audio duration reader")
    return prefixed("audio", source, constant_re) | {"audio.OGG_TAILS": " ".join(sizes)}


def eval_product(text: str) -> int:
    """`8 * 1024` as 8192: a product of integers is all the tails are written as."""
    product = 1
    for factor in text.split("*"):
        product *= int(factor.strip().replace("_", ""))
    return product


def prefixed(owner: str, source: str, constant_re) -> dict[str, str]:
    """The numbers of a file that holds no detector, as "<owner>.<name>"."""
    return {f"{owner}.{name}": number for name, number in constant_re.findall(source)}


def file_kinds(source: str, constant_re) -> dict[str, str]:
    """The extensions of each file kind and of AUDIO_EXTENSIONS, sorted, as "files.<NAME>", and
    the file's numbers."""
    lists = FILE_KIND.findall(source) + EXTENSION_LIST.findall(source)
    kinds = {f"files.{name}": " ".join(sorted(extensions.split())) for name, extensions in lists}
    return kinds | prefixed("files", source, constant_re)


# The MediaType enum (the lab's class body runs to the next line that is not indented, or to the end
# of the file), then one entry: its name and the value the index's media_type column stores.
LAB_MEDIA_TYPES_ENUM = re.compile(r"^class MediaType\(Enum\):\n(.*?)(?=^\S|\Z)", re.M | re.S)
ANDROID_MEDIA_TYPES_ENUM = re.compile(r"^enum class MediaType\b.*?\{\n(.*?)\n\s*;", re.M | re.S)
MEDIA_TYPE_ENTRY = re.compile(r'^\s+([A-Z]+)(?: = |\()"(\w+)"', re.M)


def media_types(source: str, enum_re) -> dict[str, str]:
    """The values of the MediaType enum, as "model.MediaType.<NAME>"."""
    found = enum_re.search(source)
    entries = MEDIA_TYPE_ENTRY.findall(found.group(1)) if found else []
    return {f"model.MediaType.{name}": value for name, value in entries}


ENCODER_ID = re.compile(r'^(?:const val )?MODEL_ID = "(\w+)"', re.M)
ENCODER_VERSION = re.compile(r"^(?:    version|const val MODEL_VERSION) = (\d+)", re.M)


def encoder(source: str, constant_re) -> dict[str, str]:
    """The id, version and numbers of the image encoder, as "encoder.<NAME>". Exits when it cannot
    read the id or the version, which would otherwise match as missing on both sides."""
    model, version = ENCODER_ID.search(source), ENCODER_VERSION.search(source)
    if not model or not version:
        sys.exit("parity: cannot read the id and version of the image encoder")
    numbers = prefixed("encoder", source, constant_re)
    numbers.pop("encoder.MODEL_VERSION", None)  # the lab's is an attribute of the class
    return numbers | {"encoder.id": model.group(1), "encoder.version": version.group(1)}


ENCODER_FILE = re.compile(r'(?:^_SHA256 = |"pe_core_\w+\.onnx",[^)]*?)"([0-9a-f]{64})"', re.M)


def encoder_file(source: str) -> dict[str, str]:
    """The SHA-256 of the image encoder's file. Exits when it cannot read it."""
    found = ENCODER_FILE.search(source)
    if not found:
        sys.exit("parity: cannot read the SHA-256 of the image encoder")
    return {"encoder.sha256": found.group(1)}


HIDDEN_FOLDER_LISTS = ("HIDDEN_RULES", "WHATSAPP_FOLDERS", "WHATSAPP_RULE_FOLDERS")
BRAND_LISTS = ("HEIF_BRANDS", "VIDEO_BRANDS", "AUDIO_BRANDS", "RAW_HEADS", "RAW_BRANDS")
OPENING = {"(": ")", "{": "}"}


def string_lists(source: str, names: tuple[str, ...]) -> dict[str, list[str]]:
    """The strings of each of the named lists the source declares, in order.

    A list is a tuple, set, list or map from its first opening bracket to the one that closes it.
    """
    declaration = rf"^(?:(?:internal|private) )?(?:val )?_?({'|'.join(names)})\b[^=\n]*="
    found = {}
    for match in re.finditer(declaration, source, re.M):
        rest = source[match.end() :]
        start = min((i for i in map(rest.find, OPENING) if i >= 0), default=-1)
        if start < 0:
            continue
        depths = accumulate((char in OPENING) - (char in OPENING.values()) for char in rest[start:])
        end = start + next(i for i, depth in enumerate(depths) if depth == 0)
        found[match.group(1)] = re.findall(r'"([^"\n]*)"', rest[start : end + 1])
    return found


def hidden_folder_values(source: str) -> dict[str, str]:
    """The strings of each hidden app folder list, in order, as "hidden_folders.<name>"."""
    lists = string_lists(source, HIDDEN_FOLDER_LISTS)
    return {f"hidden_folders.{name}": ",".join(strings) for name, strings in lists.items()}


def brand_values(source: str) -> dict[str, str]:
    """The brands of each of the walk's brand lists, and its raw photo heads, sorted, as
    "sources.<name>". Kotlin's \\u00XX escapes read as Python's \\xXX, in lowercase."""

    def escaped(text: str) -> str:
        return re.sub(r"\\(?:u00|x)([0-9a-fA-F]{2})", lambda m: rf"\x{m[1].lower()}", text)

    lists = string_lists(source, BRAND_LISTS)
    return {
        f"sources.{name}": ",".join(sorted(map(escaped, brands))) for name, brands in lists.items()
    }


def main() -> int:
    lab_files = [*sorted((LAB / "detectors").glob("*.py")), LAB / "ranker.py"]
    android_files = [*sorted((ANDROID / "detectors").glob("*.kt")), ANDROID / "ranker/Ranker.kt"]
    lab = collect(lab_files, LAB_ID, LAB_VERSION, LAB_CONSTANT)
    android = collect(android_files, ANDROID_ID, ANDROID_VERSION, ANDROID_CONSTANT)
    lab |= prefixed("frames", (LAB / "frames.py").read_text(), LAB_CONSTANT)
    android |= prefixed("frames", (ANDROID / "frames/Frames.kt").read_text(), ANDROID_CONSTANT)
    lab |= prefixed("hashing", (LAB / "hashing.py").read_text(), LAB_CONSTANT)
    android |= prefixed("hashing", (ANDROID / "hashing/Hashing.kt").read_text(), ANDROID_CONSTANT)
    lab |= prefixed("sources", (LAB / "sources.py").read_text(), LAB_CONSTANT)
    android |= prefixed(
        "sources", (ANDROID / "sources/MediaSource.kt").read_text(), ANDROID_CONSTANT
    )
    lab |= brand_values((LAB / "sources.py").read_text())
    android |= brand_values((ANDROID / "sources/MediaSource.kt").read_text())
    lab |= file_kinds((LAB / "files.py").read_text(), LAB_CONSTANT)
    android |= file_kinds((ANDROID / "files/FileKinds.kt").read_text(), ANDROID_CONSTANT)
    lab_types = media_types((LAB / "model.py").read_text(), LAB_MEDIA_TYPES_ENUM)
    android_types = media_types((ANDROID / "model/Model.kt").read_text(), ANDROID_MEDIA_TYPES_ENUM)
    if not lab_types or not android_types:
        print("parity: no media types found, so the paths or patterns in this script are stale")
        return 1
    lab |= lab_types
    android |= android_types
    lab |= audio_duration((LAB / "metadata.py").read_text(), LAB_CONSTANT)
    android |= audio_duration((ANDROID / "metadata/AudioDuration.kt").read_text(), ANDROID_CONSTANT)
    lab |= encoder((LAB / "pe_core.py").read_text(), LAB_CONSTANT)
    android |= encoder((ANDROID / "pecore/PeCore.kt").read_text(), ANDROID_CONSTANT)
    lab |= encoder_file((LAB / "pe_core.py").read_text())
    android |= encoder_file((ROOT / "android/app/build.gradle.kts").read_text())
    lab |= hidden_folder_values((LAB / "folders.py").read_text())
    android |= hidden_folder_values((ANDROID / "folders/Folders.kt").read_text())
    if not lab or not android:
        print("parity: no detectors found, so the paths or patterns in this script are stale")
        return 1
    problems = mismatches(lab, android) + skipped_mismatch(
        skipped_on_stickers((LAB / "pipeline.py").read_text()),
        skipped_on_stickers((ANDROID / "pipeline/Pipeline.kt").read_text()),
    )
    for problem in problems:
        print(f"parity: {problem}")
    if problems:
        print("Fix the side that is wrong, and bump the detector version if its output changes.")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())

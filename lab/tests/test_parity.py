import importlib.util
from pathlib import Path

import pytest

SCRIPT = Path(__file__).parents[1] / "scripts" / "check_parity.py"
spec = importlib.util.spec_from_file_location("check_parity", SCRIPT)
parity = importlib.util.module_from_spec(spec)
spec.loader.exec_module(parity)


def test_parsing_each_language():
    lab = parity.values(
        'MAX_SIDE = 512\n_CHUNK = 8\nclass D:\n    id = "d"\n    version = 2\n',
        parity.LAB_ID,
        parity.LAB_VERSION,
        parity.LAB_CONSTANT,
    )
    android = parity.values(
        'class D {\n  override val id = "d"\n  override val version = 2\n'
        "  const val MAX_SIDE = 512\n  private val CHUNK: Float = 8f\n}\n",
        parity.ANDROID_ID,
        parity.ANDROID_VERSION,
        parity.ANDROID_CONSTANT,
    )
    expected = {"d.MAX_SIDE": "512", "d.CHUNK": "8", "d.version": "2", "d.media_types": "image"}
    assert lab == android == expected


def test_a_different_value_names_the_mismatch():
    problems = parity.mismatches({"d.version": "2", "d.A": "0.5"}, {"d.version": "3", "d.A": "0.5"})
    assert problems == ["d.version: lab 2, android 3"]


def test_a_detector_only_the_lab_has_is_a_mismatch():
    problems = parity.mismatches({"d.version": "1", "e.version": "1"}, {"e.version": "1"})
    assert problems == ["d.version: lab 1, android missing"]


def test_a_detector_listed_as_lab_only_is_skipped(monkeypatch):
    monkeypatch.setattr(parity, "LAB_ONLY", {"d"})
    assert parity.mismatches({"d.version": "1", "e.version": "1"}, {"e.version": "1"}) == []


def test_an_android_file_whose_id_does_not_match_gives_nothing():
    source = 'class D {\n  override val identifier = "d"\n  const val A = 1\n}\n'
    android = parity.values(
        source, parity.ANDROID_ID, parity.ANDROID_VERSION, parity.ANDROID_CONSTANT
    )
    assert parity.mismatches({"d.version": "1", "d.A": "1"}, android) != []


def test_a_trailing_comment_does_not_hide_a_constant():
    lab = parity.values(
        'A = 0.5  # tuned\nclass D:\n    id = "d"\n',
        parity.LAB_ID,
        parity.LAB_VERSION,
        parity.LAB_CONSTANT,
    )
    android = parity.values(
        'override val id = "d"\nconst val A = 0.9f // tuned\n',
        parity.ANDROID_ID,
        parity.ANDROID_VERSION,
        parity.ANDROID_CONSTANT,
    )
    assert lab == {"d.A": "0.5", "d.media_types": "image"}
    assert android == {"d.A": "0.9", "d.media_types": "image"}
    assert parity.mismatches(lab, android) == ["d.A: lab 0.5, android 0.9"]


def test_a_constant_renamed_on_one_side_is_a_mismatch():
    problems = parity.mismatches({"d.FULL_COVERAGE": "0.1"}, {"d.FULL_COV": "0.1"})
    assert problems == [
        "d.FULL_COV: lab missing, android 0.1",
        "d.FULL_COVERAGE: lab 0.1, android missing",
    ]


def test_a_listed_one_sided_constant_is_allowed():
    assert parity.mismatches({"near_duplicate.CHUNK": "1024"}, {}) == []


def test_the_ids_a_sticker_skips_are_read_from_each_pipeline():
    lab = 'SKIPPED_ON_STICKERS = frozenset({"blur", "faces"})\n"""Docs."""\n'
    android = 'val SKIPPED_ON_STICKERS: Set<String> = setOf("faces", "blur")\n'
    assert (
        parity.skipped_on_stickers(lab) == parity.skipped_on_stickers(android) == {"blur", "faces"}
    )
    assert parity.skipped_on_stickers("x = 1\n") is None


def test_a_different_skip_on_stickers_is_a_mismatch():
    assert parity.skipped_mismatch({"blur"}, {"blur"}) == []
    assert parity.skipped_mismatch({"blur", "faces"}, {"blur"}) == [
        "SKIPPED_ON_STICKERS: lab blur, faces, android blur"
    ]
    assert parity.skipped_mismatch(None, {"blur"}) == [
        "SKIPPED_ON_STICKERS: lab missing, android blur"
    ]


def test_the_media_types_a_detector_accepts_are_images_only_unless_it_declares_more():
    lab = 'class D:\n    id = "d"\n    version = 1\n'
    android = 'class D {\n  override val id = "d"\n  override val version = 1\n}\n'
    lab_both = lab + "    media_types = frozenset({MediaType.VIDEO, MediaType.IMAGE})\n"
    android_both = android + "  override val mediaTypes = setOf(MediaType.IMAGE, MediaType.VIDEO)\n"

    def read(source, *patterns):
        return parity.values(source, *patterns)["d.media_types"]

    lab_patterns = (parity.LAB_ID, parity.LAB_VERSION, parity.LAB_CONSTANT)
    android_patterns = (parity.ANDROID_ID, parity.ANDROID_VERSION, parity.ANDROID_CONSTANT)
    assert read(lab, *lab_patterns) == read(android, *android_patterns) == "image"
    assert read(lab_both, *lab_patterns) == read(android_both, *android_patterns) == "image,video"


def test_different_media_types_are_a_mismatch():
    problems = parity.mismatches({"d.media_types": "image,video"}, {"d.media_types": "image"})
    assert problems == ["d.media_types: lab image,video, android image"]


def test_a_media_types_declaration_that_wraps_over_lines_is_read_whole():
    lab = (
        'class D:\n    id = "d"\n    media_types = frozenset(\n'
        "        {MediaType.IMAGE,\n         MediaType.VIDEO}\n    )\n"
    )
    android = (
        'class D {\n  override val id = "d"\n  override val mediaTypes: Set<MediaType> =\n'
        "    setOf(\n      MediaType.IMAGE,\n      MediaType.VIDEO,\n    )\n}\n"
    )
    android_getter = (
        'class D {\n  override val id = "d"\n  override val mediaTypes get() = setOf(\n'
        "    MediaType.IMAGE, MediaType.VIDEO)\n}\n"
    )

    lab_found = parity.values(lab, parity.LAB_ID, parity.LAB_VERSION, parity.LAB_CONSTANT)
    android_found = [
        parity.values(source, parity.ANDROID_ID, parity.ANDROID_VERSION, parity.ANDROID_CONSTANT)
        for source in (android, android_getter)
    ]
    assert [lab_found, *android_found] == [{"d.media_types": "image,video"}] * 3


LAB_PATTERNS = (parity.LAB_ID, parity.LAB_VERSION, parity.LAB_CONSTANT)
ANDROID_PATTERNS = (parity.ANDROID_ID, parity.ANDROID_VERSION, parity.ANDROID_CONSTANT)


def test_every_media_type_is_read_as_all():
    lab = 'class D:\n    id = "d"\n    media_types = frozenset(MediaType)\n'
    android = (
        'class D {\n  override val id = "d"\n'
        "  override val mediaTypes = MediaType.entries.toSet() // audio too\n}\n"
    )

    lab_found = parity.values(lab, *LAB_PATTERNS)
    android_found = parity.values(android, *ANDROID_PATTERNS)

    assert lab_found == android_found == {"d.media_types": "all"}


@pytest.mark.parametrize(
    "declaration",
    [
        "media_types = IMAGES_AND_VIDEOS",
        "media_types = frozenset(MediaType) - {MediaType.AUDIO}",
        "media_types = frozenset({MediaType.IMAGE, *OTHERS})",
        "media_types = frozenset({MediaType.IMAGE}) | OTHERS",
        "def media_types(self):",
    ],
)
def test_lab_media_types_that_cannot_be_read_fail_instead_of_meaning_images(declaration):
    with pytest.raises(SystemExit, match="media types of d"):
        parity.values(f'class D:\n    id = "d"\n    {declaration}\n', *LAB_PATTERNS)


@pytest.mark.parametrize(
    "declaration",
    [
        "override val mediaTypes = IMAGES_AND_VIDEOS",
        "override val mediaTypes = MediaType.entries.toSet() - MediaType.AUDIO",
        "override val mediaTypes = setOf(MediaType.IMAGE, OTHER)",
        "override val mediaTypes = setOf(MediaType.IMAGE) + others",
    ],
)
def test_android_media_types_that_cannot_be_read_fail_instead_of_meaning_images(declaration):
    with pytest.raises(SystemExit, match="media types of d"):
        source = f'class D {{\n  override val id = "d"\n  {declaration}\n}}\n'
        parity.values(source, *ANDROID_PATTERNS)


def test_the_exact_duplicate_detectors_take_every_media_type():
    lab = parity.collect([parity.LAB / "detectors/exact_duplicate.py"], *LAB_PATTERNS)
    android = parity.collect(
        [parity.ANDROID / "detectors/ExactDuplicateDetector.kt"], *ANDROID_PATTERNS
    )

    assert lab["exact_duplicate.media_types"] == android["exact_duplicate.media_types"] == "all"


def test_the_frame_constants_are_read_from_each_side():
    lab = 'FRAMES = 5\nMARGIN_MS = 500\n"""Docs."""\n'
    android = "const val FRAMES = 5\n\n/** Docs. */\nconst val MARGIN_MS = 400\n"

    problems = parity.mismatches(
        parity.prefixed("frames", lab, parity.LAB_CONSTANT),
        parity.prefixed("frames", android, parity.ANDROID_CONSTANT),
    )

    assert problems == ["frames.MARGIN_MS: lab 500, android 400"]


def test_the_video_thresholds_are_a_table_apart_from_the_photos():
    lab = (
        "THRESHOLDS = {\n    Category.BLURRY: 0.4,\n}\n"
        "VIDEO_THRESHOLDS = {\n    Category.BLURRY: 0.15,\n}\n"
    )
    android = (
        "val THRESHOLDS: Map<Category, Float> = mapOf(\n    Category.BLURRY to 0.4f,\n)\n"
        "val VIDEO_THRESHOLDS: Map<Category, Float> = mapOf(\n    Category.BLURRY to 0.2f,\n)\n"
    )

    found_lab = parity.values(lab, parity.LAB_ID, parity.LAB_VERSION, parity.LAB_CONSTANT, "ranker")
    found_android = parity.values(
        android, parity.ANDROID_ID, parity.ANDROID_VERSION, parity.ANDROID_CONSTANT, "ranker"
    )

    assert found_lab["ranker.Category.BLURRY"] == found_android["ranker.Category.BLURRY"] == "0.4"
    assert parity.mismatches(found_lab, found_android) == [
        "ranker.video.Category.BLURRY: lab 0.15, android 0.2"
    ]


def test_each_preset_table_is_compared_apart():
    lab = (
        "THRESHOLDS = {\n    Category.BLURRY: 0.4,\n}\n"
        "AGGRESSIVE_THRESHOLDS = {\n    Category.BLURRY: 0.2,\n}\n"
        "AGGRESSIVE_VIDEO_THRESHOLDS = {\n    Category.BLURRY: 0.1,\n}\n"
    )
    android = (
        "val THRESHOLDS: Map<Category, Float> = mapOf(\n    Category.BLURRY to 0.4f,\n)\n"
        "val AGGRESSIVE_THRESHOLDS: Map<Category, Float> = mapOf(\n"
        "    Category.BLURRY to 0.3f,\n)\n"
    )

    found_lab = parity.values(lab, parity.LAB_ID, parity.LAB_VERSION, parity.LAB_CONSTANT, "ranker")
    found_android = parity.values(
        android, parity.ANDROID_ID, parity.ANDROID_VERSION, parity.ANDROID_CONSTANT, "ranker"
    )

    assert parity.mismatches(found_lab, found_android) == [
        "ranker.aggressive.Category.BLURRY: lab 0.2, android 0.3",
        "ranker.aggressive_video.Category.BLURRY: lab 0.1, android missing",
    ]


def test_the_file_kinds_are_compared_by_extension_whatever_their_order():
    lab = (
        "FILE_KINDS_VERSION = 2\n"
        "_EXTENSIONS = {\n"
        '    FileKind.DOCUMENT: (\n        "pdf txt"\n    ),\n'
        '    FileKind.APK: "apk xapk",\n'
        "}\n"
    )
    android = (
        "const val FILE_KINDS_VERSION = 2\n"
        "private val EXTENSIONS = mapOf(\n"
        '    FileKind.DOCUMENT to "txt pdf",\n'
        '    FileKind.APK to "apk",\n'
        ")\n"
    )

    found_lab = parity.file_kinds(lab, parity.LAB_CONSTANT)
    found_android = parity.file_kinds(android, parity.ANDROID_CONSTANT)

    assert found_lab["files.FILE_KINDS_VERSION"] == "2"
    assert parity.mismatches(found_lab, found_android) == ["files.APK: lab apk xapk, android apk"]


def test_the_audio_extensions_are_compared_whatever_their_order():
    lab = 'AUDIO_EXTENSIONS = "mp3 opus weba"\n'
    android = 'private const val AUDIO_EXTENSIONS = "opus mp3"\n'

    found = parity.mismatches(
        parity.file_kinds(lab, parity.LAB_CONSTANT),
        parity.file_kinds(android, parity.ANDROID_CONSTANT),
    )

    assert found == ["files.AUDIO_EXTENSIONS: lab mp3 opus weba, android mp3 opus"]


def test_the_media_types_are_compared_by_value():
    lab = (
        "class MediaType(Enum):\n"
        '    """Doc."""\n\n'
        '    IMAGE = "image"\n'
        '    AUDIO = "audio"\n'
        '    FILE = "file"\n\n\n'
        'OTHER = "x"\n'
    )
    android = (
        "enum class MediaType(val value: String) {\n"
        '    IMAGE("image"),\n'
        '    FILE("file"),\n'
        "    ;\n"
        "}\n"
    )

    found = parity.mismatches(
        parity.media_types(lab, parity.LAB_MEDIA_TYPES_ENUM),
        parity.media_types(android, parity.ANDROID_MEDIA_TYPES_ENUM),
    )

    assert found == ["model.MediaType.AUDIO: lab audio, android missing"]


def test_a_media_type_enum_at_the_end_of_the_file_is_read_whole():
    lab = 'class MediaType(Enum):\n    """Doc."""\n\n    IMAGE = "image"\n    AUDIO = "audio"\n'

    found = parity.media_types(lab, parity.LAB_MEDIA_TYPES_ENUM)

    assert found == {"model.MediaType.IMAGE": "image", "model.MediaType.AUDIO": "audio"}


def test_media_types_that_are_not_found_are_empty():
    assert parity.media_types("class Other:\n    pass\n", parity.LAB_MEDIA_TYPES_ENUM) == {}
    assert parity.media_types("enum class Other { A }\n", parity.ANDROID_MEDIA_TYPES_ENUM) == {}


def test_the_sources_compare_their_head_rules_version():
    lab = 'HEAD_RULES_VERSION = 1\n_HEAD_SIZE = 64\n"""Doc."""\n'
    android = "const val HEAD_RULES_VERSION = 2\nprivate const val HEAD_SIZE = 64\n"

    found_lab = parity.prefixed("sources", lab, parity.LAB_CONSTANT)
    found_android = parity.prefixed("sources", android, parity.ANDROID_CONSTANT)

    assert parity.mismatches(found_lab, found_android) == [
        "sources.HEAD_RULES_VERSION: lab 1, android 2"
    ]


def test_the_brand_lists_are_compared_whatever_their_order():
    lab = '_VIDEO_BRANDS = {\n    b"isom", b"qt  ",\n}  # fmt: skip\n'
    android = 'private val VIDEO_BRANDS = setOf(\n    "qt  ", "isom", "mp4v",\n)\n'

    assert parity.mismatches(parity.brand_values(lab), parity.brand_values(android)) == [
        "sources.VIDEO_BRANDS: lab isom,qt  , android isom,mp4v,qt  "
    ]


LAB_FOLDERS = '''
_MESSAGING_FOLDERS = {"whatsapp"}
HIDDEN_RULES = ("whatsapp_databases", "dot_folders")
_WHATSAPP_FOLDERS = (
    "android/media/com.whatsapp/whatsapp",
    "whatsapp",
)
"""A docstring with "quotes" that is no part of a list."""
_WHATSAPP_RULE_FOLDERS = {"whatsapp_databases": "databases"}
'''
ANDROID_FOLDERS = """
internal val MESSAGING_FOLDERS = setOf("whatsapp")
internal val HIDDEN_RULES = listOf("whatsapp_databases", "dot_folders")
internal val WHATSAPP_FOLDERS = listOf(
    "android/media/com.whatsapp/whatsapp",
    "whatsapp",
)
internal val WHATSAPP_RULE_FOLDERS = mapOf("whatsapp_databases" to "databases")
"""


def test_the_hidden_folder_rules_are_read_from_both_languages():
    expected = {
        "hidden_folders.HIDDEN_RULES": "whatsapp_databases,dot_folders",
        "hidden_folders.WHATSAPP_FOLDERS": "android/media/com.whatsapp/whatsapp,whatsapp",
        "hidden_folders.WHATSAPP_RULE_FOLDERS": "whatsapp_databases,databases",
    }
    assert parity.hidden_folder_values(LAB_FOLDERS) == expected
    assert parity.hidden_folder_values(ANDROID_FOLDERS) == expected


def test_a_different_hidden_folder_rule_is_a_mismatch():
    android = ANDROID_FOLDERS.replace('"whatsapp",\n)', '"whatsapp business",\n)')
    problems = parity.mismatches(
        parity.hidden_folder_values(LAB_FOLDERS), parity.hidden_folder_values(android)
    )
    assert problems == [
        "hidden_folders.WHATSAPP_FOLDERS: lab android/media/com.whatsapp/whatsapp,whatsapp, "
        "android android/media/com.whatsapp/whatsapp,whatsapp business"
    ]


def test_a_missing_hidden_folder_list_is_a_mismatch():
    android = ANDROID_FOLDERS.replace("HIDDEN_RULES", "OTHER_RULES")
    problems = parity.mismatches(
        parity.hidden_folder_values(LAB_FOLDERS), parity.hidden_folder_values(android)
    )
    assert problems == [
        "hidden_folders.HIDDEN_RULES: lab whatsapp_databases,dot_folders, android missing"
    ]


def test_the_repository_is_in_parity():
    assert parity.main() == 0


def test_a_detector_listed_as_android_only_is_skipped_with_its_threshold(monkeypatch):
    monkeypatch.setattr(parity, "ANDROID_ONLY", {"d"})
    android = {"d.version": "1", "ranker.Category.D": "0.5", "e.version": "1"}
    assert parity.mismatches({"e.version": "1"}, android) == []


def test_only_the_android_only_threshold_is_skipped(monkeypatch):
    monkeypatch.setattr(parity, "ANDROID_ONLY", {"d"})
    problems = parity.mismatches({}, {"ranker.Category.E": "0.5"})
    assert problems == ["ranker.Category.E: lab missing, android 0.5"]


def test_a_different_temporary_extension_list_is_a_mismatch():
    lab = '    id = "d"\nTEMPORARY_EXTENSIONS = "tmp part"\n'
    android = 'override val id = "d"\nconst val TEMPORARY_EXTENSIONS = "part tmp swp"\n'

    found_lab = parity.values(lab, parity.LAB_ID, parity.LAB_VERSION, parity.LAB_CONSTANT)
    found_android = parity.values(
        android, parity.ANDROID_ID, parity.ANDROID_VERSION, parity.ANDROID_CONSTANT
    )

    assert parity.mismatches(found_lab, found_android) == [
        "d.TEMPORARY_EXTENSIONS: lab part tmp, android part swp tmp"
    ]


def test_a_different_list_of_excluded_folders_is_a_mismatch():
    lab = '    id = "d"\nEXCLUDED_FOLDERS = "ringtones alarms"\n'
    android = 'override val id = "d"\nconst val EXCLUDED_FOLDERS = "alarms notifications"\n'

    found_lab = parity.values(lab, parity.LAB_ID, parity.LAB_VERSION, parity.LAB_CONSTANT)
    found_android = parity.values(
        android, parity.ANDROID_ID, parity.ANDROID_VERSION, parity.ANDROID_CONSTANT
    )

    assert parity.mismatches(found_lab, found_android) == [
        "d.EXCLUDED_FOLDERS: lab alarms ringtones, android alarms notifications"
    ]


def test_the_audio_tables_are_compared_apart_from_the_photos():
    lab = (
        "THRESHOLDS = {\n    Category.BLURRY: 0.4,\n}\n"
        "AUDIO_THRESHOLDS = {\n    Category.SHORT_AUDIO: 0.5,\n}\n"
        "CONSERVATIVE_AUDIO_THRESHOLDS = {\n    Category.SHORT_AUDIO: 0.65,\n}\n"
    )
    android = (
        "val THRESHOLDS: Map<Category, Float> = mapOf(\n    Category.BLURRY to 0.4f,\n)\n"
        "val AUDIO_THRESHOLDS: Map<Category, Float> = mapOf(\n"
        "    Category.SHORT_AUDIO to 0.5f,\n)\n"
        "val CONSERVATIVE_AUDIO_THRESHOLDS: Map<Category, Float> = mapOf(\n"
        "    Category.SHORT_AUDIO to 0.7f,\n)\n"
    )

    found_lab = parity.values(lab, parity.LAB_ID, parity.LAB_VERSION, parity.LAB_CONSTANT, "ranker")
    found_android = parity.values(
        android, parity.ANDROID_ID, parity.ANDROID_VERSION, parity.ANDROID_CONSTANT, "ranker"
    )

    assert found_lab["ranker.audio.Category.SHORT_AUDIO"] == "0.5"
    assert parity.mismatches(found_lab, found_android) == [
        "ranker.conservative_audio.Category.SHORT_AUDIO: lab 0.65, android 0.7"
    ]


def test_the_ogg_tails_are_read_from_each_side():
    lab = parity.audio_duration("OGG_TAILS = (8 * 1024, 128 * 1024)\n", parity.LAB_CONSTANT)
    android = parity.audio_duration(
        "internal val OGG_TAILS = listOf(8 * 1024, 128 * 1024)\n", parity.ANDROID_CONSTANT
    )

    assert lab["audio.OGG_TAILS"] == android["audio.OGG_TAILS"] == "8192 131072"


@pytest.mark.parametrize("source", ["", "OGG_TAILS = TAILS\n", "val OGG_TAILS = tails()\n"])
def test_ogg_tails_that_cannot_be_read_fail_instead_of_matching(source):
    with pytest.raises(SystemExit, match="OGG_TAILS"):
        parity.audio_duration(source, parity.LAB_CONSTANT)


def test_the_raw_heads_match_across_escapes():
    lab = '_RAW_HEADS = (\n    b"II*\\x00",  # TIFF\n    b"IIRO",\n)\n'
    android = 'private val RAW_HEADS = listOf(\n    "II*\\u0000", // TIFF\n    "IIRO",\n)\n'
    other = 'private val RAW_HEADS = listOf("IIU\\u0000")\n'
    upper = 'private val RAW_HEADS = listOf("II*\\u0000", "IIR\\u004F")\n'

    assert parity.mismatches(parity.brand_values(lab), parity.brand_values(android)) == []
    assert parity.mismatches(parity.brand_values(lab), parity.brand_values(other)) == [
        "sources.RAW_HEADS: lab II*\\x00,IIRO, android IIU\\x00"
    ]
    assert parity.brand_values(upper) == {"sources.RAW_HEADS": "II*\\x00,IIR\\x4f"}


def test_a_different_image_encoder_is_a_mismatch():
    lab = parity.encoder(
        'MODEL_ID = "new"\nINPUT_SIDE = 256\n\n\nclass Model:\n    version = 1\n',
        parity.LAB_CONSTANT,
    )
    android = parity.encoder(
        'const val MODEL_ID = "old"\nconst val MODEL_VERSION = 2\nconst val INPUT_SIDE = 256\n',
        parity.ANDROID_CONSTANT,
    )

    assert parity.mismatches(lab, android) == [
        "encoder.id: lab new, android old",
        "encoder.version: lab 1, android 2",
    ]


def test_an_image_encoder_that_cannot_be_read_fails_instead_of_matching():
    with pytest.raises(SystemExit, match="image encoder"):
        parity.encoder("INPUT_SIDE = 256\n", parity.LAB_CONSTANT)


def test_the_hash_of_the_encoder_s_file_is_read_from_each_side():
    old, new = "0" * 64, "a" * 64
    build = (
        f'files.put("ppocr/x.onnx", "https://x {old}")\n'
        f'files.put("pe_core_x.onnx", "https://y " + "{new}")\n'
    )

    assert parity.encoder_file(f'_SHA256 = "{new}"\n') == {"encoder.sha256": new}
    assert parity.encoder_file(build) == {"encoder.sha256": new}
    with pytest.raises(SystemExit, match="SHA-256"):
        parity.encoder_file("")

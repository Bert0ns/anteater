from pathlib import Path

from anteater_lab.detectors import GROUP_KEY, ROLE_KEY, AnalysisContext, Role
from anteater_lab.detectors.base import accepted_media_types
from anteater_lab.detectors.exact_duplicate import ExactDuplicateDetector
from anteater_lab.model import Category, MediaRef, MediaType


def write(
    root: Path, name: str, content: bytes, media_type: MediaType = MediaType.IMAGE
) -> MediaRef:
    path = root / name
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(content)
    return MediaRef(path, len(content), 0, media_type)


def run(images, context=None):
    return ExactDuplicateDetector().analyze(images, context or AnalysisContext())


def test_identical_files_form_a_group_with_one_best_copy(tmp_path):
    camera = write(tmp_path, "DCIM/Camera/a.jpg", b"photo")
    forwarded = write(tmp_path, "WhatsApp/Media/WhatsApp Images/b.jpg", b"photo")
    downloaded = write(tmp_path, "Download/c.jpg", b"photo")

    signals = run([forwarded, downloaded, camera])

    roles = {image: signals[image][0].evidence[ROLE_KEY] for image in signals}
    assert roles == {camera: Role.BEST, forwarded: Role.INFERIOR, downloaded: Role.INFERIOR}
    assert len({s[0].evidence[GROUP_KEY] for s in signals.values()}) == 1
    assert signals[camera][0].score == 0.0
    assert signals[forwarded][0].score == 1.0
    assert all(s[0].category is Category.EXACT_DUPLICATE for s in signals.values())


def test_messaging_copy_loses_to_any_other_folder(tmp_path):
    received = write(tmp_path, "Android/media/com.whatsapp/WhatsApp/Media/a.jpg", b"meme")
    telegram = write(tmp_path, "Telegram/Telegram Images/b.jpg", b"meme")
    saved = write(tmp_path, "Pictures/c.jpg", b"meme")

    signals = run([received, telegram, saved])

    assert signals[saved][0].evidence[ROLE_KEY] == Role.BEST


def test_same_size_with_different_content_is_not_a_duplicate(tmp_path):
    a = write(tmp_path, "a.jpg", b"aaaa")
    b = write(tmp_path, "b.jpg", b"bbbb")

    assert run([a, b]) == {}


def test_unique_sizes_are_never_hashed(tmp_path):
    a = write(tmp_path, "a.jpg", b"a")
    b = write(tmp_path, "b.jpg", b"bb")
    hashed = []

    def content_hash(image):
        hashed.append(image)
        return "same"

    assert run([a, b], AnalysisContext(content_hash=content_hash)) == {}
    assert hashed == []


def test_separate_groups_get_separate_ids(tmp_path):
    images = [
        write(tmp_path, "a1.jpg", b"aaaa"),
        write(tmp_path, "a2.jpg", b"aaaa"),
        write(tmp_path, "b1.jpg", b"bbbb"),
        write(tmp_path, "b2.jpg", b"bbbb"),
    ]

    signals = run(images)

    groups = [signals[image][0].evidence[GROUP_KEY] for image in images]
    assert groups[0] == groups[1] != groups[2] == groups[3]


def test_file_gone_since_the_scan_is_skipped(tmp_path):
    a = write(tmp_path, "a.jpg", b"photo")
    b = write(tmp_path, "b.jpg", b"photo")
    gone = write(tmp_path, "c.jpg", b"photo")
    gone.path.unlink()

    assert set(run([a, b, gone])) == {a, b}


def test_the_detector_accepts_every_media_type():
    assert accepted_media_types(ExactDuplicateDetector()) == set(MediaType)


def test_identical_videos_form_a_group_with_the_camera_copy_as_the_best(tmp_path):
    video = MediaType.VIDEO
    camera = write(tmp_path, "DCIM/Camera/a.mp4", b"clip", video)
    sent = write(tmp_path, "WhatsApp/Media/WhatsApp Video/Sent/b.mp4", b"clip", video)

    signals = run([sent, camera])

    assert signals[camera][0].evidence[ROLE_KEY] == Role.BEST
    assert signals[sent][0].evidence[ROLE_KEY] == Role.INFERIOR
    assert signals[sent][0].evidence[GROUP_KEY] == signals[camera][0].evidence[GROUP_KEY]


def test_two_videos_of_one_size_with_different_content_are_not_duplicates(tmp_path):
    a = write(tmp_path, "a.mp4", b"aaaa", MediaType.VIDEO)
    b = write(tmp_path, "b.mp4", b"bbbb", MediaType.VIDEO)

    assert run([a, b]) == {}


def test_a_video_is_never_grouped_with_an_image(tmp_path):
    photo = write(tmp_path, "a.jpg", b"same bytes")
    clip = write(tmp_path, "b.mp4", b"same bytes", MediaType.VIDEO)
    hashed = []

    def content_hash(image):
        hashed.append(image)
        return "same"

    assert run([photo, clip], AnalysisContext(content_hash=content_hash)) == {}
    assert hashed == []  # alone in its type and size, neither is read


def test_a_video_beside_a_pair_of_images_of_its_size_stays_out_of_their_group(tmp_path):
    one = write(tmp_path, "a.jpg", b"same bytes")
    two = write(tmp_path, "b.jpg", b"same bytes")
    clip = write(tmp_path, "c.mp4", b"same bytes", MediaType.VIDEO)

    assert set(run([one, two, clip])) == {one, two}


def test_identical_files_form_a_group(tmp_path):
    first = write(tmp_path, "Download/a.pdf", b"report", MediaType.FILE)
    second = write(tmp_path, "Download/sub/a (1).pdf", b"report", MediaType.FILE)

    signals = run([second, first])

    assert signals[first][0].evidence[ROLE_KEY] == Role.BEST
    assert signals[second][0].evidence[ROLE_KEY] == Role.INFERIOR


def test_empty_files_are_not_copies_and_are_never_hashed(tmp_path):
    a = write(tmp_path, "a.tmp", b"", MediaType.FILE)
    b = write(tmp_path, "b.tmp", b"", MediaType.FILE)
    hashed = []

    def content_hash(image):
        hashed.append(image)
        return "same"

    assert run([a, b], AnalysisContext(content_hash=content_hash)) == {}
    assert hashed == []


def test_two_photos_and_two_files_of_the_same_bytes_are_two_groups(tmp_path):
    photos = [write(tmp_path, name, b"same bytes") for name in ("a.jpg", "b.jpg")]
    files = [write(tmp_path, n, b"same bytes", MediaType.FILE) for n in ("a.pdf", "b.pdf")]

    signals = run(photos + files)

    groups = [signals[image][0].evidence[GROUP_KEY] for image in photos + files]
    assert groups[0] == groups[1] != groups[2] == groups[3]
    assert sum(s[0].evidence[ROLE_KEY] == Role.BEST for s in signals.values()) == 2


def test_a_file_is_never_grouped_with_a_photo(tmp_path):
    photo = write(tmp_path, "a.jpg", b"same bytes")
    document = write(tmp_path, "b.pdf", b"same bytes", MediaType.FILE)

    assert run([photo, document]) == {}


def test_identical_audio_forms_an_audio_group_with_the_non_messaging_copy_as_the_best(tmp_path):
    audio = MediaType.AUDIO
    voice = "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Voice Notes/PTT.opus"
    received = write(tmp_path, voice, b"voice", audio)
    saved = write(tmp_path, "Recordings/memo/saved.opus", b"voice", audio)

    signals = run([received, saved])

    assert signals[saved][0].evidence[ROLE_KEY] == Role.BEST
    assert signals[received][0].evidence[ROLE_KEY] == Role.INFERIOR
    group = signals[saved][0].evidence[GROUP_KEY]
    assert group == f"audio:{AnalysisContext().content_hash(saved)}"
    assert signals[received][0].evidence[GROUP_KEY] == group


def test_empty_audio_and_audio_alone_in_its_size_are_never_hashed(tmp_path):
    audio = MediaType.AUDIO
    empty = [write(tmp_path, n, b"", audio) for n in ("a.opus", "b.opus")]
    alone = write(tmp_path, "c.mp3", b"song", audio)
    same_size_file = write(tmp_path, "d.pdf", b"text", MediaType.FILE)
    hashed = []

    def content_hash(image):
        hashed.append(image)
        return "same"

    assert run([*empty, alone, same_size_file], AnalysisContext(content_hash=content_hash)) == {}
    assert hashed == []

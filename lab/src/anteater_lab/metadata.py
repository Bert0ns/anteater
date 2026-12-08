"""Image, video and audio metadata used by detectors and best-copy selection (docs/design.md, 7)."""

import logging
import struct
from dataclasses import dataclass
from datetime import datetime, tzinfo
from pathlib import Path

import av
from PIL import ExifTags, Image

_EXIF_DATETIME_FORMAT = "%Y:%m:%d %H:%M:%S"
_ROTATED_ORIENTATIONS = {5, 6, 7, 8}  # EXIF orientations that turn the image by 90 degrees


class UnreadableImage(Exception):
    """The file looks like an image but its header can't be decoded."""


class UnreadableVideo(Exception):
    """The file looks like a video but its header can't be read."""


class NoVideoTrack(Exception):
    """The container reads and holds no video track, such as an audio-only MP4."""


@dataclass(frozen=True)
class ImageMetadata:
    """`width` and `height` are as displayed, with the EXIF orientation already applied."""

    width: int
    height: int
    mime: str | None
    camera_make: str | None = None
    camera_model: str | None = None
    captured_at: datetime | None = None
    """EXIF capture time, in the camera's local time. Used for bursts, never as an age signal."""

    @property
    def has_camera_exif(self) -> bool:
        """Screenshots and forwarded media usually have no camera EXIF."""
        return self.camera_make is not None or self.camera_model is not None


@dataclass(frozen=True)
class VideoMetadata:
    """`width` and `height` are as displayed, with the rotation already applied."""

    width: int
    height: int
    duration_ms: int | None
    frame_rate: float | None
    bitrate: int | None
    """Bits per second over the whole file: its size over its duration."""
    has_audio: bool
    video_codec: str | None
    """The MIME type Android gives the codec, such as `video/avc`."""
    hdr: bool
    """The transfer function is PQ or HLG."""
    captured_at: datetime | None = None
    """The MP4 creation time, which is UTC, turned into local time as an EXIF time is."""
    captured_instant: int | None = None
    """The same moment as epoch milliseconds in UTC, which no zone moves (docs/design.md, 7)."""


# FFmpeg codec names to the MIME types of Android's MediaFormat, so both sides store one value.
_CODEC_MIME = {
    "h264": "video/avc",
    "hevc": "video/hevc",
    "vp8": "video/x-vnd.on2.vp8",
    "vp9": "video/x-vnd.on2.vp9",
    "av1": "video/av01",
    "mpeg4": "video/mp4v-es",
    "h263": "video/3gpp",
}
_log = logging.getLogger(__name__)
HDR_TRANSFERS = {16, 18}  # AVCOL_TRC_SMPTE2084 (PQ) and AVCOL_TRC_ARIB_STD_B67 (HLG)


def read_video_metadata(path: Path, zone: tzinfo | None = None) -> VideoMetadata:
    """The capture time goes to `zone`, the machine's own when None (docs/design.md, 7)."""
    try:
        with av.open(str(path)) as container:
            if not container.streams.video:
                raise NoVideoTrack(path)
            stream = container.streams.video[0]
            codec = stream.codec_context
            # PyAV exposes the display matrix only on a frame, so this one decodes the first.
            try:
                frame = next(container.decode(stream), None)
            except av.FFmpegError:
                frame = None  # the header read, which is all Android needs for it
            if frame is None:
                # The phone reads the rotation from the header: a portrait clip may differ here.
                _log.warning(
                    "%s: the first frame did not decode, so its rotation is not read", path
                )
            rotated = frame is not None and frame.rotation % 180 != 0
            width, height = (codec.height, codec.width) if rotated else (codec.width, codec.height)
            duration_ms = round(container.duration / 1000) if container.duration else None
            created = container.metadata.get("creation_time")
            mp4 = "mp4" in container.format.name.split(",")  # Android reads no Matroska date
            moment = _creation_time(created) if mp4 and created else None
            return VideoMetadata(
                width=width,
                height=height,
                duration_ms=duration_ms,
                frame_rate=_frame_rate(stream),
                bitrate=round(path.stat().st_size * 8000 / duration_ms) if duration_ms else None,
                has_audio=bool(container.streams.audio),
                video_codec=_CODEC_MIME.get(codec.name),
                hdr=codec.color_trc in HDR_TRANSFERS,
                captured_at=moment.astimezone(zone).replace(tzinfo=None) if moment else None,
                captured_instant=round(moment.timestamp() * 1000) if moment else None,
            )
    except (av.FFmpegError, OSError) as error:
        raise UnreadableVideo(path) from error


def _frame_rate(stream: av.video.stream.VideoStream) -> float | None:
    """Frames over the track's duration, as the phone computes it. A container that does not
    count its frames, such as Matroska, gives the rate it declares instead."""
    if stream.frames and stream.duration and stream.time_base:
        return round(stream.frames / float(stream.duration * stream.time_base), 2)
    return round(float(stream.average_rate), 2) if stream.average_rate else None


def _creation_time(utc: str) -> datetime | None:
    try:
        moment = datetime.fromisoformat(utc)
    except ValueError:
        return None
    if moment.year < 1971:  # a camera with no clock writes zero, which is 1904 or 1970
        return None
    return moment


def read_metadata(path: Path) -> ImageMetadata:
    """Reads the header only: the pixels are not decoded."""
    try:
        with Image.open(path) as image:
            exif, details = _exif(image)
            # pillow-heif already applies the orientation and resets the tag to 1.
            rotated = exif.get(ExifTags.Base.Orientation) in _ROTATED_ORIENTATIONS
            width, height = (image.height, image.width) if rotated else image.size
            return ImageMetadata(
                width=width,
                height=height,
                mime=image.get_format_mimetype(),
                camera_make=_text(exif.get(ExifTags.Base.Make)),
                camera_model=_text(exif.get(ExifTags.Base.Model)),
                captured_at=_datetime(
                    details.get(ExifTags.Base.DateTimeOriginal)
                    or details.get(ExifTags.Base.DateTimeDigitized)
                ),
            )
    except (OSError, SyntaxError, ValueError) as error:  # how Pillow reports undecodable files
        raise UnreadableImage(path) from error


def _exif(image: Image.Image) -> tuple[Image.Exif, dict]:
    """Main EXIF tags and the Exif sub-IFD, or empty ones when the EXIF block is malformed."""
    try:
        exif = image.getexif()
        return exif, exif.get_ifd(ExifTags.IFD.Exif)
    except (OSError, SyntaxError, ValueError):  # e.g. sticker packs storing JSON as EXIF
        return Image.Exif(), {}


def _text(value: object) -> str | None:
    if not isinstance(value, str):
        return None
    return value.strip("\x00 ") or None


def _datetime(value: object) -> datetime | None:
    try:
        # Drop NUL terminators and any subsecond or timezone suffix some cameras append.
        return datetime.strptime(str(value).strip("\x00 ")[:19], _EXIF_DATETIME_FORMAT)
    except ValueError:
        return None


OGG_TAILS = (8 * 1024, 128 * 1024)
"""The bytes read from the end of an Ogg file to find its last page, the second when the first holds
no whole page with a position. A page is at most 65,307 bytes, and a voice note's are a few
hundred, so the first nearly always does."""

_OGG_HEAD = 512
"""The bytes read from the start of an Ogg file: the first page, which holds the codec's header."""


def read_audio_duration_ms(path: Path) -> int | None:
    """An audio file's duration in milliseconds, None when it does not read (docs/design.md, 4).

    An Ogg Opus or Vorbis file, such as a voice note, is read from its first and last pages,
    without a decoder, as the app does. Any other goes to PyAV, where the app asks MediaExtractor.
    A file that does not read is never unreadable: it only has no duration.
    """
    duration = ogg_duration_ms(path)
    if duration is not None:
        return duration
    try:
        with av.open(str(path)) as container:
            duration = round(container.duration / 1000) if container.duration else 0
    except (av.FFmpegError, OSError):
        return None
    return duration if duration > 0 else None


def ogg_duration_ms(path: Path) -> int | None:
    """The duration of an Ogg Opus or Vorbis file from the position of its last page, less the
    Opus pre-skip, None for any other file, when no page past the headers reads, or when the file
    holds more than one stream, which the fallback reads. Mirrors oggDurationMs in
    android/.../metadata/AudioDuration.kt."""
    try:
        with path.open("rb") as file:
            head = file.read(_OGG_HEAD)
            codec = _ogg_codec(head)
            if codec is None:
                return None
            serial, rate, pre_skip = codec
            size = file.seek(0, 2)
            for tail in OGG_TAILS:
                start = max(0, size - tail)
                file.seek(start)
                granule = _last_granule(file.read(), start, serial)
                if granule is not None:
                    return _millis(granule - pre_skip, rate)
                if start == 0:
                    return None
    except OSError:
        return None
    return None


def _ogg_codec(head: bytes) -> tuple[bytes, int, int] | None:
    """The serial number, sample rate and pre-skip of the first page's stream, None when it is not
    the first page of Opus or Vorbis."""
    if len(head) < 28 or head[:4] != b"OggS" or head[4] != 0 or not head[5] & 0x02:
        return None
    packet = head[27 + head[26] :]
    if packet[:8] == b"OpusHead" and len(packet) >= 19:
        # Opus positions count at 48 kHz whatever the input rate was.
        return head[14:18], 48000, struct.unpack_from("<H", packet, 10)[0]
    if packet[:7] == b"\x01vorbis" and len(packet) >= 16:
        rate = struct.unpack_from("<I", packet, 12)[0]
        return (head[14:18], rate, 0) if rate else None
    return None


def _millis(samples: int, rate: int) -> int | None:
    """Samples as milliseconds, rounded half up in integers as the app does, where a product could
    overflow. None for no sample: a file that plays nothing has no duration, not 0 ms."""
    if samples <= 0:
        return None
    millis = samples // rate * 1000 + (samples % rate * 1000 + rate // 2) // rate
    return millis if millis > 0 else None


def _last_granule(data: bytes, start: int, serial: bytes) -> int | None:
    """The last positive position of a whole page in `data`, the file's bytes from `start` on.
    Header pages hold position 0 and pages on which no packet ends -1, so neither counts. None when
    no page has one, or when a page is of another stream or begins one after the file's first
    byte: a chained or multiplexed file goes to the fallback. A page counts only when its checksum
    matches, so bytes inside a packet that look like a page header are skipped."""
    last = None
    at = data.rfind(b"OggS")
    while at >= 0:
        page = _page_at(data, at)
        if page is not None:
            if page[14:18] != serial or (page[5] & 0x02 and start + at > 0):
                return None
            granule = struct.unpack_from("<q", page, 6)[0]
            if last is None and granule > 0:
                last = granule
        at = data.rfind(b"OggS", 0, at)
    return last


def _page_at(data: bytes, at: int) -> bytes | None:
    """The whole page that starts at `at`, None when it is cut off or its checksum is wrong."""
    if len(data) - at < 27 or data[at + 4] != 0:
        return None
    segments = data[at + 26]
    body = at + 27 + segments
    if body > len(data):
        return None
    end = body + sum(data[at + 27 : body])
    if end > len(data):
        return None
    page = data[at:end]
    blank = page[:22] + b"\x00\x00\x00\x00" + page[26:]
    return page if _ogg_crc(blank) == struct.unpack_from("<I", page, 22)[0] else None


def _ogg_crc(data: bytes) -> int:
    """Ogg's CRC-32: polynomial 0x04C11DB7, not reflected, starting at 0."""
    crc = 0
    for byte in data:
        crc = ((crc << 8) & 0xFFFFFFFF) ^ _CRC_TABLE[((crc >> 24) ^ byte) & 0xFF]
    return crc


def _crc_entry(index: int) -> int:
    crc = index << 24
    for _ in range(8):
        crc = ((crc << 1) ^ 0x04C11DB7) if crc & 0x80000000 else crc << 1
    return crc & 0xFFFFFFFF


_CRC_TABLE = [_crc_entry(i) for i in range(256)]

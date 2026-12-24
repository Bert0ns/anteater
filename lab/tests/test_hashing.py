import numpy as np
from PIL import Image, ImageFilter

from anteater_lab.hashing import (
    FIRST_FRAME_MIN_CONTRAST,
    content_hash,
    first_frame_hash,
    perceptual_hash,
)
from anteater_lab.imaging import Pixels
from anteater_lab.model import MediaRef


def scene(seed):
    noise = np.random.default_rng(seed).integers(0, 256, (12, 16, 3), np.uint8)
    return Image.fromarray(noise).resize((1600, 1200), Image.Resampling.BICUBIC)


def phash(tmp_path, image, name, **params):
    path = tmp_path / name
    image.save(path, **params)
    return perceptual_hash(MediaRef(path, 0, 0))


def distance(a, b):
    return (a ^ b).bit_count()


def test_content_hash_depends_on_every_byte(tmp_path):
    a, b, c = tmp_path / "a", tmp_path / "b", tmp_path / "c"
    a.write_bytes(b"x" * 3_000_000)
    b.write_bytes(b"x" * 3_000_000)
    c.write_bytes(b"x" * 2_999_999 + b"y")

    hashes = [content_hash(MediaRef(p, 0, 0)) for p in (a, b, c)]

    assert hashes[0] == hashes[1] != hashes[2]


def test_perceptual_hash_survives_resizing_recompression_and_light_blur(tmp_path):
    original = phash(tmp_path, scene(1), "a.jpg", quality=95)

    for name, copy, params in [
        ("small.jpg", scene(1).resize((640, 480)), {"quality": 50}),
        ("blur.jpg", scene(1).filter(ImageFilter.GaussianBlur(2)), {}),
        ("a.png", scene(1), {}),
    ]:
        assert distance(original, phash(tmp_path, copy, name, **params)) <= 4


def test_perceptual_hash_tells_different_images_apart(tmp_path):
    hashes = [phash(tmp_path, scene(seed), f"{seed}.jpg") for seed in range(5)]

    assert min(distance(a, b) for i, a in enumerate(hashes) for b in hashes[i + 1 :]) > 16


def test_flat_images_hash_the_same_on_every_platform(tmp_path):
    hashes = {phash(tmp_path, Image.new("RGB", (64, 48), c), f"{c}.png") for c in ("gray", "white")}

    assert hashes == {1 << 63}  # only the DC term is above the median


def test_a_first_frame_with_little_contrast_hashes_as_a_flat_one():
    noise = np.random.default_rng(3).normal(0, 1, (32, 32))
    noise /= noise.std()
    # At 32 px the hash's own resize leaves the values as they are.
    clear = 100 + noise * (FIRST_FRAME_MIN_CONTRAST + 0.1)
    faint = 100 + noise * (FIRST_FRAME_MIN_CONTRAST - 0.1)

    assert first_frame_hash(clear.astype(np.float32)) not in (0, 1 << 63)
    assert first_frame_hash(faint.astype(np.float32)) == 0


def test_the_hash_from_shared_pixels_is_the_hash_from_the_file(tmp_path):
    path = tmp_path / "a.jpg"
    scene(0).save(path)
    image = MediaRef(path, 0, 0)

    assert perceptual_hash(image, Pixels(path)) == perceptual_hash(image)

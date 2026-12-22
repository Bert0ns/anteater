import numpy as np
import pytest
from PIL import Image, ImageDraw

from anteater_lab import prompts
from anteater_lab.pe_core import MODEL, PeCore, preprocess, zero_shot


class FakeVision:
    def run(self, inputs):
        pixels = inputs["pixel_values"]
        return {"image_embeds": np.tile(pixels.mean(axis=(1, 2, 3))[:, None], (1, 512)) + 1}


def test_preprocess_squashes_the_whole_image_to_256(tmp_path):
    image = Image.new("RGB", (1200, 600), "black")
    image.paste((255, 0, 0), (0, 0, 120, 600))  # red stripe at the left border
    path = tmp_path / "a.png"
    image.save(path)

    pixels = preprocess(path)

    assert pixels.shape == (3, 256, 256)
    assert pixels.dtype == np.float32
    assert pixels.min() >= 0.0 and pixels.max() <= 1.0
    assert pixels[0, :, :20].mean() > 0.99  # the border is not cropped away
    assert pixels[0, :, 30:].mean() < 0.01


def test_preprocess_applies_the_exif_orientation(tmp_path):
    exif = Image.Exif()
    exif[0x0112] = 6  # rotate 90 degrees clockwise
    image = Image.new("RGB", (400, 300), "black")
    image.paste((255, 255, 255), (0, 0, 400, 30))  # white band on top, before rotation
    path = tmp_path / "a.jpg"
    image.save(path, exif=exif.tobytes(), quality=95)

    pixels = preprocess(path)

    assert pixels[:, :, -10:].mean() > 0.9  # the band ends up on the right
    assert pixels[:, :10, 128].mean() < 0.1


def test_image_embeddings_are_normalized(tmp_path):
    path = tmp_path / "a.png"
    Image.new("RGB", (300, 300), "gray").save(path)

    [vector] = PeCore(vision=FakeVision()).embed_images([path])

    assert np.linalg.norm(vector) == pytest.approx(1.0)


def test_zero_shot_is_a_softmax_over_prompts():
    images = np.array([[1.0, 0.0], [0.0, 1.0]], dtype=np.float32)
    prompts = np.array([[1.0, 0.0], [0.0, 1.0], [0.6, 0.8]], dtype=np.float32)

    probabilities = zero_shot(images, prompts)

    np.testing.assert_allclose(probabilities.sum(axis=1), 1.0, rtol=1e-6)
    assert list(probabilities.argmax(axis=1)) == [0, 1]


@pytest.mark.skipif(not MODEL.exists(), reason="PE-Core not downloaded into lab/data/models")
def test_real_model_matches_an_image_to_the_stored_prompts(tmp_path):
    page = Image.new("RGB", (900, 1200), "white")
    draw = ImageDraw.Draw(page)
    for y in range(80, 1120, 36):
        draw.text((80, y), "The quick brown fox jumps over the lazy dog.", "black", font_size=30)
    page.save(tmp_path / "page.png")

    [vector] = PeCore().embed_images([tmp_path / "page.png"])
    classes = prompts.classify(vector)

    assert max(classes, key=lambda name: classes[name][0]) == "document"

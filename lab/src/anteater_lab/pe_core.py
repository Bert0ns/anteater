"""PE-Core-T16 image embeddings (docs/design.md, section 5).

The image encoder of Meta's PE-Core-T16-384 (Apache 2.0), exported to ONNX at 256 px by
scripts/convert_pe_core.py and published as a release of this repository. The same file runs
here and on Android, so embeddings computed in the lab match the app's. The text encoder is not
here: the prompts' embeddings are stored (anteater_lab.prompts).
"""

import functools
from collections.abc import Sequence
from pathlib import Path

import numpy as np
from PIL import Image, ImageOps

from anteater_lab import models
from anteater_lab.runtime import ModelRuntime, OnnxRuntime

MODEL_ID = "pe_core_t16_256"
DIMENSIONS = 512
INPUT_SIDE = 256
LOGIT_SCALE = 100.0
"""CLIP's learned temperature (`logit_scale.exp()` of the checkpoint): turns cosine
similarities into softmax logits."""

MODEL = models.MODELS / "pecore" / "pe_core_t16_256.onnx"
"""Where the encoder is, once something has downloaded it."""
_URL = (
    "https://github.com/Bert0ns/anteater/releases/download/model-pe-core-t16-256-v1"
    "/pe_core_t16_256.onnx"
)
_SHA256 = "0a93699306d6d9f6856057750300c640d633218022f6bc9e8621f64ac6bae295"


def preprocess(path: Path) -> np.ndarray:
    """RGB in [0, 1], CHW: the whole image resized to 256x256 (bilinear), as the model was
    trained, so nothing at the borders is lost. The model normalizes its input itself."""
    with Image.open(path) as image:
        image.draft("RGB", (INPUT_SIDE, INPUT_SIDE))
        return model_input(ImageOps.exif_transpose(image).convert("RGB"))


def model_input(image: Image.Image) -> np.ndarray:
    """`preprocess` for an RGB image already decoded and upright, such as a video frame."""
    image = image.resize((INPUT_SIDE, INPUT_SIDE), Image.Resampling.BILINEAR)
    return (np.asarray(image, dtype=np.float32) / 255.0).transpose(2, 0, 1)


class PeCore:
    """Embeddings are L2-normalized, so a dot product is the cosine similarity."""

    id = MODEL_ID
    version = 1

    def __init__(self, vision: ModelRuntime | None = None):
        self._vision = vision

    def embed_pixels(self, pixels: np.ndarray) -> np.ndarray:
        """`pixels` is a batch of `preprocess` outputs, shape (n, 3, 256, 256)."""
        if self._vision is None:
            self._vision = OnnxRuntime(models.fetch(_URL, _SHA256, MODEL))
        return _normalize(self._vision.run({"pixel_values": pixels})["image_embeds"])

    def embed_images(self, paths: Sequence[Path]) -> np.ndarray:
        return self.embed_pixels(np.stack([preprocess(path) for path in paths]))


@functools.cache
def default_model() -> PeCore:
    return PeCore()


def zero_shot(image_embeddings: np.ndarray, prompt_embeddings: np.ndarray) -> np.ndarray:
    """Probability of each prompt for each image: softmax over the scaled cosine similarities."""
    logits = LOGIT_SCALE * image_embeddings @ prompt_embeddings.T
    logits -= logits.max(axis=-1, keepdims=True)
    exp = np.exp(logits)
    return exp / exp.sum(axis=-1, keepdims=True)


def _normalize(vectors: np.ndarray) -> np.ndarray:
    return (vectors / np.linalg.norm(vectors, axis=-1, keepdims=True)).astype(np.float32)

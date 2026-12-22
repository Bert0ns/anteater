# /// script
# requires-python = ">=3.12,<3.13"
# dependencies = [
#     "numpy==2.5.5",
#     "onnx==1.24.0",
#     "onnxruntime==1.32.0",
#     "onnxscript==0.7.2",
#     "open_clip_torch==4.3.0",
#     "huggingface-hub==2.8.0",
#     "pillow-heif==1.9.0",
#     "timm==1.0.32",
#     "torch==2.16.0",
#     "torchvision==0.29.2",
# ]
#
# [[tool.uv.index]]
# name = "pytorch-cpu"
# url = "https://download.pytorch.org/whl/cpu"
# explicit = true
#
# [tool.uv.sources]
# torch = { index = "pytorch-cpu" }
# torchvision = { index = "pytorch-cpu" }
# ///
"""Makes the two files the app and the lab take from Meta's PE-Core-T16-384 (Apache 2.0).

    cd lab && uv run scripts/convert_pe_core.py

It writes:

- data/models/pecore/pe_core_t16_256.onnx, the image encoder at 256 px (docs/design.md, section 5);
- src/anteater_lab/prompt_embeddings.json, the embeddings of prompts.PROMPTS, so neither side
  needs the text encoder.

Run it after editing PROMPTS. If the encoder changes, publish it under a new release tag, put its
URL and SHA-256 in pe_core.py and android/app/build.gradle.kts, and bump PeCore.version and
MODEL_VERSION. It needs PyTorch, which the lab does not, so it has an environment of its own.
"""

import base64
import json
import sys
import types
from pathlib import Path

import numpy as np
import onnx
import onnxruntime
import open_clip
import torch
from huggingface_hub import hf_hub_download
from onnx import TensorProto, helper, numpy_helper

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))
from anteater_lab import pe_core, prompts  # noqa: E402

REPOSITORY = "timm/PE-Core-T-16-384"
REVISION = "7fe539ed578ac49a1c2b4f946e4b0747704c825a"
SIDE = pe_core.INPUT_SIDE
BLOCKS = {"EvaAttention", "AttentionRope"}
"""timm's names for the attention this replaces."""


class Encoder(torch.nn.Module):
    """Takes RGB in [0, 1]: the checkpoint's own normalization is part of the graph."""

    def __init__(self, visual: torch.nn.Module) -> None:
        super().__init__()
        self.visual = visual

    def forward(self, pixel_values: torch.Tensor) -> torch.Tensor:
        return self.visual(pixel_values * 2 - 1)


def attention(self, x, rope=None, attn_mask=None, is_causal=False):
    """timm's attention with rotary positions, written as plain matrix products.

    The default export goes through many small slices, and ONNX Runtime's MultiHeadAttention gives a
    cosine of 0.996 to the CPU's result on an Adreno GPU, where these products give 1.0000
    (docs/design.md, section 5).
    """
    assert attn_mask is None and not is_causal
    batch, tokens, width = x.shape
    heads, prefix = self.num_heads, self.num_prefix_tokens
    size = self.qkv.weight.shape[0] // 3 // heads

    def split(t):
        return t.reshape(batch, tokens, heads, size).transpose(1, 2)

    sin, cos = rope.reshape(-1, rope.shape[-1]).chunk(2, -1)
    cos = torch.cat([torch.ones(prefix, size), cos])  # the class token has no position
    sin = torch.cat([torch.zeros(prefix, size), sin])

    def rotate(t):
        pairs = t.reshape(batch, heads, tokens, size // 2, 2)
        turned = torch.stack([-pairs[..., 1], pairs[..., 0]], -1).reshape(t.shape)
        return t * cos + turned * sin

    q, k, v = (split(t) for t in self.qkv(x).chunk(3, -1))
    weights = (rotate(q) @ rotate(k).transpose(-1, -2) * size**-0.5).softmax(-1)
    return self.proj(self.norm((weights @ v).transpose(1, 2).reshape(batch, tokens, width)))


def halve(model: onnx.ModelProto) -> None:
    """Stores the weights as float16 and casts them back when the model loads: half the size, and
    the graph still runs in float32, so every device computes the same numbers."""
    stored, casts = [], []
    for tensor in model.graph.initializer:
        values = numpy_helper.to_array(tensor)
        if values.dtype == np.float32 and values.size > 1024:
            half = numpy_helper.from_array(values.astype(np.float16), f"{tensor.name}_f16")
            stored.append(half)
            casts.append(helper.make_node("Cast", [half.name], [tensor.name], to=TensorProto.FLOAT))
        else:
            stored.append(tensor)
    nodes = [*casts, *model.graph.node]
    del model.graph.initializer[:], model.graph.node[:]
    model.graph.initializer.extend(stored)
    model.graph.node.extend(nodes)


def strip(model: onnx.ModelProto) -> None:
    """Drops the exporter's notes, which hold paths of this machine and change between runs."""
    for node in model.graph.node:
        node.doc_string = ""
        del node.metadata_props[:]
    for value in (*model.graph.value_info, *model.graph.input, *model.graph.output):
        del value.metadata_props[:]
    del model.graph.metadata_props[:], model.metadata_props[:]


def cosines(a: np.ndarray, b: np.ndarray) -> np.ndarray:
    return (a * b).sum(-1) / np.linalg.norm(a, axis=-1) / np.linalg.norm(b, axis=-1)


def export_images(model: torch.nn.Module, path: Path) -> None:
    encoder = Encoder(model.visual).eval()
    pixels = torch.rand(3, 3, SIDE, SIDE, generator=torch.Generator().manual_seed(0))
    with torch.inference_mode():
        expected = encoder(pixels).numpy()
    blocks = [m for m in model.visual.modules() if type(m).__name__ in BLOCKS]
    assert len(blocks) == 12, f"timm changed its attention: {len(blocks)} blocks found"
    for block in blocks:
        assert isinstance(block.q_norm, torch.nn.Identity) and not block.rotate_half
        assert isinstance(block.k_norm, torch.nn.Identity)
        block.forward = types.MethodType(attention, block)
    program = torch.onnx.export(
        encoder,
        (pixels[:2],),
        input_names=["pixel_values"],
        output_names=["image_embeds"],
        dynamic_shapes={"pixel_values": {0: torch.export.Dim("batch", min=1, max=64)}},
        opset_version=20,
        dynamo=True,
    )
    exported = program.model_proto
    halve(exported)
    strip(exported)
    onnx.checker.check_model(exported)
    path.write_bytes(exported.SerializeToString(deterministic=True))
    session = onnxruntime.InferenceSession(path, providers=["CPUExecutionProvider"])
    [got] = session.run(None, {"pixel_values": pixels.numpy()})
    assert cosines(expected, got).min() > 0.99999, "the ONNX file does not match the checkpoint"


def export_prompts(model: torch.nn.Module, path: Path) -> None:
    texts = [text for group in prompts.PROMPTS.values() for text in group]
    tokens = open_clip.get_tokenizer("PE-Core-T-16-384")(texts)
    with torch.inference_mode():
        vectors = torch.nn.functional.normalize(model.encode_text(tokens), dim=-1).numpy()
    stored = {
        "version": prompts.VERSION,
        "model": pe_core.MODEL_ID,
        "encoding": "base64 of 512 little-endian float32, L2-normalized",
        "prompts": {
            text: base64.b64encode(vector.astype("<f4").tobytes()).decode()
            for text, vector in zip(texts, vectors, strict=True)
        },
    }
    path.write_text(json.dumps(stored, indent=1) + "\n")


def main() -> None:
    weights = hf_hub_download(REPOSITORY, "open_clip_model.safetensors", revision=REVISION)
    model = open_clip.create_model(
        "PE-Core-T-16-384", pretrained=weights, force_image_size=SIDE
    ).eval()
    assert abs(model.logit_scale.exp().item() - pe_core.LOGIT_SCALE) < 0.01
    export_prompts(model, prompts.EMBEDDINGS)
    pe_core.MODEL.parent.mkdir(parents=True, exist_ok=True)
    export_images(model, pe_core.MODEL)


if __name__ == "__main__":
    main()

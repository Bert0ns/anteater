# /// script
# requires-python = ">=3.12,<3.13"
# dependencies = [
#     "numpy==2.5.5",
#     "onnx==1.24.0",
#     "onnxruntime==1.31.0",
#     "onnxscript==0.7.2",
#     "open_clip_torch==4.3.0",
#     "huggingface-hub==2.8.0",
#     "pillow-heif==1.9.0",
#     "timm==1.0.32",
#     "tokenizers==0.23.3",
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
"""Study text search with PE-Core-T16's text encoder (issue 677, docs/design.md 5).

    cd lab && uv run scripts/study_text_search.py

It exports the text encoder to ONNX in several sizes, times a query on this computer's CPU, and
searches public photos with the QUERIES below in English and Italian, through the app's own image
encoder and preprocessing. The photos and their human-checked labels are Open Images V7's
validation and test sets (photos CC BY 2.0, labels CC BY 4.0). Most of the library is picked to
match a query, so it holds far more matches than a phone would, which raises the precision. A photo
nobody checked for a label counts as a miss, which lowers it. The thinned libraries, with only a few
matches left for each query, show how much the first one matters.

Everything it downloads or makes (about 3 GB) stays in data/text_search/, which git ignores. It has
an environment of its own, as convert_pe_core.py does, and ONNX Runtime at the app's version. The
first run took over 20 minutes on a busy desktop. Later ones reuse its files and take a few:
delete the folder after changing the queries, the models or the fit.
"""

import csv
import hashlib
import json
import multiprocessing
import re
import sys
import time
import urllib.request
import xml.etree.ElementTree as ET
import zipfile
import zlib
from collections import Counter, defaultdict
from collections.abc import Mapping
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))

DATA = Path(__file__).resolve().parents[1] / "data" / "text_search"
PHOTOS_PER_QUERY = 40
LIBRARY = 5000
TOP = 10
SHA256 = {
    "classes.csv": "84a4373a0efb7fd6d93fe19b0e7ceb6c1b855c233d13b9b78a9a33655c9fdce3",
    "labels_val.csv": "92ddbdfceb3626e044df5e89100b24f6c22a79c1888a4bddd00a6f231d86d56a",
    "labels_test.csv": "917d3ca8c0a2e09d652fb3148e9264df6117bfcaccf425a60a29b23269487953",
    "ita-eng.tar.xz": "a13d3d8468f8daee1a371d0022eb8e4054e595a8405fe28b7030ddf153fda284",
    "coco.zip": "113a836d90195ee1f884e704da6304dfaaecff1f023f49b6ca93c4aaae470268",
}

QUERIES = [
    # English, Italian, Open Images labels: "A|B" is either, "A+B" is both.
    ("receipt", "scontrino", "Receipt"),
    ("whiteboard", "lavagna", "Whiteboard|Blackboard"),
    ("beach", "spiaggia", "Beach"),
    ("document", "documento", "Document"),
    ("identity card", "carta d'identità", "Identity document"),
    ("passport", "passaporto", "Passport"),
    ("ticket", "biglietto", "Ticket"),
    ("menu", "menù", "Menu"),
    ("map", "mappa", "Map"),
    ("newspaper", "giornale", "Newspaper"),
    ("handwriting", "scrittura a mano", "Handwriting"),
    ("barcode", "codice a barre", "Barcode"),
    ("screenshot", "schermata", "Screenshot"),
    ("poster", "manifesto", "Poster"),
    ("book", "libro", "Book"),
    ("road sign", "cartello stradale", "Traffic sign|Street sign|Stop sign"),
    ("dog", "cane", "Dog"),
    ("cat", "gatto", "Cat"),
    ("horse", "cavallo", "Horse"),
    ("bird", "uccello", "Bird"),
    ("sheep", "pecora", "Sheep"),
    ("car", "macchina", "Car"),
    ("motorcycle", "moto", "Motorcycle"),
    ("bicycle", "bicicletta", "Bicycle"),
    ("train", "treno", "Train"),
    ("airplane", "aereo", "Airplane"),
    ("boat", "barca", "Boat"),
    ("bus", "autobus", "Bus"),
    ("snow", "neve", "Snow"),
    ("mountain", "montagna", "Mountain"),
    ("lake", "lago", "Lake"),
    ("sea", "mare", "Sea"),
    ("waterfall", "cascata", "Waterfall"),
    ("forest", "bosco", "Forest"),
    ("desert", "deserto", "Desert"),
    ("sunset", "tramonto", "Sunset"),
    ("rainbow", "arcobaleno", "Rainbow"),
    ("fireworks", "fuochi d'artificio", "Fireworks"),
    ("rain", "pioggia", "Rain"),
    ("bridge", "ponte", "Bridge (structure)"),
    ("church", "chiesa", "Church"),
    ("castle", "castello", "Castle"),
    ("swimming pool", "piscina", "Swimming pool"),
    ("garden", "giardino", "Garden"),
    ("kitchen", "cucina", "Kitchen"),
    ("bathroom", "bagno", "Bathroom"),
    ("bed", "letto", "Bed"),
    ("birthday cake", "torta di compleanno", "Birthday cake"),
    ("pizza", "pizza", "Pizza"),
    ("coffee", "caffè", "Coffee (drink)|Coffee cup"),
    ("beer", "birra", "Beer"),
    ("wine", "vino", "Wine"),
    ("wedding", "matrimonio", "Wedding"),
    ("concert", "concerto", "Concert"),
    ("Christmas tree", "albero di Natale", "Christmas tree"),
    ("baby", "neonato", "Baby"),
    ("selfie", "selfie", "Selfie"),
    ("tattoo", "tatuaggio", "Tattoo"),
    ("guitar", "chitarra", "Guitar"),
    ("piano", "pianoforte", "Piano"),
    ("umbrella", "ombrello", "Umbrella"),
    ("shoes", "scarpe", "Shoe"),
    ("computer", "computer", "Computer|Laptop|Desktop computer|Personal computer"),
    ("graffiti", "graffiti", "Graffiti"),
    ("statue", "statua", "Statue"),
    ("flowers", "fiori", "Flower"),
    ("dog in the snow", "cane nella neve", "Dog+Snow"),
    ("car in the snow", "macchina nella neve", "Car+Snow"),
    ("dog on the sofa", "cane sul divano", "Dog+Couch"),
    ("cat on the sofa", "gatto sul divano", "Cat+Couch"),
    ("cat on the bed", "gatto sul letto", "Cat+Bed"),
    ("cat at the window", "gatto alla finestra", "Cat+Window"),
    ("dog in the car", "cane in macchina", "Dog+Car"),
    ("baby in bed", "neonato nel letto", "Baby+Bed"),
    ("baby with toys", "neonato con giocattoli", "Baby+Toy"),
    ("mountain lake", "lago di montagna", "Mountain+Lake"),
    ("snowy mountains", "montagne innevate", "Mountain+Snow"),
    ("palm trees on the beach", "palme sulla spiaggia", "Palm tree+Beach"),
    ("umbrella on the beach", "ombrellone in spiaggia", "Umbrella+Beach"),
    ("boat on a lake", "barca sul lago", "Boat+Lake"),
    ("city at night", "città di notte", "City+Night"),
    ("vase of flowers", "vaso di fiori", "Flower+Vase"),
    ("wedding flowers", "fiori del matrimonio", "Wedding+Flower"),
    ("man with a guitar", "uomo con la chitarra", "Man+Guitar"),
    ("man with a beard", "uomo con la barba", "Man+Beard"),
    ("woman with a hat", "donna con il cappello", "Woman+Hat"),
    ("woman with glasses", "donna con gli occhiali", "Woman+Glasses"),
    ("child in the pool", "bambino in piscina", "Child+Swimming pool"),
]
"""Written before the first run, and not changed after it ("neonato" is closer to "newborn")."""


def matching(labels: str, photos: Mapping[str, set[str]]) -> set[str]:
    """The photos of a query's labels, from the photos of each label."""
    if "+" in labels:
        return set.intersection(*(photos[name] for name in labels.split("+")))
    return set.union(*(photos[name] for name in labels.split("|")))


def precision(scores: np.ndarray, relevant: np.ndarray, top: int = TOP) -> np.ndarray:
    """For each query (row), the share of its `top` best photos that are relevant."""
    best = np.argsort(-scores, axis=1, kind="stable")[:, :top]
    return np.take_along_axis(relevant, best, axis=1).mean(axis=1)


def thinned(scores: np.ndarray, relevant: np.ndarray, keep: int, draws: int = 20) -> float:
    """The mean number of matches in the `TOP` best photos when the library holds at most `keep`
    of each query's matches, picked at random, over `draws` draws."""
    rng = np.random.default_rng(0)
    found = []
    for _ in range(draws):
        order = np.where(relevant, rng.random(relevant.shape), 2).argsort(axis=1).argsort(axis=1)
        left = np.where(relevant & (order >= keep), -np.inf, scores)
        found.append(precision(left, relevant).mean() * TOP)
    return float(np.mean(found))


def f1(scores: np.ndarray, relevant: np.ndarray, cut: float) -> np.ndarray:
    """For each query, the F1 of the photos at or above the cut."""
    shown = scores >= cut
    return 2 * (shown & relevant).sum(1) / (shown.sum(1) + relevant.sum(1))


def best_cuts(scores: np.ndarray, relevant: np.ndarray) -> tuple[float, float, float]:
    """The one cut with the best mean F1 over the queries, that F1, and the mean F1 if every
    query could have its own best cut."""
    cuts = np.linspace(scores.min(), scores.max(), 400)
    table = np.stack([f1(scores, relevant, cut) for cut in cuts])
    best = table.mean(axis=1).argmax()
    return float(cuts[best]), float(table[best].mean()), float(table.max(axis=0).mean())


def translate(query: str, table: Mapping[str, str]) -> str:
    """The query through an Italian to English table: whole, else its longest known runs of
    words. An unknown word stays as it is."""
    words = query.lower().split()
    out = []
    while words:
        for size in range(len(words), 0, -1):
            if (known := table.get(" ".join(words[:size]))) is not None:
                break
        out.append(words[0] if known is None else known)
        del words[: 1 if known is None else size]
    return " ".join(out)


def download(url: str, path: Path) -> Path:
    if not path.exists():
        path.parent.mkdir(parents=True, exist_ok=True)
        partial = path.with_name(path.name + ".part")
        urllib.request.urlretrieve(url, partial)
        partial.replace(path)
    return path


def open_images() -> tuple[list[Path], dict[str, set[str]], int]:
    """The library to search, the photos a person confirmed for each label, and how many of the
    library were picked because they match a query."""
    from anteater_lab import models

    base = "https://storage.googleapis.com/openimages/v7/oidv7-"
    with models.fetch(
        f"{base}class-descriptions.csv", SHA256["classes.csv"], DATA / "classes.csv"
    ).open() as file:
        names = {row["LabelName"]: row["DisplayName"] for row in csv.DictReader(file)}
    photos, folder = defaultdict(set), {}
    for short, name in (("val", "validation"), ("test", "test")):
        url = f"{base}{short}-annotations-human-imagelabels.csv"
        path = DATA / f"labels_{short}.csv"
        with models.fetch(url, SHA256[path.name], path).open() as file:
            for row in csv.DictReader(file):
                folder[row["ImageID"]] = name
                if float(row["Confidence"]) == 1:
                    photos[names.get(row["LabelName"], "")].add(row["ImageID"])

    def shuffled(ids):
        return sorted(ids, key=lambda i: hashlib.sha256(i.encode()).digest())

    chosen = {}
    for _, _, labels in QUERIES:
        chosen |= dict.fromkeys(shuffled(matching(labels, photos))[:PHOTOS_PER_QUERY])
    picked = len(chosen)
    for image in shuffled(folder):
        if len(chosen) >= LIBRARY:
            break
        chosen.setdefault(image)
    bucket = "https://open-images-dataset.s3.amazonaws.com"
    with ThreadPoolExecutor(32) as pool:
        paths = pool.map(
            lambda i: download(f"{bucket}/{folder[i]}/{i}.jpg", DATA / "photos" / f"{i}.jpg"),
            chosen,
        )
        return list(paths), photos, picked


def in_batches(function, items, size: int) -> np.ndarray:
    """`function` over batches of `items`, four at a time. The sessions behind it have one thread
    each: ONNX Runtime's own threads were slower than this on a computer busy with other work."""
    with ThreadPoolExecutor(4) as pool:
        parts = pool.map(function, (items[i : i + size] for i in range(0, len(items), size)))
        return np.concatenate(list(parts))


def embed_photos(paths: list[Path]) -> np.ndarray:
    from anteater_lab import models, pe_core
    from anteater_lab.runtime import OnnxRuntime

    stored = DATA / "photos.npz"
    names = [path.stem for path in paths]
    if stored.exists():
        with np.load(stored) as file:
            if file["names"].tolist() == names:
                return file["vectors"]
    file = models.fetch(pe_core._URL, pe_core._SHA256, pe_core.MODEL)
    vectors = in_batches(pe_core.PeCore(OnnxRuntime(file, threads=1)).embed_images, paths, 32)
    np.savez(stored, names=names, vectors=vectors)
    return vectors


def store_int8(model) -> None:
    """Stores the weights as int8 with a scale for each row, and turns them back into float32
    when the model loads, as convert_pe_core.halve does with float16. With DequantizeLinear in
    place of Cast and Mul, ONNX Runtime does it again for every query, at twice the time."""
    from onnx import TensorProto, helper, numpy_helper

    stored, nodes = [], []
    for tensor in model.graph.initializer:
        values = numpy_helper.to_array(tensor)
        if values.dtype != np.float32 or values.ndim != 2 or values.size <= 1024:
            stored.append(tensor)
            continue
        scale = np.maximum(np.abs(values).max(axis=1, keepdims=True), 1e-12) / 127
        rows = np.round(values / scale).astype(np.int8)
        name = tensor.name
        stored.append(numpy_helper.from_array(rows, f"{name}_i8"))
        stored.append(numpy_helper.from_array(scale, f"{name}_scale"))
        nodes.append(helper.make_node("Cast", [f"{name}_i8"], [f"{name}_f"], to=TensorProto.FLOAT))
        nodes.append(helper.make_node("Mul", [f"{name}_f", f"{name}_scale"], [name]))
    nodes += model.graph.node
    del model.graph.initializer[:], model.graph.node[:]
    model.graph.initializer.extend(stored)
    model.graph.node.extend(nodes)


def export_text(model, tokens) -> dict[str, Path]:
    """The text encoder as ONNX in every size studied."""
    import onnx
    import torch
    from convert_pe_core import halve, strip
    from onnxruntime.quantization import QuantType, quantize_dynamic
    from onnxruntime.quantization.shape_inference import quant_pre_process

    class TextEncoder(torch.nn.Module):
        def __init__(self) -> None:
            super().__init__()
            self.clip = model

        def forward(self, tokens):
            return self.clip.encode_text(tokens)

    names = ("float32", "float16", "int8 stored", "int8 dynamic")
    files = {name: DATA / f"text_{name.replace(' ', '_')}.onnx" for name in names}
    if all(path.exists() for path in files.values()):
        return files
    exported = torch.onnx.export(
        TextEncoder().eval(),
        (tokens[:2],),
        input_names=["tokens"],
        output_names=["text_embeds"],
        dynamic_shapes={"tokens": {0: torch.export.Dim("batch", min=1, max=512)}},
        opset_version=20,
        dynamo=True,
    ).model_proto
    strip(exported)
    onnx.save(exported, files["float32"])
    for name, change in (("float16", halve), ("int8 stored", store_int8)):
        smaller = onnx.load(files["float32"])
        change(smaller)
        onnx.checker.check_model(smaller)
        onnx.save(smaller, files[name])
    # Folds the split of the attention weights, which would otherwise stay float32.
    folded = DATA / "text_folded.onnx"
    quant_pre_process(files["float32"], folded, skip_symbolic_shape=True)
    quantize_dynamic(
        folded,
        files["int8 dynamic"],
        op_types_to_quantize=["MatMul", "Gather", "Gemm"],
        per_channel=True,
        weight_type=QuantType.QInt8,
    )
    return files


def session(path: Path, threads: int = 1):
    import onnxruntime

    options = onnxruntime.SessionOptions()
    options.intra_op_num_threads = threads
    return onnxruntime.InferenceSession(path, options, providers=["CPUExecutionProvider"])


def unit(vectors: np.ndarray) -> np.ndarray:
    return vectors / np.linalg.norm(vectors, axis=-1, keepdims=True)


def run(encoder, tokens: np.ndarray) -> np.ndarray:
    return unit(in_batches(lambda x: encoder.run(None, {"tokens": x})[0], tokens, 64))


def timing(path: Path, tokens: np.ndarray, threads: int) -> tuple[float, float, float]:
    """Seconds to load, median ms for one query, and MB of memory the loaded model takes. Runs in
    a process of its own, so nothing else is in the memory it reads."""

    def resident() -> float:
        return (
            int(re.search(r"VmRSS:\s+(\d+)", Path("/proc/self/status").read_text())[1]) * 1024 / 1e6
        )

    import onnxruntime  # noqa: F401  its own memory is not the model's

    before, start = resident(), time.perf_counter()
    encoder = session(path, threads)
    loaded, times = time.perf_counter() - start, []
    for row in np.concatenate([tokens[:10], tokens]):
        start = time.perf_counter()
        encoder.run(None, {"tokens": row[None]})
        times.append(time.perf_counter() - start)
    return loaded, float(np.median(times[10:]) * 1e3), resident() - before


def free_dictionary() -> dict[str, str]:
    """FreeDict's Italian to English words (WikDict, CC BY-SA 4.0), first translation each."""
    import tarfile

    from anteater_lab import models

    url = (
        "https://download.freedict.org/dictionaries/ita-eng/2026.12.07"
        "/freedict-ita-eng-2026.12.07.src.tar.xz"
    )
    table = {}
    tei = "{http://www.tei-c.org/ns/1.0}"
    with tarfile.open(
        models.fetch(url, SHA256["ita-eng.tar.xz"], DATA / "ita-eng.tar.xz")
    ) as archive:
        for entry in ET.parse(archive.extractfile("ita-eng/ita-eng.tei")).iter(f"{tei}entry"):
            word, meaning = entry.find(f".//{tei}orth"), entry.find(f".//{tei}quote")
            if word is not None and meaning is not None and word.text and meaning.text:
                table.setdefault(word.text.lower(), meaning.text)
    return table


def multilingual_file(name: str) -> Path:
    from huggingface_hub import hf_hub_download

    repository = "sentence-transformers/clip-ViT-B-32-multilingual-v1"
    revision = "58edf8cada9e398793dca955574a48cbb7f18be2"
    return Path(hf_hub_download(repository, name, revision=revision, cache_dir=DATA / "hub"))


def multilingual(texts: list[str]) -> np.ndarray:
    """Sentence embeddings of a multilingual DistilBERT (Apache 2.0), as int8."""
    from tokenizers import Tokenizer

    tokenizer = Tokenizer.from_file(str(multilingual_file("tokenizer.json")))
    tokenizer.enable_truncation(64)
    tokenizer.enable_padding()
    encoder = session(multilingual_file("onnx/model_quint8_avx2.onnx"))

    def embed(texts):
        batch = tokenizer.encode_batch(texts)
        mask = np.array([x.attention_mask for x in batch], dtype=np.int64)
        ids = np.array([x.ids for x in batch], dtype=np.int64)
        states = encoder.run(None, {"input_ids": ids, "attention_mask": mask})[0]
        return (states * mask[..., None]).sum(1) / mask.sum(1, keepdims=True)

    return unit(in_batches(embed, texts, 64))


def fit_multilingual(embed, english: list[str], italian: list[str]) -> dict[str, np.ndarray]:
    """Moves the multilingual encoder into PE-Core's space with one matrix, fitted on English text
    only: COCO's captions (CC BY 4.0) and Open Images' label names, without the queries."""
    stored = DATA / "multilingual.npz"
    if not stored.exists():
        from anteater_lab import models

        # COCO's own host has no HTTPS. This is the bucket behind it.
        url = (
            "https://s3.amazonaws.com/images.cocodataset.org"
            "/annotations/annotations_trainval2017.zip"
        )
        file = models.fetch(url, SHA256["coco.zip"], DATA / "coco.zip")
        with zipfile.ZipFile(file) as archive:
            captions = json.loads(archive.read("annotations/captions_train2017.json"))[
                "annotations"
            ]
        with (DATA / "classes.csv").open() as file:
            labels = {row["DisplayName"].lower() for row in csv.DictReader(file)}
        asked = {text.lower() for text in english}
        texts = [x["caption"] for x in captions[::30]] + sorted(labels - asked)
        source, target = multilingual(texts), embed(texts)
        middle = source.mean(0), target.mean(0)
        source, target = source - middle[0], target - middle[1]
        square = source.T @ source
        ridge = 1e-3 * np.trace(square) / len(square) * np.eye(len(square))
        matrix = np.linalg.solve(square + ridge, source.T @ target)
        np.savez(stored, matrix=matrix, before=middle[0], after=middle[1])
    fit = np.load(stored)

    def move(texts):
        return unit((multilingual(texts) - fit["before"]) @ fit["matrix"] + fit["after"])

    return {"en": move(english), "it": move(italian)}


def main() -> None:
    import onnx
    import open_clip
    import torch
    from convert_pe_core import REPOSITORY, REVISION, SIDE, cosines
    from huggingface_hub import hf_hub_download

    DATA.mkdir(parents=True, exist_ok=True)
    lines = []

    def say(text: str = "") -> None:
        print(text, flush=True)
        lines.append(text)

    weights = hf_hub_download(REPOSITORY, "open_clip_model.safetensors", revision=REVISION)
    model = open_clip.create_model("PE-Core-T-16-384", pretrained=weights, force_image_size=SIDE)
    model = model.eval()
    tokenizer = open_clip.get_tokenizer("PE-Core-T-16-384")
    english, italian = [q[0] for q in QUERIES], [q[1] for q in QUERIES]
    tokens = tokenizer(english + italian)
    with torch.inference_mode():
        expected = model.encode_text(tokens).numpy()
    files = export_text(model, tokens)

    def deflated(data: bytes) -> float:
        return len(zlib.compress(data)) / 1e6  # the build deflates the models in the APK

    merges = Path(hf_hub_download(REPOSITORY, "merges.txt", revision=REVISION)).read_bytes()
    say(f"tokenizer merges: {len(merges) / 1e6:.2f} MB, {deflated(merges):.2f} MB in the APK")
    say(f"{'text encoder':<13} {'MB':>6} {'in APK':>7} {'min cos':>8} {'mean cos':>8}")
    for name, path in files.items():
        data = path.read_bytes()
        cos = cosines(expected, run(session(path), tokens.numpy()))
        say(
            f"{name:<13} {len(data) / 1e6:>6.1f} {deflated(data):>7.1f}"
            f" {cos.min():>8.5f} {cos.mean():>8.5f}"
        )
    for name in ("float16", "int8 stored", "int8 dynamic"):
        graph = onnx.load(files[name])
        domains = {x.domain or "ai.onnx": x.version for x in graph.opset_import}
        say(f"{name} operators, {domains}: {dict(Counter(n.op_type for n in graph.graph.node))}")

    say(f"\n{'this CPU':<13} {'threads':>7} {'load s':>7} {'ms/query':>8} {'memory MB':>9}")
    for name, path in files.items():
        for threads in (1, 4):
            with multiprocessing.get_context("spawn").Pool(1) as pool:
                load, ms, memory = pool.apply(timing, (path, tokens.numpy(), threads))
            say(f"{name:<13} {threads:>7} {load:>7.2f} {ms:>8.2f} {memory:>9.0f}")
    start = time.perf_counter()
    for text in english + italian:
        tokenizer([text])
    say(f"tokenizing (Python): {(time.perf_counter() - start) / len(tokens) * 1e3:.2f} ms")

    paths, photos, picked = open_images()
    vectors = embed_photos(paths)
    names = np.array([path.stem for path in paths])
    relevant = np.stack([np.isin(names, list(matching(q[2], photos))) for q in QUERIES])
    single = np.array(["+" not in q[2] for q in QUERIES])
    say(
        f"\n{len(names)} photos, {picked} picked to match a query,"
        f" {single.sum()} one-thing queries, {(~single).sum()} two-thing queries;"
        f" photos per query: median {np.median(relevant.sum(1)):.0f},"
        f" from {relevant.sum(1).min()} to {relevant.sum(1).max()}"
    )

    encoder = session(files["float32"])

    def embed(texts, by=encoder):
        return run(by, tokenizer(texts).numpy())

    table = free_dictionary()
    translated = [translate(text, table) for text in italian]
    mapped = fit_multilingual(embed, english, italian)
    small = {name: session(files[name]) for name in ("float16", "int8 stored", "int8 dynamic")}

    def words(texts):
        return unit(np.stack([embed(text.split()).mean(0) for text in texts]))

    results = {
        "English": embed(english),
        **{f"English, {name}": embed(english, by) for name, by in small.items()},
        "English, 'a photo of ...'": embed([f"a photo of {x}" for x in english]),
        "English, mean of its words": words(english),
        "Italian": embed(italian),
        **{f"Italian, {name}": embed(italian, by) for name, by in small.items()},
        "Italian, 'a photo of ...'": embed([f"a photo of {x}" for x in italian]),
        "Italian, FreeDict table": embed(translated),
        "Italian + FreeDict, averaged": unit(embed(italian) + embed(translated)),
        "English, multilingual": mapped["en"],
        "Italian, multilingual": mapped["it"],
    }
    say(f"\n{'precision@10':<28} {'all':>5} {'one':>5} {'two':>5} {'none in 10':>10}")
    for name, queries in results.items():
        p = precision(queries @ vectors.T, relevant)
        say(
            f"{name:<28} {p.mean():>5.2f} {p[single].mean():>5.2f} {p[~single].mean():>5.2f}"
            f" {(p == 0).sum():>10}"
        )
    chance = relevant.mean()
    p_en, p_it = (precision(results[x] @ vectors.T, relevant) for x in ("English", "Italian"))
    gaps = np.random.default_rng(0).choice(p_en - p_it, (10_000, len(p_en))).mean(1)
    low, high = np.percentile(gaps, [2.5, 97.5])
    say(f"chance {chance:.3f}; English minus Italian, 95% interval {low:.2f} to {high:.2f}")
    say("matches in the first 10, when the library keeps only some of each query's matches:")
    for name in (
        "English",
        "Italian",
        "Italian + FreeDict, averaged",
        "Italian, multilingual",
    ):
        found = [thinned(results[name] @ vectors.T, relevant, keep) for keep in (20, 10, 5)]
        say("{:<28} of 20: {:.1f}  of 10: {:.1f}  of 5: {:.1f}".format(name, *found))
    encoder_file = multilingual_file("onnx/model_quint8_avx2.onnx").read_bytes()
    say(f"multilingual: {len(encoder_file) / 1e6:.1f} MB, {deflated(encoder_file):.1f} in APK")
    packed = json.dumps(table, ensure_ascii=False).encode()
    say(f"FreeDict: {len(table)} words, {len(packed) / 1e6:.2f} MB, {deflated(packed):.2f} in APK")

    say(f"\n{'one cut':<28} {'cut':>6} {'F1':>5} {'own cut':>8} {'precision':>9} {'recall':>7}")
    for name in ("English", "Italian"):
        cosine = results[name] @ vectors.T
        relative = (cosine - cosine.mean(1, keepdims=True)) / cosine.std(1, keepdims=True)
        for kind, scores in (("cosine", cosine), ("deviations above mean", relative)):
            cut, one, own = best_cuts(scores, relevant)
            shown = scores >= cut
            hit = (shown & relevant).sum(1)
            say(
                f"{name + ', ' + kind:<28} {cut:>6.3f} {one:>5.2f} {own:>8.2f}"
                f" {(hit / np.maximum(shown.sum(1), 1)).mean():>9.2f}"
                f" {(hit / relevant.sum(1)).mean():>7.2f}"
                f"  shown: median {np.median(shown.sum(1)):.0f}, {shown.sum(1).min()} to"
                f" {shown.sum(1).max()}"
            )
    cosine = results["English"] @ vectors.T
    low, middle, high = np.percentile(cosine[relevant], [5, 50, 95])
    say(f"English cosines of matches: median {middle:.3f}, 5% to 95% {low:.3f} to {high:.3f}")
    middle, high, top = np.percentile(cosine[~relevant], [50, 95, 99])
    say(f"English cosines of the rest: median {middle:.3f}, 95% {high:.3f}, 99% {top:.3f}")
    best = cosine.max(1)
    # Not a clean test: some of the photos left are matches nobody labeled.
    absent = np.where(relevant, -1, cosine).max(1)
    say(f"best cosine per query: {best.min():.3f} to {best.max():.3f}")
    say(
        "best cosine once the query's photos are taken out:"
        f" {absent.min():.3f} to {absent.max():.3f};"
        f" a query with photos beats one without {(best[:, None] > absent).mean():.0%} of the time"
    )

    say(f"\n{'English':<24} {'P@10':>4}  {'Italian':<24} {'P@10':>4}  {'by FreeDict':<28} P@10")
    p_table = precision(results["Italian, FreeDict table"] @ vectors.T, relevant)
    for row in zip(english, p_en, italian, p_it, translated, p_table, strict=True):
        say("{:<24} {:>4.1f}  {:<24} {:>4.1f}  {:<28} {:>4.1f}".format(*row))
    (DATA / "report.txt").write_text("\n".join(lines) + "\n")


if __name__ == "__main__":
    main()

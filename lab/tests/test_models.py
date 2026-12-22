import hashlib

import pytest

from anteater_lab import models

URL = "https://example.com/model.onnx"


def test_a_file_with_a_wrong_checksum_is_rejected(tmp_path, monkeypatch):
    monkeypatch.setattr(
        models.urllib.request, "urlretrieve", lambda _, path: path.write_bytes(b"not the model")
    )

    with pytest.raises(RuntimeError, match="SHA-256"):
        models.fetch(URL, "0" * 64, tmp_path / "model.onnx")

    assert list(tmp_path.iterdir()) == []


def test_a_file_is_downloaded_once(tmp_path, monkeypatch):
    content = b"model"
    downloads = []

    def download(url, path):
        downloads.append(url)
        path.write_bytes(content)

    monkeypatch.setattr(models.urllib.request, "urlretrieve", download)
    digest = hashlib.sha256(content).hexdigest()

    for _ in range(2):
        assert models.fetch(URL, digest, tmp_path / "model.onnx").read_bytes() == content
    assert downloads == [URL]


def test_a_file_of_another_version_is_neither_used_nor_overwritten(tmp_path):
    path = tmp_path / "model.onnx"
    path.write_bytes(b"old model")

    with pytest.raises(RuntimeError, match="Delete it"):
        models.fetch(URL, "0" * 64, path)

    assert path.read_bytes() == b"old model"

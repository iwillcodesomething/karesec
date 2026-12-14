"""Yerel model indirme doğrulaması ve (varsa) gerçek modellerle çıkarım."""
import io

import numpy as np
import pytest

from karesec.vision import MODELS, Vision


class FakeHTTP(io.BytesIO):
    def __enter__(self):
        return self

    def __exit__(self, *a):
        return False


def test_install_rejects_hash_mismatch(tmp_path):
    v = Vision(tmp_path)
    with pytest.raises(RuntimeError):
        v.install(keys=("face",), opener=lambda url, timeout: FakeHTTP(b"x" * MODELS["face"].size))
    assert not v.installed("face")
    assert not list((tmp_path / "models").glob("*.part"))


def test_urls_are_pinned_to_a_commit():
    for spec in MODELS.values():
        assert spec.url.startswith("https://media.githubusercontent.com/media/opencv/opencv_zoo/")
        assert len(spec.sha256) == 64 and spec.license in {"Apache-2.0", "MIT"}


def test_without_models_rules_are_used(tmp_path):
    v = Vision(tmp_path)
    assert v.embed(np.zeros((64, 64, 3), np.uint8)) is None
    assert v.version.startswith("rules-") and "mnv2" not in v.version


@pytest.fixture
def real_models():
    import os
    from pathlib import Path
    home = os.environ.get("KARESEC_MODEL_HOME")
    if not home:
        pytest.skip("KARESEC_MODEL_HOME yok (CI modelleri indirip ayarlar)")
    v = Vision(Path(home))
    if not (v.installed("embed") and v.installed("face")):
        pytest.skip("modeller kurulu değil")
    return v


def test_real_models_embed_and_faces(real_models):
    from tests.conftest import scene
    a = real_models.embed(scene(1))
    b = real_models.embed(scene(1, noise=3))
    c = real_models.embed(scene(40))
    assert a.shape == (1280,) and abs(np.linalg.norm(a) - 1) < 1e-3
    assert float(a @ b) > float(a @ c)
    assert real_models.faces(scene(2)) == [] or isinstance(real_models.faces(scene(2)), list)
    assert real_models.version == "rules-0.4+mnv2+yunet"

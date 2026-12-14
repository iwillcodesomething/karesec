"""Google Fotoğraflar adaptörünün çevrimdışı test edilebilen parçaları.

Bu testler canlı Google entegrasyonunun kanıtı DEĞİLDİR (bkz. docs/STATUS.md).
"""
import pytest

from karesec.adapters.base import AccessBlocked, BadImage, Candidate, TransientError
from karesec.adapters.google_photos import GooglePhotos, candidate_id, clean_source, date_from_label, image_url, photo_key
from karesec.adapters.probe import mask_path, mask_text, summarize


def test_photo_key_same_across_sources():
    a = photo_key("https://photos.google.com/photo/AF1QipABCDEFGH123")
    b = photo_key("https://photos.google.com/album/XYZ/photo/AF1QipABCDEFGH123")
    assert a == b == "AF1QipABCDEFGH123"
    assert photo_key("https://evil.example/photo/AF1QipABCDEFGH123") is None
    assert photo_key("http://photos.google.com/photo/AF1QipABCDEFGH123") is None
    assert len(candidate_id(a)) == 32


def test_image_url_host_check_and_clean_source():
    assert image_url("https://lh3.googleusercontent.com/abc=w400")
    assert not image_url("https://googleusercontent.com.evil.example/abc")
    assert not image_url("http://lh3.googleusercontent.com/abc")
    assert clean_source("https://photos.google.com/photo/K?authuser=1#x") == "https://photos.google.com/photo/K"


@pytest.mark.parametrize("label,expected", [
    ("Photo - Landscape - Dec 9, 2026, 3:04:05 PM", "2026-12-09"),
    ("Fotoğraf - Yatay - 9 Ara 2026 15:04:05", "2026-12-09"),
    ("Fotoğraf - 31 Şubat 2026", None),
    ("Photo - Dec 9", None),
    (None, None),
])
def test_date_from_label_requires_full_date(label, expected):
    assert date_from_label(label) == expected


def test_probe_masks_private_text_and_paths():
    assert mask_text("Ahmet ile İzmir 2026 Ara") == "aaaaa aaa aaaaa 9999 ara"
    assert mask_path("https://photos.google.com/album/AF1QipXYZ/photo/AF1QipK") == "/album/{id}/photo/{id}"
    assert mask_path("https://lh3.googleusercontent.com/x") == "(dış bağlantı)"
    raw = {"cards": [{"href": "https://photos.google.com/photo/AF1QipSECRET1", "img": "https://lh3.googleusercontent.com/SECRET=w300",
                      "nw": 300, "nh": 200, "time": False, "label": "Photo - Ahmet - Dec 9, 2026"}],
           "links": [{"href": "https://photos.google.com/u/0/album/AF1QipSECRET2", "text": "Tatil Bodrum"}]}
    out = repr(summarize(raw, "ana_sayfa"))
    assert "SECRET" not in out and "Ahmet" not in out and "Bodrum" not in out
    assert "etiketten_tarih_cikarilabilen': 1" in out


class FakeResponse:
    def __init__(self, status, ctype="image/jpeg", body=b"\xff\xd8data"):
        self.status, self.headers, self._body = status, {"content-type": ctype}, body

    def body(self):
        return self._body

    def dispose(self):
        pass


class FakeRequest:
    def __init__(self, response):
        self.response, self.urls = response, []

    def get(self, url, timeout, max_redirects):
        assert max_redirects == 0
        self.urls.append(url)
        return self.response


class FakeContext:
    def __init__(self, response):
        self.request = FakeRequest(response)


def adapter_with(response):
    g = GooglePhotos(root=None)
    g.context = FakeContext(response)
    g.connect = lambda: None
    return g


CAND = Candidate(id="x", source="https://photos.google.com/photo/AF1QipAAAAAAAA", scope="recent",
                 preview_url="https://lh3.googleusercontent.com/abc=w400")


@pytest.mark.parametrize("status,exc,code", [
    (401, AccessBlocked, "login_required"), (403, AccessBlocked, "forbidden"),
    (429, AccessBlocked, "rate_limited"), (503, TransientError, None), (302, BadImage, None)])
def test_download_status_mapping(status, exc, code):
    with pytest.raises(exc) as info:
        adapter_with(FakeResponse(status)).download(CAND)
    if code:
        assert info.value.code == code


def test_download_rejects_non_image_and_foreign_hosts():
    with pytest.raises(BadImage):
        adapter_with(FakeResponse(200, "text/html")).download(CAND)
    g = adapter_with(FakeResponse(200))
    bad = Candidate(id="y", source=CAND.source, scope="recent", preview_url="https://example.com/a.jpg")
    with pytest.raises(BadImage):
        g.download(bad)
    assert g.context.request.urls == []
    assert adapter_with(FakeResponse(200)).download(CAND) == b"\xff\xd8data"


def test_adapter_has_no_write_operations():
    import inspect
    from karesec.adapters import google_photos
    src = inspect.getsource(google_photos).lower()
    for word in ("delete", "trash", "remove(", "upload", ".post(", ".put(", "batchmodify"):
        assert word not in src, word

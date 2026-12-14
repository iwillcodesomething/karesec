"""Önbellek sınırı, yeniden kullanım, şema geçişi."""
import sqlite3

import pytest

from karesec.adapters.base import BadImage
from karesec.adapters.base import Candidate
from karesec.store import Store
from tests.conftest import jpeg, scene


def register(s, cid):
    s.register(Candidate(id=cid, source=f"https://photos.google.com/photo/{cid}", scope="recent"))


def test_cache_lru_respects_disk_limit(tmp_path):
    data = jpeg(scene(1, size=(600, 450)))
    s = Store(tmp_path, cache_limit=len(data) * 3 + 10)
    for i in range(6):
        register(s, f"id{i}")
        s.save_image(f"id{i}", "preview", data)
    usage = s.cache_usage()
    assert usage["bytes"] <= s.limit and usage["files"] == 3
    assert s.cached("id5", "preview") and not s.cached("id0", "preview")
    with s.db() as db:
        assert db.execute("SELECT preview_file FROM candidates WHERE id='id0'").fetchone()[0] is None
    assert s.clean(limit=0) == 3 and s.cache_usage()["files"] == 0


def test_corrupt_download_is_not_cached(tmp_path):
    s = Store(tmp_path)
    register(s, "x")
    with pytest.raises(BadImage):
        s.save_image("x", "preview", b"<html>not an image</html>")
    assert s.cached("x", "preview") is None


def test_temporary_url_is_not_stored(tmp_path):
    s = Store(tmp_path)
    s.register(Candidate(id="k", source="https://photos.google.com/photo/AF1Qip", scope="recent",
                         preview_url="https://lh3.googleusercontent.com/secret=w400"))
    with s.db() as db:
        dump = "\n".join(db.iterdump())
    assert "googleusercontent" not in dump


def test_register_keeps_first_known_date(tmp_path):
    s = Store(tmp_path)
    s.register(Candidate(id="a", source="s", scope="recent", taken="2026-11-01", taken_origin="aria_label"))
    s.register(Candidate(id="a", source="s", scope="album:x", taken=None))
    assert s.candidate("a")["taken"] == "2026-11-01"


def test_preferences_reset(tmp_path):
    s = Store(tmp_path)
    register(s, "a")
    s.feedback("a", liked=True, pinned=True)
    s.set_setting("person_url", "https://photos.google.com/search/xyz")
    s.reset_preferences()
    assert not s.pinned_ids() and s.setting("person_url") is None


def test_legacy_v1_database_is_backed_up(tmp_path):
    con = sqlite3.connect(tmp_path / "state.sqlite")
    con.execute("CREATE TABLE items(id TEXT)")
    con.commit()
    con.close()
    Store(tmp_path)
    assert list(tmp_path.glob("state.v1-*.sqlite.bak"))

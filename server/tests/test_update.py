"""Phones learn about a newer app from the server, which reads the CI release."""
import io
import json
import urllib.request

from test_api import client  # noqa: F401 - pytest fixture

SHA = "ab" * 32


def fake(release):
    def urlopen(req, timeout=0):
        if release is None:
            raise OSError("offline")
        assert "releases/tags/android-latest" in req.full_url
        return io.BytesIO(json.dumps(release).encode())
    return urlopen


def test_update_feed(client, monkeypatch):
    monkeypatch.setattr(urllib.request, "urlopen", fake(None))
    assert client.get("/v1/app/latest").json() == {"available": False}
    assert client.get("/v1/app/download", follow_redirects=False).status_code == 404


def test_update_available(client, monkeypatch):
    rel = {"body": f'Built by CI\naman-update: {{"version_code": 2071, "version_name": "2.1.71", "sha256": "{SHA}"}}',
           "published_at": "2026-12-15T10:00:00Z",
           "assets": [{"name": "AmanFamily.apk", "size": 1234, "browser_download_url": "https://example.com/a.apk"}]}
    monkeypatch.setattr(urllib.request, "urlopen", fake(rel))
    d = client.get("/v1/app/latest").json()
    assert d["available"] and d["version_code"] == 2071 and d["sha256"] == SHA and d["size"] == 1234
    assert d["url"] == "/v1/app/download" and "asset" not in d
    r = client.get("/v1/app/download", follow_redirects=False)
    assert r.status_code == 302 and r.headers["location"] == "https://example.com/a.apk"
    # GitHub going away later keeps the last good answer
    monkeypatch.setattr(urllib.request, "urlopen", fake(None))
    assert client.get("/v1/app/latest").json()["version_code"] == 2071


def test_bad_release_is_ignored(client, monkeypatch):
    rel = {"body": 'aman-update: {"version_code": 9, "sha256": "nope"}', "assets": []}
    monkeypatch.setattr(urllib.request, "urlopen", fake(rel))
    assert client.get("/v1/app/latest").json() == {"available": False}


def test_parent_asks_child_phone_to_update(client):
    from test_api import H, add_child, pair, register
    tok = register(client)
    cid = add_child(client, tok)
    dtok = pair(client, tok, cid)["token"]
    assert client.post(f"/v1/children/{cid}/update-app", headers=H(tok)).status_code == 202
    assert client.post(f"/v1/children/{cid}/update-app", headers=H(dtok)).status_code == 403
    other = register(client, email="other@example.com")
    assert client.post(f"/v1/children/{cid}/update-app", headers=H(other)).status_code == 404


def test_local_feed(client, monkeypatch, tmp_path):
    feed = tmp_path / "feed.json"
    monkeypatch.setenv("AMAN_UPDATE_FEED", str(feed))
    assert client.get("/v1/app/latest").json() == {"available": False}
    feed.write_text(json.dumps({"version_code": 5000, "version_name": "x", "sha256": SHA, "size": 3,
                                "asset": "http://10.0.2.2:8766/app.apk"}))
    assert client.get("/v1/app/latest").json()["version_code"] == 5000
    assert client.get("/v1/app/download", follow_redirects=False).headers["location"] == "http://10.0.2.2:8766/app.apk"

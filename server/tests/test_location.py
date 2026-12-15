"""Live location: encrypted on the child's phone, readable only by the family's apps."""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
import chat_crypto as cc  # noqa: E402
from test_api import H, add_child, client, pair, register  # noqa: E402,F401 - pytest fixture
from test_chat import files, join  # noqa: E402,F401


def post_location(client, dtok, cid, payload, reason="auto"):
    rec = client.get("/v1/chat/recipients", params={"conv": "child:" + cid}, headers=H(dtok)).json()["keys"]
    msg = cc.encrypt("loc:" + cid, payload, rec)
    r = client.post("/v1/device/location", json={"header": msg["header"], "body": msg["body"], "keys": msg["keys"],
                                                 "reason": reason}, headers=H(dtok))
    return r


def read(point, key, kid):
    return cc.decrypt({**point, "conv": "loc:" + point["child_id"]}, key, kid)


def test_location_is_end_to_end_encrypted_and_private(client):
    tok = register(client)
    cid = add_child(client, tok)
    dtok = pair(client, tok, cid)["token"]
    # no parent key yet: nobody could read it, so it is refused rather than stored
    ck, kid = join(client, dtok)
    assert post_location(client, dtok, cid, {"lat": 1, "lon": 1, "acc": 1, "t": 0}).status_code == 409
    pk, pid = join(client, tok)

    assert client.get(f"/v1/children/{cid}/policy", headers=H(tok)).json()["policy"]["location"] == \
        {"enabled": True, "interval_minutes": 15}
    r = post_location(client, dtok, cid, {"lat": 41.0082, "lon": 28.9784, "acc": 12, "t": 1})
    assert r.status_code == 201, r.text
    post_location(client, dtok, cid, {"lat": 41.01, "lon": 28.98, "acc": 9, "t": 2}, reason="request")

    latest = client.get("/v1/location/latest", headers=H(tok)).json()["points"]
    assert len(latest) == 1 and latest[0]["device"] and latest[0]["reason"] == "request"
    assert read(latest[0], pk, pid)["lat"] == 41.01
    hist = client.get("/v1/location/history", params={"child_id": cid}, headers=H(tok)).json()["points"]
    assert [read(p, pk, pid)["t"] for p in hist] == [1, 2]

    # the server never holds a readable position
    from sqlalchemy import select
    from sqlalchemy.orm import Session
    from aman.db import LocationPoint
    with Session(client.app.state.engine) as db:
        stored = " ".join(p.body + p.header for p in db.scalars(select(LocationPoint)))
    assert "41.0" not in stored and "28.9" not in stored

    # another family sees nothing
    other = register(client, email="other@example.com")
    join(client, other)
    assert client.get("/v1/location/latest", headers=H(other)).json()["points"] == []
    assert client.get("/v1/location/history", params={"child_id": cid}, headers=H(other)).status_code == 404
    assert client.post("/v1/location/locate", json={"child_id": cid}, headers=H(other)).status_code == 404

    # parents can ask for a fresh position; children cannot
    assert client.post("/v1/location/locate", json={"child_id": cid}, headers=H(tok)).status_code == 202
    assert client.post("/v1/location/locate", json={"child_id": cid}, headers=H(dtok)).status_code == 403

    # safe places: written by a parent, readable by the child's phone, which gets a new version number
    rec = client.get("/v1/chat/recipients", params={"conv": "child:" + cid}, headers=H(tok)).json()["keys"]
    z = cc.encrypt("zones:" + cid, {"zones": [{"id": "z1", "name": "البيت", "lat": 41, "lon": 29, "r": 150}]}, rec)
    assert client.put("/v1/location/zones", json={"child_id": cid, **{k: z[k] for k in ("header", "body", "keys")}},
                      headers=H(dtok)).status_code == 403
    r = client.put("/v1/location/zones", json={"child_id": cid, **{k: z[k] for k in ("header", "body", "keys")}},
                   headers=H(tok))
    assert r.json()["version"] == 1
    assert client.get("/v1/device/state", headers=H(dtok)).json()["zones_version"] == 1
    got = client.get("/v1/location/zones", params={"child_id": cid}, headers=H(dtok)).json()["zones"]
    assert cc.decrypt({**got, "conv": "zones:" + cid}, ck, kid)["zones"][0]["name"] == "البيت"
    assert got["stale"] is False
    join(client, pair(client, tok, cid)["token"])  # a second phone: the places must be saved again for it
    assert client.get("/v1/location/zones", params={"child_id": cid}, headers=H(tok)).json()["zones"]["stale"] is True

    # the phone reports arriving; the parent is alerted without the server learning the place's name
    assert client.post("/v1/device/events", json={"kind": "zone_enter", "detail": "z1"}, headers=H(dtok)).status_code == 204

    # policy can turn sharing off and set the interval
    pol = client.get(f"/v1/children/{cid}/policy", headers=H(tok)).json()["policy"]
    pol["location"] = {"enabled": False, "interval_minutes": 5}
    assert client.put(f"/v1/children/{cid}/policy", json=pol, headers=H(tok)).status_code == 200
    assert client.get("/v1/device/state", headers=H(dtok)).json()["policy"]["location"]["enabled"] is False

    # deleting the child removes their location history
    assert client.delete(f"/v1/children/{cid}", headers=H(tok)).status_code == 204
    with Session(client.app.state.engine) as db:
        assert db.scalars(select(LocationPoint)).all() == []

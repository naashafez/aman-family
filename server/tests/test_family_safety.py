"""New apps wait for a parent, the child's quick check-ins, and ringing a lost phone."""
from test_api import H, add_child, client, pair, register  # noqa: F401 - pytest fixture


def apps(*pkgs):
    return {"apps": [{"package": p, "label": p.split(".")[-1].title()} for p in pkgs]}


def test_new_app_waits_for_a_parent(client):
    tok = register(client)
    cid = add_child(client, tok)
    dtok = pair(client, tok, cid)["token"]
    assert client.put("/v1/device/apps", headers=H(dtok), json=apps("com.a.one")).status_code == 204
    st = client.get("/v1/device/state", headers=H(dtok)).json()
    assert st["policy"]["approve_new_apps"] is True and st["policy"]["pending_apps"] == []  # first list is not "new"
    client.put("/v1/device/apps", headers=H(dtok), json=apps("com.a.one", "com.game.two", "com.chat.three"))
    st = client.get("/v1/device/state", headers=H(dtok)).json()
    assert st["policy"]["pending_apps"] == ["com.chat.three", "com.game.two"]
    ev = [e for e in client.get("/v1/notifications", headers=H(tok)).json()["events"] if e["kind"] == "app_installed"]
    assert ev and all(e["data"]["pending"] for e in ev)

    # a full policy save from a parent app cannot clear the waiting list
    pol = client.get(f"/v1/children/{cid}/policy", headers=H(tok)).json()["policy"]
    pol["pending_apps"] = []
    client.put(f"/v1/children/{cid}/policy", headers=H(tok), json=pol)
    assert len(client.get(f"/v1/children/{cid}/policy", headers=H(tok)).json()["policy"]["pending_apps"]) == 2

    r = client.post(f"/v1/children/{cid}/apps/decision", headers=H(tok), json={"package": "com.game.two", "allow": True})
    assert r.status_code == 200 and r.json()["policy"]["pending_apps"] == ["com.chat.three"]
    r = client.post(f"/v1/children/{cid}/apps/decision", headers=H(tok), json={"package": "com.chat.three", "allow": False})
    pol = r.json()["policy"]
    assert pol["pending_apps"] == [] and {"package": "com.chat.three", "mode": "block", "limit_minutes": None} in pol["app_rules"]
    kinds = [e["kind"] for e in client.get("/v1/notifications", headers=H(tok)).json()["events"]]
    assert "app_allowed" in kinds and "app_blocked" in kinds

    # reinstalling an app the parents already decided about does not ask again
    client.put("/v1/device/apps", headers=H(dtok), json=apps("com.a.one"))
    client.put("/v1/device/apps", headers=H(dtok), json=apps("com.a.one", "com.chat.three"))
    assert client.get("/v1/device/state", headers=H(dtok)).json()["policy"]["pending_apps"] == []

    # parents can turn the approval off
    pol = client.get(f"/v1/children/{cid}/policy", headers=H(tok)).json()["policy"]
    pol["approve_new_apps"] = False
    client.put(f"/v1/children/{cid}/policy", headers=H(tok), json=pol)
    client.put("/v1/device/apps", headers=H(dtok), json=apps("com.a.one", "com.chat.three", "com.new.four"))
    assert client.get("/v1/device/state", headers=H(dtok)).json()["policy"]["pending_apps"] == []


def test_child_checkins_alert_the_parents(client):
    tok = register(client)
    cid = add_child(client, tok)
    dtok = pair(client, tok, cid)["token"]
    for k in ("checkin_ok", "checkin_pickup", "checkin_late"):
        assert client.post("/v1/device/events", headers=H(dtok), json={"kind": k}).status_code == 204
    ev = {e["kind"]: e for e in client.get("/v1/notifications", headers=H(tok)).json()["events"]}
    assert {"checkin_ok", "checkin_pickup", "checkin_late"} <= set(ev)


def test_find_phone_is_for_parents(client):
    tok = register(client)
    cid = add_child(client, tok)
    dtok = pair(client, tok, cid)["token"]
    r = client.post(f"/v1/children/{cid}/find", headers=H(tok), json={})
    assert r.status_code == 202 and r.json() == {"devices": 0}
    assert client.post(f"/v1/children/{cid}/find", headers=H(dtok), json={}).status_code in (401, 403)
    with client.websocket_connect("/v1/calls/ws") as ws:
        ws.send_json({"t": "auth", "token": dtok})
        assert ws.receive_json()["t"] == "ready"
        assert client.post(f"/v1/children/{cid}/find", headers=H(tok), json={}).json() == {"devices": 1}
        assert ws.receive_json() == {"t": "find"}

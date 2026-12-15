"""Stranger protection: unknown calls, trusted contacts and newly installed apps."""
from test_api import H, add_child, client, pair, register  # noqa: F401 - pytest fixture

HEALTH = {"accessibility": True, "usage_access": True, "vpn": True, "device_admin": True}


def alerts(client, tok, kind):
    return [e for e in client.get("/v1/notifications?alerts_only=true", headers=H(tok)).json()["events"] if e["kind"] == kind]


def test_new_apps_alert_and_risky_flag(client):
    tok = register(client)
    cid = add_child(client, tok)
    dtok = pair(client, tok, cid)["token"]
    base = [{"package": "com.school", "label": "School"}]
    assert client.put("/v1/device/apps", headers=H(dtok), json={"apps": base}).status_code == 204
    assert alerts(client, tok, "app_installed") == []  # the first list is not news
    more = base + [{"package": "com.game.fun", "label": "Fun Game"}, {"package": "com.azarlive.android", "label": "Azar"},
                   {"package": "com.android.sys", "label": "Sys", "system": True}]
    client.put("/v1/device/apps", headers=H(dtok), json={"apps": more})
    got = {e["data"]["package"]: e["data"]["risky"] for e in alerts(client, tok, "app_installed")}
    assert got == {"com.game.fun": False, "com.azarlive.android": True}


def test_contacts_policy_and_unknown_call(client):
    tok = register(client)
    cid = add_child(client, tok)
    dtok = pair(client, tok, cid)["token"]
    pol = client.get(f"/v1/children/{cid}", headers=H(tok)).json()["policy"]
    assert pol["contacts"] == {"block_unknown_calls": False, "alert_unknown_calls": True, "trusted": []}
    pol["contacts"] = {"block_unknown_calls": True, "alert_unknown_calls": True,
                       "trusted": [{"name": "Grandma", "number": "+90 555 123 45 67"}]}
    assert client.put(f"/v1/children/{cid}/policy", headers=H(tok), json=pol).status_code == 200
    bad = dict(pol, contacts=dict(pol["contacts"], trusted=[{"name": "x", "number": "call me"}]))
    assert client.put(f"/v1/children/{cid}/policy", headers=H(tok), json=bad).status_code == 422
    st = client.get("/v1/device/state", headers=H(dtok)).json()
    assert st["policy"]["contacts"]["trusted"][0]["name"] == "Grandma"
    r = client.post("/v1/device/events", headers=H(dtok), json={"kind": "unknown_call", "detail": "+1 202 555 0100|blocked"})
    assert r.status_code == 204
    assert alerts(client, tok, "unknown_call")[0]["data"]["detail"] == "+1 202 555 0100|blocked"
    client.put("/v1/device/health", headers=H(dtok), json={**HEALTH, "call_screening": True})


def test_risk_alert_carries_only_the_kind(client):
    tok = register(client)
    cid = add_child(client, tok)
    dtok = pair(client, tok, cid)["token"]
    client.put("/v1/device/apps", headers=H(dtok), json={"apps": [{"package": "com.whatsapp", "label": "WhatsApp"}]})
    r = client.post("/v1/device/events", headers=H(dtok), json={"kind": "risk_alert", "package": "com.whatsapp", "detail": "grooming"})
    assert r.status_code == 204
    got = alerts(client, tok, "risk_alert")[0]["data"]
    assert got["detail"] == "grooming" and got["label"] == "WhatsApp"
    r = client.post("/v1/device/events", headers=H(dtok), json={"kind": "risk_alert", "package": "com.whatsapp", "detail": "send me a pic"})
    assert r.status_code == 422  # never message text
    assert client.get(f"/v1/children/{cid}", headers=H(tok)).json()["policy"]["risk_alerts"] is True

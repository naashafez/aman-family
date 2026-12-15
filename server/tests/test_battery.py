"""Low battery, phone switched off and lost-contact alerts."""
from sqlalchemy import update

from aman.db import Device, make_sessionmaker
from test_api import H, add_child, client, pair, register  # noqa: F401 - pytest fixture

HEALTH = {"accessibility": True, "usage_access": True, "vpn": True, "device_admin": True}


def alerts(client, tok, kind):
    ev = client.get("/v1/notifications?alerts_only=true", headers=H(tok)).json()["events"]
    return [e for e in ev if e["kind"] == kind]


def test_low_battery_alerts_once(client):
    tok = register(client)
    cid = add_child(client, tok)
    dtok = pair(client, tok, cid)["token"]
    for bat, charging in ((40, False), (14, False), (12, False), (10, True), (60, True), (13, False)):
        r = client.put("/v1/device/health", headers=H(dtok), json={**HEALTH, "battery": bat, "charging": charging})
        assert r.status_code == 204
    got = alerts(client, tok, "battery_low")
    # 14% (first drop) and 13% (dropped again after charging); not 12% nor while charging
    assert sorted(e["data"]["battery"] for e in got) == [13, 14]


def test_power_off_event(client):
    tok = register(client)
    cid = add_child(client, tok)
    dtok = pair(client, tok, cid)["token"]
    client.put("/v1/device/health", headers=H(dtok), json={**HEALTH, "battery": 30})
    assert client.post("/v1/device/events", headers=H(dtok), json={"kind": "power_off"}).status_code == 204
    got = alerts(client, tok, "power_off")
    assert len(got) == 1 and got[0]["data"]["battery"] == 30
    assert got[0]["child_id"] == cid


def test_lost_contact_alerts_once_and_skips_computers(client):
    tok = register(client)
    cid = add_child(client, tok)
    phone = pair(client, tok, cid)
    pc = pair(client, tok, cid)
    app = client.app
    S = make_sessionmaker(app.state.engine)
    import time
    old = int(time.time()) - 3 * 3600
    with S() as db:
        db.execute(update(Device).values(last_seen=old))
        db.execute(update(Device).where(Device.id == pc["device_id"]).values(os_version="Windows 11"))
        db.commit()
    assert app.state.check_offline() == 1
    assert app.state.check_offline() == 0  # told once
    got = alerts(client, tok, "device_offline")
    assert len(got) == 1 and got[0]["data"]["minutes"] >= 179
    # back in touch, then silent again -> a new alert
    client.get("/v1/device/state", headers=H(phone["token"]))
    with S() as db:
        db.execute(update(Device).where(Device.id == phone["device_id"]).values(last_seen=old + 60))
        db.commit()
    assert app.state.check_offline() == 1

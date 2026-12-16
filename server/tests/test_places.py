"""Leaving a safe place with the alarm on, or going off a safe route, is an alert for the parents."""
from test_api import H, add_child, client, pair, register  # noqa: F401 - pytest fixture


def test_zone_alarm_and_off_route_are_alerts(client):
    tok = register(client)
    cid = add_child(client, tok)
    dtok = pair(client, tok, cid)["token"]
    for kind in ("zone_alarm", "off_route", "zone_leave"):
        r = client.post("/v1/device/events", headers=H(dtok), json={"kind": kind, "detail": "z1"})
        assert r.status_code == 204, r.text
    alerts = {e["kind"] for e in client.get("/v1/notifications?alerts_only=true", headers=H(tok)).json()["events"]}
    assert {"zone_alarm", "off_route"} <= alerts and "zone_leave" not in alerts

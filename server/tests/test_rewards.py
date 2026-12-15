"""Points: parents give them, children swap them for extra time within the parents' limits."""
from test_api import H, add_child, client, pair, register  # noqa: F401 - pytest fixture


def test_points_for_time(client):
    tok = register(client)
    cid = add_child(client, tok)
    dtok = pair(client, tok, cid)["token"]
    r = client.post("/v1/device/redeem", headers=H(dtok), json={"minutes": 15})
    assert r.status_code == 409 and "not_enough_points" in r.text
    assert client.post(f"/v1/children/{cid}/points", headers=H(tok), json={"delta": 100, "reason": "kind"}).json()["points"] == 100
    assert client.post(f"/v1/children/{cid}/points", headers=H(dtok), json={"delta": 100}).status_code in (401, 403)
    assert client.post(f"/v1/children/{cid}/points", headers=H(tok), json={"delta": 0}).status_code == 422
    r = client.post("/v1/device/redeem", headers=H(dtok), json={"minutes": 30})
    assert r.status_code == 200 and r.json() == {"points": 60, "minutes": 30, "cost": 40}
    st = client.get("/v1/device/state", headers=H(dtok)).json()
    assert {"minutes": 30, "package": None, "source": "points"} in st["grants"] and st["child"]["points"] == 60
    # daily cap (60 by default): 30 used, 45 more is too much, 30 is fine
    assert "redeem_limit" in client.post("/v1/device/redeem", headers=H(dtok), json={"minutes": 45}).text
    assert client.post("/v1/device/redeem", headers=H(dtok), json={"minutes": 30}).status_code == 200
    assert client.post("/v1/device/redeem", headers=H(dtok), json={"minutes": 20}).status_code == 422
    # parents can change the price or turn it off
    pol = client.get(f"/v1/children/{cid}", headers=H(tok)).json()["policy"]
    pol["rewards"] = {"enabled": False, "cost_15": 5, "daily_max_minutes": 120}
    assert client.put(f"/v1/children/{cid}/policy", headers=H(tok), json=pol).status_code == 200
    assert client.post("/v1/device/redeem", headers=H(dtok), json={"minutes": 15}).status_code == 403
    kinds = [e["kind"] for e in client.get("/v1/notifications", headers=H(tok)).json()["events"]]
    assert "points_given" in kinds and "points_redeemed" in kinds

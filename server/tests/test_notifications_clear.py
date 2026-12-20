"""Parents clear one notification or all of them."""
from test_api import H, add_child, client, pair, register  # noqa: F401 - pytest fixture


def test_clear_one_and_all(client):
    tok = register(client)
    cid = add_child(client, tok)
    pair(client, tok, cid)
    pair(client, tok, cid)
    ev = client.get("/v1/notifications", headers=H(tok)).json()["events"]
    assert len(ev) >= 2
    assert client.delete(f"/v1/notifications/{ev[0]['id']}", headers=H(tok)).status_code == 204
    left = client.get("/v1/notifications", headers=H(tok)).json()["events"]
    assert ev[0]["id"] not in [e["id"] for e in left] and len(left) == len(ev) - 1
    assert client.delete("/v1/notifications/nope", headers=H(tok)).status_code == 404
    other = register(client, "other@example.com")
    assert client.delete(f"/v1/notifications/{left[0]['id']}", headers=H(other)).status_code == 404
    assert client.delete("/v1/notifications", headers=H(tok)).status_code == 204
    assert client.get("/v1/notifications", headers=H(tok)).json()["events"] == []
    assert client.get("/v1/family", headers=H(tok)).json()["unread_alerts"] == 0

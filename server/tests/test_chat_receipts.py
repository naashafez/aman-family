"""Message ticks: sent (one), received by every app (two), read by everyone (two, green)."""
from test_api import H, add_child, client, pair, register  # noqa: F401 - pytest fixture
from test_chat import files, join, messages, send  # noqa: F401 - pytest fixture


def rec(client, tok, conv):
    return {r["member"].split(":")[0]: r for r in
            client.get("/v1/chat/receipts", params={"conv": conv}, headers=H(tok)).json()["receipts"]}


def test_ticks_follow_delivery_and_reading(client):
    tok = register(client)
    cid = add_child(client, tok)
    dtok = pair(client, tok, cid)["token"]
    join(client, tok)
    join(client, dtok)
    conv = "child:" + cid
    m = send(client, tok, conv, {"text": "hi", "files": []})
    r = rec(client, tok, conv)
    assert r["acct"]["read"] == m["seq"] and r["child"]["delivered"] == 0 and r["child"]["name"] == "Sara"

    # the child's phone fetched it (e.g. for a notification): delivered, not read
    got = client.get("/v1/chat/messages", params={"conv": conv}, headers=H(dtok)).json()
    assert got["receipts"]
    r = rec(client, tok, conv)
    assert r["child"]["delivered"] == m["seq"] and r["child"]["read"] == 0

    client.post("/v1/chat/read", json={"conv": conv, "seq": m["seq"]}, headers=H(dtok))
    r = rec(client, tok, conv)
    assert r["child"]["read"] == m["seq"] and r["child"]["delivered"] == m["seq"]

    m2 = send(client, tok, conv, {"text": "again", "files": []})
    assert client.post("/v1/chat/delivered", json={"conv": conv, "seq": m2["seq"]}, headers=H(dtok)).status_code == 204
    r = rec(client, tok, conv)
    assert r["child"]["delivered"] == m2["seq"] and r["child"]["read"] == m["seq"]

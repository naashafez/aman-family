"""A parent writes a reminder now; the server keeps it encrypted and sends it at the chosen time."""
import time

import chat_crypto as cc
from test_api import H, add_child, client, pair, register  # noqa: F401 - pytest fixture
from test_chat import files, join, messages  # noqa: F401 - pytest fixture


def scheduled_body(client, tok, conv, text, at):
    rec = client.get("/v1/chat/recipients", params={"conv": conv}, headers=H(tok)).json()["keys"]
    msg = cc.encrypt(conv, {"text": text, "files": []}, rec)
    msg["files"] = []
    return {"send_at": at, "message": msg}


def test_reminder_is_sent_when_due(client):
    tok = register(client)
    cid = add_child(client, tok)
    dtok = pair(client, tok, cid)["token"]
    pk, pid = join(client, tok)
    ck, kid = join(client, dtok)
    conv = "child:" + cid
    at = int(time.time()) + 3600
    r = client.post("/v1/chat/scheduled", json=scheduled_body(client, tok, conv, "Math lesson at 5", at), headers=H(tok))
    assert r.status_code == 200, r.text
    sid = r.json()["id"]
    lst = client.get("/v1/chat/scheduled", params={"conv": conv}, headers=H(tok)).json()["scheduled"]
    assert len(lst) == 1 and lst[0]["send_at"] == at
    assert cc.decrypt(lst[0], pk, pid)["text"] == "Math lesson at 5"  # the parent can read what is waiting
    assert messages(client, dtok, conv) == []  # nothing for the child yet
    # the child cannot schedule, and cannot see what is waiting
    assert client.post("/v1/chat/scheduled", json=scheduled_body(client, dtok, conv, "x", at), headers=H(dtok)).status_code == 403
    assert client.get("/v1/chat/scheduled", params={"conv": conv}, headers=H(dtok)).json()["scheduled"] == []
    # not in the past
    assert client.post("/v1/chat/scheduled", json=scheduled_body(client, tok, conv, "x", 1000), headers=H(tok)).status_code == 422

    assert client.app.state.publish_scheduled(at - 10) == 0
    assert client.app.state.publish_scheduled(at + 1) == 1
    got = messages(client, dtok, conv)
    assert len(got) == 1 and cc.decrypt(got[0], ck, kid)["text"] == "Math lesson at 5"
    assert client.get("/v1/chat/scheduled", params={"conv": conv}, headers=H(tok)).json()["scheduled"] == []

    # cancelling
    r = client.post("/v1/chat/scheduled", json=scheduled_body(client, tok, conv, "later", at), headers=H(tok)).json()
    assert client.delete(f"/v1/chat/scheduled/{r['id']}", headers=H(tok)).status_code == 204
    assert client.app.state.publish_scheduled(at + 1) == 0
    assert sid

"""End-to-end encrypted family chat: keys, messages, attachments, privacy boundaries, live notices."""
import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
import chat_crypto as cc  # noqa: E402
from test_api import H, add_child, client, pair, register  # noqa: E402,F401 - pytest fixture
from test_calls import connect  # noqa: E402


@pytest.fixture(autouse=True)
def files(tmp_path, monkeypatch):
    monkeypatch.setenv("AMAN_FILES_DIR", str(tmp_path / "files"))
    return tmp_path / "files"


def join(client, tok):
    """Publish a fresh key for this app; returns (private key, key id)."""
    k = cc.new_key()
    r = client.put("/v1/chat/key", json={"public_key": cc.public_b64(k)}, headers=H(tok))
    assert r.status_code == 200, r.text
    return k, r.json()["key_id"]


def send(client, tok, conv, payload, files=()):
    rec = client.get("/v1/chat/recipients", params={"conv": conv}, headers=H(tok)).json()["keys"]
    body = cc.encrypt(conv, payload, rec)
    body["files"] = list(files)
    r = client.post("/v1/chat/messages", json=body, headers=H(tok))
    assert r.status_code == 200, r.text
    return r.json()


def messages(client, tok, conv, **params):
    r = client.get("/v1/chat/messages", params={"conv": conv, **params}, headers=H(tok))
    assert r.status_code == 200, r.text
    return r.json()["messages"]


def test_parent_and_child_exchange_encrypted_messages(client, files):
    tok = register(client)
    cid = add_child(client, tok)
    dtok = pair(client, tok, cid)["token"]
    pk, pid = join(client, tok)
    ck, kid = join(client, dtok)
    conv = "child:" + cid
    keys = client.get("/v1/chat/recipients", params={"conv": conv}, headers=H(dtok)).json()["keys"]
    assert {k["key_id"] for k in keys} == {pid, kid}

    sent = send(client, tok, conv, {"text": "مرحبا يوسف", "files": []})
    got = messages(client, dtok, conv)
    assert len(got) == 1 and got[0]["sender_name"] == "Mom" and got[0]["sender"].startswith("acct:")
    assert cc.decrypt(got[0], ck, kid)["text"] == "مرحبا يوسف"
    # nothing readable is stored on the server
    from sqlalchemy import select
    from aman.db import ChatMessage
    from sqlalchemy.orm import Session
    with Session(client.app.state.engine) as db:
        row = db.scalar(select(ChatMessage))
        assert "يوسف" not in row.body and "مرحبا" not in row.body + row.keys + row.header

    # the child answers with a photo: encrypted before upload, the key travels inside the message
    photo = b"\x89PNG fake image bytes" * 100
    stored, fkey = cc.encrypt_file(photo)
    up = client.post("/v1/chat/files", params={"conv": conv}, content=stored, headers=H(dtok))
    assert up.status_code == 200, up.text
    fid = up.json()["id"]
    assert (files / fid).read_bytes() == stored and photo not in stored
    send(client, dtok, conv, {"text": "", "files": [{"id": fid, "key": fkey, "name": "a.png", "mime": "image/png",
                                                     "size": len(photo)}]}, files=[fid])
    last = messages(client, tok, conv, after=sent["seq"])
    assert len(last) == 1 and last[0]["files"] == [fid]
    meta = cc.decrypt(last[0], pk, pid)["files"][0]
    down = client.get(f"/v1/chat/files/{fid}", headers=H(tok))
    assert down.status_code == 200 and cc.decrypt_file(down.content, meta["key"]) == photo

    # unread badges, then reading clears them
    convs = {c["id"]: c for c in client.get("/v1/chat/conversations", headers=H(tok)).json()["conversations"]}
    assert convs[conv]["unread"] == 1 and convs[conv]["title"] == "Sara" and convs["family"]["unread"] == 0
    assert client.post("/v1/chat/read", json={"conv": conv, "seq": last[0]["seq"]}, headers=H(tok)).status_code == 204
    convs = {c["id"]: c for c in client.get("/v1/chat/conversations", headers=H(tok)).json()["conversations"]}
    assert convs[conv]["unread"] == 0

    # another login of the same parent without the key cannot read (no key is wrapped for it)
    tok2 = client.post("/v1/auth/login", json={"email": "mom@example.com", "password": "correct horse 1"}).json()["token"]
    other = messages(client, tok2, conv)
    assert all(m["body"] is None and m["key"] is None for m in other)

    # the child deletes its own message for everyone, and its file disappears too
    assert client.delete(f"/v1/chat/messages/{last[0]['id']}", headers=H(tok2)).status_code == 204  # parents may
    assert not (files / fid).exists()
    assert client.get(f"/v1/chat/files/{fid}", headers=H(tok)).status_code == 404
    gone = messages(client, dtok, conv)[-1]
    assert gone["deleted"] and gone["body"] is None and gone["files"] == []


def test_privacy_boundaries(client):
    tok = register(client)
    sara = add_child(client, tok, "Sara")
    omar = add_child(client, tok, "Omar")
    stok = pair(client, tok, sara)["token"]
    otok = pair(client, tok, omar)["token"]
    join(client, tok)
    join(client, stok)
    ok_, okid = join(client, otok)
    send(client, tok, "child:" + sara, {"text": "secret for Sara", "files": []})
    # Omar cannot see Sara's chat with the parents, nor send into it, nor fetch its files
    assert client.get("/v1/chat/messages", params={"conv": "child:" + sara}, headers=H(otok)).status_code == 404
    assert client.get("/v1/chat/recipients", params={"conv": "child:" + sara}, headers=H(otok)).status_code == 404
    assert client.post("/v1/chat/files", params={"conv": "child:" + sara}, content=b"x" * 64,
                       headers=H(otok)).status_code == 404
    convs = [c["id"] for c in client.get("/v1/chat/conversations", headers=H(otok)).json()["conversations"]]
    assert convs == ["family", "child:" + omar]
    # the family chat reaches everybody
    send(client, stok, "family", {"text": "hi all", "files": []})
    got = messages(client, otok, "family")
    assert cc.decrypt(got[0], ok_, okid)["text"] == "hi all"
    # a child cannot delete someone else's message
    assert client.delete(f"/v1/chat/messages/{got[0]['id']}", headers=H(otok)).status_code == 403
    # another family sees nothing
    tok_b = register(client, "dad@other.com", "Dad")
    assert messages(client, tok_b, "family") == []
    assert client.get("/v1/chat/messages", params={"conv": "child:" + sara}, headers=H(tok_b)).status_code == 404
    # unpairing the phone drops its key from future messages
    dev = client.get(f"/v1/children/{omar}", headers=H(tok)).json()["devices"][0]["id"]
    assert client.delete(f"/v1/devices/{dev}", headers=H(tok)).status_code == 204
    ids = {k["key_id"] for k in client.get("/v1/chat/recipients", params={"conv": "family"},
                                           headers=H(tok)).json()["keys"]}
    assert okid not in ids
    # deleting a child removes its conversation
    assert client.delete(f"/v1/children/{sara}", headers=H(tok)).status_code == 204
    assert client.get("/v1/chat/messages", params={"conv": "child:" + sara}, headers=H(tok)).status_code == 404


def test_live_notice_and_limits(client, monkeypatch):
    monkeypatch.setenv("AMAN_MAX_FILE_MB", "1")
    tok = register(client)
    cid = add_child(client, tok)
    dtok = pair(client, tok, cid)["token"]
    join(client, tok)
    join(client, dtok)
    # sending needs a key of one's own; keys for apps outside the conversation are dropped
    rec = client.get("/v1/chat/recipients", params={"conv": "family"}, headers=H(tok)).json()["keys"]
    body = cc.encrypt("family", {"text": "x", "files": []}, rec)
    tok2 = client.post("/v1/auth/login", json={"email": "mom@example.com", "password": "correct horse 1"}).json()["token"]
    assert client.post("/v1/chat/messages", json=body, headers=H(tok2)).status_code == 409
    cw, child = connect(client, dtok)
    try:
        sent = send(client, tok, "family", {"text": "dinner is ready", "files": []})
        note = child.receive_json()
        assert note == {"t": "chat", "conv": "family", "seq": sent["seq"], "from": "Mom", "sender": sent["sender"]}
    finally:
        cw.__exit__(None, None, None)
    assert client.post("/v1/chat/files", params={"conv": "family"}, content=b"x" * (1024 * 1024 + 1),
                       headers=H(tok)).status_code == 413
    assert client.post("/v1/chat/files", params={"conv": "nope"}, content=b"x" * 64,
                       headers=H(tok)).status_code == 422
    assert client.get("/v1/chat/messages", params={"conv": "family"}).status_code == 401

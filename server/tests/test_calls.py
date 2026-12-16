"""Call signalling over the WebSocket hub: ringing, accept, relay of WebRTC messages, hang-up."""
from test_api import H, add_child, client, pair, register  # noqa: F401 - pytest fixture


def connect(client, token):
    ws = client.websocket_connect("/v1/calls/ws")
    s = ws.__enter__()
    s.send_json({"t": "auth", "token": token})
    ready = s.receive_json()
    assert ready["t"] == "ready", ready
    return ws, s


def test_parent_calls_child_and_media_setup_is_relayed(client, monkeypatch):
    monkeypatch.setenv("AMAN_TURN_SECRET", "s3cret")
    monkeypatch.setenv("AMAN_TURN_HOST", "turn.example.com")
    tok = register(client)
    cid = add_child(client, tok)
    dtok = pair(client, tok, cid)["token"]
    pw, parent = connect(client, tok)
    cw, child = connect(client, dtok)
    try:
        parent.send_json({"t": "call", "to": cid, "video": True})
        calling = parent.receive_json()
        assert calling["t"] == "calling"
        turn = [s for s in calling["ice"] if "username" in s][0]
        assert turn["urls"][0].startswith("turn:turn.example.com:3478") and turn["credential"]
        ring = child.receive_json()
        assert ring["t"] == "ring" and ring["call"] == calling["call"] and ring["video"] is True
        assert ring["from"] == {"name": "Mom", "kind": "parent"}
        assert calling["reach"] == 1  # the child's phone is connected
        # the child's phone rings: the parent sees "Ringing…", once
        child.send_json({"t": "ringing", "call": ring["call"]})
        assert parent.receive_json() == {"t": "ringing", "call": ring["call"]}
        child.send_json({"t": "ringing", "call": ring["call"]})
        child.send_json({"t": "accept", "call": ring["call"]})
        assert parent.receive_json() == {"t": "accepted", "call": ring["call"]}
        parent.send_json({"t": "signal", "call": ring["call"], "data": {"sdp": "offer", "type": "offer"}})
        assert child.receive_json()["data"] == {"sdp": "offer", "type": "offer"}
        child.send_json({"t": "signal", "call": ring["call"], "data": {"candidate": "c1"}})
        assert parent.receive_json()["data"] == {"candidate": "c1"}
        child.send_json({"t": "ping"})
        assert child.receive_json() == {"t": "pong"}
        child.send_json({"t": "hangup", "call": ring["call"]})
        assert parent.receive_json() == {"t": "ended", "call": ring["call"], "reason": "hangup"}
    finally:
        cw.__exit__(None, None, None)
        pw.__exit__(None, None, None)
    kinds = [e["kind"] for e in client.get("/v1/notifications", headers=H(tok)).json()["events"]]
    assert "call_answered" in kinds


def test_child_calls_parents_decline_and_missed_alert(client):
    tok = register(client)
    cid = add_child(client, tok)
    dtok = pair(client, tok, cid)["token"]
    pw, parent = connect(client, tok)
    cw, child = connect(client, dtok)
    try:
        child.send_json({"t": "call", "to": "parents"})
        call = child.receive_json()["call"]
        ring = parent.receive_json()
        assert ring["from"]["kind"] == "child" and ring["video"] is False
        parent.send_json({"t": "decline", "call": call})
        assert child.receive_json() == {"t": "ended", "call": call, "reason": "declined"}
        # the caller gives up before anyone answers -> a missed call alert for the parents
        child.send_json({"t": "call", "to": "parents"})
        call2 = child.receive_json()["call"]
        assert parent.receive_json()["call"] == call2
        child.send_json({"t": "hangup", "call": call2})
        assert parent.receive_json()["reason"] == "hangup"
    finally:
        cw.__exit__(None, None, None)
        pw.__exit__(None, None, None)
    ev = client.get("/v1/notifications?alerts_only=true", headers=H(tok)).json()["events"]
    assert [e["kind"] for e in ev if e["kind"].startswith("call_")] == ["call_missed"]


def test_calls_are_family_scoped_and_need_auth(client):
    tok = register(client)
    other = register(client, email="dad@example.com", name="Dad")
    cid = add_child(client, tok)
    pair(client, tok, cid)
    with client.websocket_connect("/v1/calls/ws") as s:
        s.send_json({"t": "auth", "token": "a_nope"})
        assert s.receive_json() == {"t": "error", "code": "unauthorized"}
    ow, stranger = connect(client, other)
    try:
        stranger.send_json({"t": "call", "to": cid})
        assert stranger.receive_json() == {"t": "error", "code": "not_found"}
    finally:
        ow.__exit__(None, None, None)
    nw, parent = connect(client, tok)
    try:
        cid2 = add_child(client, tok, name="Ali")  # no phone linked yet
        parent.send_json({"t": "call", "to": cid2})
        assert parent.receive_json() == {"t": "error", "code": "no_device"}
    finally:
        nw.__exit__(None, None, None)


def test_parent_app_hears_alerts_live(client):
    """Without Firebase, an online parent app is told about a new alert over the hub."""
    tok = register(client)
    cid = add_child(client, tok)
    dtok = pair(client, tok, cid)["token"]
    pw, parent = connect(client, tok)
    try:
        r = client.post("/v1/device/events", headers=H(dtok), json={"kind": "tamper_attempt", "package": "com.android.settings"})
        assert r.status_code < 300, r.text
        note = parent.receive_json()
        assert note == {"t": "alert", "kind": "tamper_attempt", "child": cid}
    finally:
        pw.__exit__(None, None, None)


def test_child_phone_hears_lock_live(client):
    """A lock reaches an online child phone at once, without Firebase."""
    tok = register(client)
    cid = add_child(client, tok)
    dtok = pair(client, tok, cid)["token"]
    cw, child = connect(client, dtok)
    try:
        r = client.post(f"/v1/children/{cid}/lock", headers=H(tok), json={"minutes": 30, "full": True})
        assert r.status_code == 200, r.text
        assert child.receive_json() == {"t": "sync"}
    finally:
        cw.__exit__(None, None, None)


def test_parent_asks_to_listen_and_child_decides(client):
    """Listening or watching rings the child's phone with its purpose; the child accepts or declines. Children cannot ask."""
    tok = register(client)
    cid = add_child(client, tok)
    dtok = pair(client, tok, cid)["token"]
    pw, parent = connect(client, tok)
    cw, child = connect(client, dtok)
    try:
        parent.send_json({"t": "call", "to": cid, "mode": "watch"})
        call = parent.receive_json()["call"]
        ring = child.receive_json()
        assert ring["mode"] == "watch" and ring["video"] is True
        child.send_json({"t": "decline", "call": call})
        assert parent.receive_json()["reason"] == "declined"
        parent.send_json({"t": "call", "to": cid, "mode": "listen"})
        call = parent.receive_json()["call"]
        ring = child.receive_json()
        assert ring["mode"] == "listen" and ring["video"] is False
        child.send_json({"t": "accept", "call": call})
        assert parent.receive_json() == {"t": "accepted", "call": call}
        child.send_json({"t": "hangup", "call": call})
        parent.receive_json()
        child.send_json({"t": "call", "to": "parents", "mode": "listen"})
        assert child.receive_json() == {"t": "error", "code": "invalid_mode"}
    finally:
        cw.__exit__(None, None, None)
        pw.__exit__(None, None, None)
    ev = [e for e in client.get("/v1/notifications", headers=H(tok)).json()["events"] if e["kind"] == "call_answered"]
    assert ev and ev[0]["data"]["mode"] == "listen"


def test_caller_learns_the_other_phone_is_offline(client):
    tok = register(client)
    cid = add_child(client, tok)
    pair(client, tok, cid)
    pw, parent = connect(client, tok)
    try:
        parent.send_json({"t": "call", "to": cid, "video": False})
        calling = parent.receive_json()
        assert calling["t"] == "calling" and calling["reach"] == 0
    finally:
        pw.__exit__(None, None, None)

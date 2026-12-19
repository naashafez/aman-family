import time
import os

import pytest
from fastapi.testclient import TestClient

from aman.app import create_app
from aman.db import Base, make_engine
from aman.security import verify_pin

# CI also runs the suite against PostgreSQL by setting AMAN_TEST_DATABASE_URL.
DB_URL = os.environ.get("AMAN_TEST_DATABASE_URL", "sqlite://")


@pytest.fixture()
def client():
    if DB_URL != "sqlite://":
        engine = make_engine(DB_URL)
        Base.metadata.drop_all(engine)
        engine.dispose()
    app = create_app(DB_URL)
    for limiter in app.state.limiters:
        limiter.reset()
    with TestClient(app) as c:
        yield c
    app.state.engine.dispose()


def H(token):
    return {"Authorization": f"Bearer {token}"}


def register(client, email="mom@example.com", name="Mom"):
    r = client.post("/v1/auth/register", json={"email": email, "password": "correct horse 1", "name": name})
    assert r.status_code == 201, r.text
    return r.json()["token"]


def add_child(client, tok, name="Sara"):
    r = client.post("/v1/children", json={"name": name, "birth_year": 2015}, headers=H(tok))
    assert r.status_code == 201, r.text
    return r.json()["id"]


def pair(client, tok, cid, tz="Europe/Istanbul"):
    code = client.post(f"/v1/children/{cid}/pairing-code", headers=H(tok)).json()["code"]
    r = client.post("/v1/device/pair", json={"code": code, "name": "Sara phone", "model": "Pixel",
                                             "timezone": tz})
    assert r.status_code == 201, r.text
    return r.json()


def test_register_login_me_logout(client):
    tok = register(client)
    assert client.post("/v1/auth/register", json={"email": "MOM@example.com", "password": "x" * 8,
                                                  "name": "x"}).status_code == 409
    assert client.post("/v1/auth/login", json={"email": "mom@example.com", "password": "nope"}).status_code == 401
    r = client.post("/v1/auth/login", json={"email": "Mom@Example.com", "password": "correct horse 1"})
    assert r.status_code == 200
    me = client.get("/v1/me", headers=H(tok)).json()
    assert me["account"]["role"] == "owner"
    assert client.post("/v1/auth/logout", headers=H(tok)).status_code == 204
    assert client.get("/v1/me", headers=H(tok)).status_code == 401
    assert client.get("/v1/me").status_code == 401


def test_validation_errors_are_uniform(client):
    r = client.post("/v1/auth/register", json={"email": "bad", "password": "short", "name": ""})
    assert r.status_code == 422 and r.json()["detail"] == "invalid_input"


def test_child_policy_roundtrip_and_validation(client):
    tok = register(client)
    cid = add_child(client, tok)
    pol = client.get(f"/v1/children/{cid}/policy", headers=H(tok)).json()
    assert pol["policy"]["daily_limit_minutes"] is None  # nothing limited until the parent chooses
    assert any(s["kind"] == "bedtime" for s in pol["policy"]["schedules"])
    new = pol["policy"]
    new["app_rules"] = [{"package": "com.zhiliaoapp.musically", "mode": "block"},
                        {"package": "com.roblox.client", "mode": "limit", "limit_minutes": 45}]
    new["web"]["blocked_domains"] = ["https://www.Example.com/path", "games.test.org"]
    r = client.put(f"/v1/children/{cid}/policy", json=new, headers=H(tok))
    assert r.status_code == 200, r.text
    assert r.json()["version"] == pol["version"] + 1
    assert r.json()["policy"]["web"]["blocked_domains"] == ["example.com", "games.test.org"]
    bad = dict(new, app_rules=[{"package": "com.x.y", "mode": "limit"}])
    assert client.put(f"/v1/children/{cid}/policy", json=bad, headers=H(tok)).status_code == 422
    bad = dict(new, schedules=[{"id": "a", "kind": "study", "days": [8], "start": "10:00", "end": "11:00"}])
    assert client.put(f"/v1/children/{cid}/policy", json=bad, headers=H(tok)).status_code == 422


def test_family_isolation(client):
    a = register(client, "a@example.com")
    b = register(client, "b@example.com")
    cid = add_child(client, a)
    assert client.get(f"/v1/children/{cid}", headers=H(b)).status_code == 404
    assert client.post(f"/v1/children/{cid}/pairing-code", headers=H(b)).status_code == 404
    assert client.get("/v1/family", headers=H(b)).json()["children"] == []


def test_pairing_sync_usage_and_report(client):
    tok = register(client)
    cid = add_child(client, tok)
    paired = pair(client, tok, cid)
    dtok = paired["token"]
    assert paired["child"]["name"] == "Sara" and paired["policy"]["daily_limit_minutes"] is None
    # pairing code is single use
    code = client.post(f"/v1/children/{cid}/pairing-code", headers=H(tok)).json()["code"]
    assert client.post("/v1/device/pair", json={"code": code, "name": "x"}).status_code == 201
    assert client.post("/v1/device/pair", json={"code": code, "name": "x"}).status_code == 404
    # parent token cannot act as device and vice versa
    assert client.get("/v1/device/state", headers=H(tok)).status_code == 401
    assert client.get("/v1/family", headers=H(dtok)).status_code == 401

    apps = [{"package": "com.roblox.client", "label": "Roblox", "category": "game"},
            {"package": "com.android.systemui", "label": "System", "system": True}]
    assert client.put("/v1/device/apps", json={"apps": apps}, headers=H(dtok)).status_code == 204
    state = client.get("/v1/device/state", headers=H(dtok)).json()
    day = state["day"]
    r = client.put("/v1/device/usage", headers=H(dtok), json={
        "day": day, "total_minutes": 95, "blocked_attempts": 3,
        "apps": [{"package": "com.roblox.client", "label": "Roblox", "minutes": 60, "category": "game"}]})
    assert r.status_code == 204
    child = client.get(f"/v1/children/{cid}", headers=H(tok)).json()
    assert [a["package"] for a in child["apps"]] == ["com.roblox.client"]
    assert child["today"]["used_minutes"] == 95
    rep = client.get(f"/v1/children/{cid}/usage?days=7", headers=H(tok)).json()
    assert len(rep["days"]) == 7 and rep["days"][-1]["total_minutes"] == 95
    assert rep["top_apps"][0]["package"] == "com.roblox.client"


def test_extra_time_request_flow(client):
    tok = register(client)
    cid = add_child(client, tok)
    dtok = pair(client, tok, cid)["token"]
    r = client.post("/v1/device/requests", json={"minutes": 30, "reason": "homework video"}, headers=H(dtok))
    assert r.status_code == 201
    rid = r.json()["id"]
    pending = client.get("/v1/requests", headers=H(tok)).json()["requests"]
    assert len(pending) == 1 and pending[0]["child_name"] == "Sara"
    assert client.get("/v1/family", headers=H(tok)).json()["unread_alerts"] >= 1
    d = client.post(f"/v1/requests/{rid}/decide", json={"approve": True, "minutes": 20}, headers=H(tok))
    assert d.json()["granted_minutes"] == 20
    assert client.post(f"/v1/requests/{rid}/decide", json={"approve": False}, headers=H(tok)).status_code == 409
    state = client.get("/v1/device/state", headers=H(dtok)).json()
    assert state["grants"] == [{"minutes": 20, "package": None, "source": "request"}]
    for _ in range(3):
        client.post("/v1/device/requests", json={"minutes": 10}, headers=H(dtok))
    assert client.post("/v1/device/requests", json={"minutes": 10}, headers=H(dtok)).status_code == 429


def test_tasks_rewards(client):
    tok = register(client)
    cid = add_child(client, tok)
    dtok = pair(client, tok, cid)["token"]
    t = client.post(f"/v1/children/{cid}/tasks", json={"title": "Read 20 pages", "reward_minutes": 15,
                                                       "reward_points": 10}, headers=H(tok)).json()
    state = client.get("/v1/device/state", headers=H(dtok)).json()
    assert state["tasks"][0]["title"] == "Read 20 pages"
    assert client.post(f"/v1/device/tasks/{t['id']}/submit", json={"note": "done"}, headers=H(dtok)).status_code == 200
    r = client.post(f"/v1/tasks/{t['id']}/decide", json={"approve": True}, headers=H(tok)).json()
    assert r["status"] == "approved"
    state = client.get("/v1/device/state", headers=H(dtok)).json()
    assert state["child"]["points"] == 10 and state["grants"][0]["source"] == "task"


def test_lock_bonus_pin_and_unlink(client):
    tok = register(client)
    cid = add_child(client, tok)
    dtok = pair(client, tok, cid)["token"]
    v0 = client.get("/v1/device/state", headers=H(dtok)).json()["policy_version"]
    assert client.post(f"/v1/children/{cid}/lock", json={"minutes": 30}, headers=H(tok)).json()["lock_until"]
    assert client.get(f"/v1/children/{cid}", headers=H(tok)).json()["locked"] is True
    assert client.put("/v1/family/pin", json={"pin": "12ab"}, headers=H(tok)).status_code == 422
    assert client.put("/v1/family/pin", json={"pin": "4826"}, headers=H(tok)).status_code == 204
    st = client.get("/v1/device/state", headers=H(dtok)).json()
    assert st["policy_version"] > v0 and verify_pin(st["pin_hash"], "4826") and not verify_pin(st["pin_hash"], "0000")
    client.post(f"/v1/children/{cid}/bonus", json={"minutes": 10}, headers=H(tok))
    assert client.get(f"/v1/children/{cid}", headers=H(tok)).json()["today"]["bonus_minutes"] == 10
    did = client.get(f"/v1/children/{cid}", headers=H(tok)).json()["devices"][0]["id"]
    assert client.delete(f"/v1/devices/{did}", headers=H(tok)).status_code == 204
    assert client.get("/v1/device/state", headers=H(dtok)).status_code == 401


def test_health_alert_when_protection_lost(client):
    tok = register(client)
    cid = add_child(client, tok)
    dtok = pair(client, tok, cid)["token"]
    on = {"accessibility": True, "usage_access": True, "vpn": True, "device_admin": True, "timezone": "Asia/Riyadh"}
    assert client.put("/v1/device/health", json=on, headers=H(dtok)).status_code == 204
    alerts = lambda: [e for e in client.get("/v1/notifications?alerts_only=true", headers=H(tok)).json()["events"]  # noqa: E731
                      if e["kind"] == "protection_off"]
    # A short drop (the phone restarting the app) is not an alert...
    client.put("/v1/device/health", json=dict(on, accessibility=False), headers=H(dtok))
    assert client.app.state.check_protection(int(time.time()) + 60) == 0
    client.put("/v1/device/health", json=on, headers=H(dtok))
    assert client.app.state.check_protection(int(time.time()) + 600) == 0
    assert [e["kind"] for e in alerts()] == []
    # ...protection that stays off is, once
    client.put("/v1/device/health", json=dict(on, accessibility=False), headers=H(dtok))
    assert client.app.state.check_protection(int(time.time()) + 200) == 1
    assert client.app.state.check_protection(int(time.time()) + 400) == 0
    ev = alerts()
    assert len(ev) == 1 and ev[0]["kind"] == "protection_off" and ev[0]["data"]["lost"] == ["accessibility"]
    # flapping again soon after does not alert again
    client.put("/v1/device/health", json=on, headers=H(dtok))
    client.put("/v1/device/health", json=dict(on, accessibility=False), headers=H(dtok))
    assert client.app.state.check_protection(int(time.time()) + 600) == 0
    assert client.post("/v1/notifications/read", headers=H(tok)).status_code == 204
    assert client.get("/v1/family", headers=H(tok)).json()["unread_alerts"] == 0
    dev = client.get(f"/v1/children/{cid}", headers=H(tok)).json()["devices"][0]
    assert dev["timezone"] == "Asia/Riyadh"


def test_co_guardian_invite(client):
    owner = register(client, "dad@example.com", "Dad")
    cid = add_child(client, owner)
    code = client.post("/v1/family/invites", headers=H(owner)).json()["code"]
    mom = register(client, "mom2@example.com", "Mom")
    assert client.post("/v1/family/join", json={"code": code}, headers=H(mom)).status_code == 200
    fam = client.get("/v1/family", headers=H(mom)).json()
    assert [c["id"] for c in fam["children"]] == [cid] and len(fam["guardians"]) == 2
    assert client.post("/v1/family/invites", headers=H(mom)).status_code == 403
    mom_id = client.get("/v1/me", headers=H(mom)).json()["account"]["id"]
    assert client.delete(f"/v1/family/guardians/{mom_id}", headers=H(owner)).status_code == 204
    assert client.get("/v1/me", headers=H(mom)).status_code == 401


def test_account_deletion_removes_family(client):
    tok = register(client)
    cid = add_child(client, tok)
    dtok = pair(client, tok, cid)["token"]
    assert client.get("/v1/me/export", headers=H(tok)).json()["children"][0]["child"]["id"] == cid
    assert client.delete("/v1/me", headers=H(tok)).status_code == 204
    assert client.get("/v1/device/state", headers=H(dtok)).status_code == 401
    assert client.post("/v1/auth/login", json={"email": "mom@example.com",
                                               "password": "correct horse 1"}).status_code == 401


def test_login_rate_limit(client):
    register(client)
    codes = [client.post("/v1/auth/login", json={"email": "mom@example.com", "password": "bad"}).status_code
             for _ in range(12)]
    assert 429 in codes


def test_web_dashboard_served_with_csp(client):
    r = client.get("/", follow_redirects=False)
    assert r.status_code in (302, 307) and r.headers["location"] == "/app/"
    r = client.get("/app/")
    assert r.status_code == 200 and "app.js" in r.text
    csp = r.headers["content-security-policy"]
    assert "script-src 'self'" in csp and "frame-ancestors 'none'" in csp
    for f in ("app.js", "i18n.js", "app.css", "icon.svg"):
        assert client.get("/app/" + f).status_code == 200
    # the API keeps its own caching rule
    assert client.get("/v1/health").headers["cache-control"] == "no-store"


def test_support_tickets_and_admin(client, monkeypatch):
    tok = register(client)
    other = register(client, "dad@example.com", "Dad")
    r = client.post("/v1/tickets", json={"subject": "App blocked YouTube", "category": "technical",
                                         "body": "It blocks even when allowed"}, headers=H(tok))
    assert r.status_code == 201
    tid = r.json()["id"]
    assert r.json()["messages"][0]["author"] == "user"
    # other families cannot see it
    assert client.get(f"/v1/tickets/{tid}", headers=H(other)).status_code == 404
    assert client.get("/v1/tickets", headers=H(other)).json()["tickets"] == []
    # admin API is off without a strong token
    assert client.get("/v1/admin/stats", headers=H("whatever")).status_code == 404
    admin_token = "x" * 32
    monkeypatch.setenv("AMAN_ADMIN_TOKEN", admin_token)
    assert client.get("/v1/admin/stats", headers=H("wrong" * 8)).status_code == 401
    assert client.get("/v1/admin/stats", headers=H(tok)).status_code == 401
    stats = client.get("/v1/admin/stats", headers=H(admin_token)).json()
    assert stats["families"] == 2 and stats["open_tickets"] == 1
    fams = client.get("/v1/admin/families?q=dad", headers=H(admin_token)).json()["families"]
    assert [f["owner_email"] for f in fams] == ["dad@example.com"]
    lst = client.get("/v1/admin/tickets", headers=H(admin_token)).json()["tickets"]
    assert lst[0]["id"] == tid and lst[0]["family_name"]
    r = client.post(f"/v1/admin/tickets/{tid}/reply", json={"body": "Fixed in 2.0.1"}, headers=H(admin_token))
    assert r.json()["status"] == "answered" and r.json()["messages"][-1]["author"] == "staff"
    alerts = client.get("/v1/notifications?alerts_only=true", headers=H(tok)).json()["events"]
    assert alerts[0]["kind"] == "ticket_reply"
    r = client.post(f"/v1/tickets/{tid}/messages", json={"body": "Thanks"}, headers=H(tok))
    assert r.json()["status"] == "open" and len(r.json()["messages"]) == 3
    assert client.post(f"/v1/tickets/{tid}/close", headers=H(tok)).json()["status"] == "closed"
    assert client.post(f"/v1/tickets/{tid}/messages", json={"body": "x"}, headers=H(tok)).status_code == 409


def test_billing_test_mode_and_plan_limit(client, monkeypatch):
    monkeypatch.setenv("AMAN_FREE_CHILD_LIMIT", "1")
    tok = register(client)
    b = client.get("/v1/billing", headers=H(tok)).json()
    assert b["current"]["plan"] == "free" and b["provider"] == "test" and b["free_child_limit"] == 1
    add_child(client, tok, "One")
    r = client.post("/v1/children", json={"name": "Two"}, headers=H(tok))
    assert r.status_code == 402 and r.json()["detail"] == "plan_limit"
    # declined card
    co = client.post("/v1/billing/checkout", json={"plan": "family_monthly"}, headers=H(tok)).json()
    assert co["amount_cents"] == 499 and co["status"] == "pending"
    r = client.post("/v1/billing/test/pay", json={"checkout_id": co["checkout_id"], "card_number": "4000000000000002"},
                    headers=H(tok))
    assert r.status_code == 402 and r.json()["detail"] == "card_declined"
    # approved card
    co = client.post("/v1/billing/checkout", json={"plan": "family_yearly"}, headers=H(tok)).json()
    r = client.post("/v1/billing/test/pay", json={"checkout_id": co["checkout_id"], "card_number": "4242424242424242"},
                    headers=H(tok))
    assert r.status_code == 200 and r.json()["current"]["premium"] is True
    assert r.json()["current"]["plan"] == "family_yearly"
    # paying twice for the same checkout is refused
    assert client.post("/v1/billing/test/pay", json={"checkout_id": co["checkout_id"],
                                                     "card_number": "4242424242424242"},
                       headers=H(tok)).status_code == 409
    add_child(client, tok, "Two")  # premium lifts the limit
    b = client.get("/v1/billing", headers=H(tok)).json()
    assert sorted(p["status"] for p in b["payments"]) == ["failed", "paid"]
    assert client.get("/v1/family", headers=H(tok)).json()["plan"]["premium"] is True
    assert client.post("/v1/billing/cancel", headers=H(tok)).json()["current"]["cancel_at_period_end"] is True
    # other providers are not wired yet
    monkeypatch.setenv("AMAN_BILLING_PROVIDER", "stripe")
    assert client.post("/v1/billing/checkout", json={"plan": "family_monthly"}, headers=H(tok)).status_code == 501
    # deleting the owner account removes billing and support data too
    client.post("/v1/tickets", json={"subject": "Bye now", "body": "x"}, headers=H(tok))
    assert client.delete("/v1/me", headers=H(tok)).status_code == 204


def test_push_pokes_child_devices_and_alerts_parents(client, monkeypatch):
    from aman import push
    sent = []
    monkeypatch.setattr(push, "push_async", lambda tokens, data: sent.append((sorted(tokens), data)))
    tok = register(client)
    assert client.put("/v1/me/push-token", json={"token": "parent-token-123"}, headers=H(tok)).status_code == 204
    cid = add_child(client, tok)
    dev = pair(client, tok, cid)
    sent.clear()
    assert client.put("/v1/device/push-token", json={"token": "device-token-123"},
                      headers=H(dev["token"])).status_code == 204
    client.post(f"/v1/children/{cid}/lock", json={"minutes": 30}, headers=H(tok))
    assert (["device-token-123"], {"type": "sync"}) in sent
    sent.clear()
    client.post("/v1/device/requests", json={"minutes": 15}, headers=H(dev["token"]))
    alerts = [d for t, d in sent if d.get("type") == "alert"]
    assert alerts and alerts[0]["kind"] == "time_request" and sent[0][0] == ["parent-token-123"]
    # an unlinked phone is still told once, so it stops enforcing immediately
    sent.clear()
    did = client.get(f"/v1/children/{cid}", headers=H(tok)).json()["devices"][0]["id"]
    client.delete(f"/v1/devices/{did}", headers=H(tok))
    assert (["device-token-123"], {"type": "sync"}) in sent


def test_upgrade_adds_missing_columns(tmp_path):
    from sqlalchemy import create_engine, inspect, text
    from aman.db import make_sessionmaker
    url = f"sqlite:///{tmp_path}/old.db"
    old = create_engine(url)
    with old.begin() as c:  # a devices table from the first release, without push_token
        c.execute(text("CREATE TABLE devices (id VARCHAR(36) PRIMARY KEY, child_id VARCHAR(36), name VARCHAR(80), "
                       "model VARCHAR(80), os_version VARCHAR(40), app_version VARCHAR(40), timezone VARCHAR(64), "
                       "token_hash VARCHAR(64), health TEXT, apps TEXT, revoked INTEGER, last_seen INTEGER, "
                       "created INTEGER)"))
    old.dispose()
    engine = make_engine(url)
    make_sessionmaker(engine)
    assert "push_token" in {c["name"] for c in inspect(engine).get_columns("devices")}
    make_sessionmaker(engine)  # idempotent
    engine.dispose()


def test_pairing_accepts_arabic_indic_digits(client):
    tok = register(client)
    cid = add_child(client, tok)
    code = client.post(f"/v1/children/{cid}/pairing-code", headers=H(tok)).json()["code"]
    arabic = "".join("٠١٢٣٤٥٦٧٨٩"[int(c)] for c in code)
    r = client.post("/v1/device/pair", json={"code": arabic, "name": "Phone"})
    assert r.status_code == 201, r.text


def test_full_lock_and_unlock_code_on_request(client):
    tok = register(client)
    cid = add_child(client, tok)
    dtok = pair(client, tok, cid)["token"]
    client.post(f"/v1/children/{cid}/lock", json={"minutes": 60, "full": True}, headers=H(tok))
    pol = client.get("/v1/device/state", headers=H(dtok)).json()["policy"]
    assert pol["lock_full"] is True and pol["lock_until"]
    # No code exists until the child asks for one.
    assert client.post("/v1/device/unlock", json={"code": "123456"}, headers=H(dtok)).status_code == 404
    rid = client.post("/v1/device/requests", json={"kind": "unlock_code"}, headers=H(dtok)).json()["id"]
    rid = client.post("/v1/device/requests", json={"kind": "unlock_code"}, headers=H(dtok)).json()["id"]
    pend = client.get("/v1/requests", headers=H(tok)).json()["requests"]
    assert [r["kind"] for r in pend] == ["unlock_code"]  # asking twice keeps one request
    r = client.post(f"/v1/requests/{rid}/decide", json={"approve": True}, headers=H(tok)).json()
    code = r["unlock_code"]
    assert len(code) == 6 and r["status"] == "approved"
    wrong = "%06d" % ((int(code) + 1) % 1_000_000)
    assert client.post("/v1/device/unlock", json={"code": wrong}, headers=H(dtok)).status_code == 404
    arabic = "".join("٠١٢٣٤٥٦٧٨٩"[int(ch)] for ch in code)
    r = client.post("/v1/device/unlock", json={"code": arabic}, headers=H(dtok))
    assert r.status_code == 200, r.text
    assert r.json()["policy"]["lock_until"] is None and r.json()["policy"]["lock_full"] is False
    assert client.get(f"/v1/children/{cid}", headers=H(tok)).json()["locked"] is False
    # Single use.
    assert client.post("/v1/device/unlock", json={"code": code}, headers=H(dtok)).status_code == 404


def test_unlock_code_dies_after_five_wrong_guesses(client):
    tok = register(client)
    cid = add_child(client, tok)
    dtok = pair(client, tok, cid)["token"]
    client.post(f"/v1/children/{cid}/lock", json={"minutes": 60, "full": True}, headers=H(tok))
    rid = client.post("/v1/device/requests", json={"kind": "unlock_code"}, headers=H(dtok)).json()["id"]
    code = client.post(f"/v1/requests/{rid}/decide", json={"approve": True}, headers=H(tok)).json()["unlock_code"]
    wrong = "%06d" % ((int(code) + 1) % 1_000_000)
    for _ in range(5):
        client.post("/v1/device/unlock", json={"code": wrong}, headers=H(dtok))
    assert client.post("/v1/device/unlock", json={"code": code}, headers=H(dtok)).status_code == 404
    assert client.get(f"/v1/children/{cid}", headers=H(tok)).json()["locked"] is True


def test_daily_time_is_shared_by_all_of_a_childs_devices(client):
    """A child with a phone and a computer gets one daily allowance, not one per device."""
    from aman.app import local_day
    tok = register(client)
    cid = add_child(client, tok)
    phone = pair(client, tok, cid)["token"]
    pc = pair(client, tok, cid)["token"]
    day = local_day("Europe/Istanbul")
    r = client.put("/v1/device/usage", json={"day": day, "total_minutes": 90, "blocked_attempts": 0,
                                             "apps": [{"package": "com.roblox.client", "minutes": 90}]}, headers=H(phone))
    assert r.status_code == 204, r.text
    client.put("/v1/device/usage", json={"day": day, "total_minutes": 30, "blocked_attempts": 0, "apps": []}, headers=H(pc))
    assert client.get("/v1/device/state", headers=H(pc)).json()["other_minutes"] == 90
    assert client.get("/v1/device/state", headers=H(phone)).json()["other_minutes"] == 30
    child = client.get(f"/v1/children/{cid}", headers=H(tok)).json()
    assert child["today"]["used_minutes"] == 120
    usage = client.get(f"/v1/children/{cid}/usage?days=1", headers=H(tok)).json()
    assert usage["days"][-1]["total_minutes"] == 120


def test_lock_one_device_and_choose_shared_or_separate_time(client):
    """The parent can lock the phone and leave the computer open (or the other way round)."""
    from aman.app import local_day
    tok = register(client)
    cid = add_child(client, tok)
    phone = pair(client, tok, cid)["token"]
    pc = pair(client, tok, cid)["token"]
    ids = [d["id"] for d in client.get(f"/v1/children/{cid}", headers=H(tok)).json()["devices"]]
    me_phone = client.get("/v1/device/state", headers=H(phone)).json()
    # lock one of the two devices: exactly that one must report the lock
    r = client.post(f"/v1/children/{cid}/lock", json={"minutes": 30, "full": True, "device_id": ids[0]}, headers=H(tok))
    assert r.status_code == 200, r.text
    states = [client.get("/v1/device/state", headers=H(t)).json()["policy"] for t in (phone, pc)]
    locked = [bool(p["lock_until"]) for p in states]
    assert sorted(locked) == [False, True], "exactly one device is locked"
    assert [p["lock_full"] for p in states if p["lock_until"]] == [True]
    child = client.get(f"/v1/children/{cid}", headers=H(tok)).json()
    assert child["locked"] and not child["locked_all"]
    assert sum(1 for d in child["devices"] if d["lock_until"]) == 1
    # locking everything covers both; unlocking everything opens both
    client.post(f"/v1/children/{cid}/lock", json={"minutes": 10}, headers=H(tok))
    assert all(client.get("/v1/device/state", headers=H(t)).json()["policy"]["lock_until"] for t in (phone, pc))
    client.post(f"/v1/children/{cid}/lock", json={"minutes": 0}, headers=H(tok))
    assert not any(client.get("/v1/device/state", headers=H(t)).json()["policy"]["lock_until"] for t in (phone, pc))
    assert not client.get(f"/v1/children/{cid}", headers=H(tok)).json()["locked"]
    assert client.post(f"/v1/children/{cid}/lock", json={"minutes": 5, "device_id": "nope"}, headers=H(tok)).status_code == 404
    # separate daily time: other devices' minutes no longer count
    day = local_day("Europe/Istanbul")
    client.put("/v1/device/usage", json={"day": day, "total_minutes": 50, "blocked_attempts": 0, "apps": []}, headers=H(phone))
    assert client.get("/v1/device/state", headers=H(pc)).json()["other_minutes"] == 50
    pol = client.get(f"/v1/children/{cid}/policy", headers=H(tok)).json()["policy"]
    pol["shared_limit"] = False
    assert client.put(f"/v1/children/{cid}/policy", json=pol, headers=H(tok)).status_code == 200
    assert client.get("/v1/device/state", headers=H(pc)).json()["other_minutes"] == 0
    assert me_phone["other_minutes"] == 0

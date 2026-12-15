"""Weekly family report and its Sunday-evening notice."""
from datetime import datetime, timedelta, timezone

from test_api import H, add_child, client, pair, register  # noqa: F401 - pytest fixture


def test_weekly_report(client):
    tok = register(client)
    cid = add_child(client, tok)
    dtok = pair(client, tok, cid, tz="UTC")["token"]
    today = datetime.now(timezone.utc).date()
    for i, mins in ((0, 60), (1, 90), (8, 50)):
        day = (today - timedelta(days=i)).isoformat()
        r = client.put("/v1/device/usage", headers=H(dtok), json={"day": day, "total_minutes": mins, "blocked_attempts": 2,
                       "apps": [{"package": "com.game", "label": "Game", "minutes": mins, "category": "game"}]})
        assert r.status_code == 204
    t = client.post(f"/v1/children/{cid}/tasks", headers=H(tok), json={"title": "Read", "reward_minutes": 15, "reward_points": 10}).json()
    client.post(f"/v1/tasks/{t['id']}/decide", headers=H(tok), json={"approve": True})
    rep = client.get("/v1/reports/weekly", headers=H(tok)).json()["children"][0]
    assert rep["total_minutes"] == 150 and rep["previous_total_minutes"] == 50 and rep["change_percent"] == 200
    assert rep["average_minutes"] == 21 and len(rep["days"]) == 7 and rep["days"][-1]["total_minutes"] == 60
    assert rep["top_apps"][0]["minutes"] == 150 and rep["categories"] == {"game": 150}
    assert rep["blocked_attempts"] == 4 and rep["tasks_done"] == 1 and rep["points_earned"] == 10 and rep["extra_minutes"] == 15
    assert client.get("/v1/reports/weekly", headers=H(dtok)).status_code in (401, 403)


def test_weekly_notice_once_on_sunday_evening(client):
    tok = register(client)
    cid = add_child(client, tok)
    pair(client, tok, cid, tz="UTC")
    send = client.app.state.send_weekly_notices
    sunday = int(datetime(2026, 12, 13, 19, 0, tzinfo=timezone.utc).timestamp())
    assert send(sunday - 3 * 3600) == 0  # Sunday 16:00: too early
    assert send(sunday - 86400) == 0  # Saturday
    assert send(sunday) == 1
    assert send(sunday + 3600) == 0  # once a week
    assert send(sunday + 7 * 86400) == 1
    ev = client.get("/v1/notifications?alerts_only=true", headers=H(tok)).json()["events"]
    assert [e["kind"] for e in ev].count("weekly_report") == 2

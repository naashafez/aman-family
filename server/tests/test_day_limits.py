"""A different limit for each weekday, and the monthly report."""
from datetime import date, datetime
from zoneinfo import ZoneInfo

from aman.schemas import today_limit
from test_api import H, add_child, client, pair, register  # noqa: F401 - pytest fixture


def local_today() -> date:
    """'Today' where the test phone is (pair() uses Istanbul), which is not always today in UTC."""
    return datetime.now(ZoneInfo("Europe/Istanbul")).date()


def test_today_limit_picks_the_right_rule():
    base = {"daily_limit_minutes": 60, "weekend_limit_minutes": 180, "weekend_days": [5, 6]}
    assert today_limit(base, 1) == 60 and today_limit(base, 5) == 180
    per_day = {**base, "day_limits": [30, 40, 50, 60, 200, None, 90]}
    assert [today_limit(per_day, d) for d in range(1, 8)] == [30, 40, 50, 60, 200, None, 90]


def test_day_limits_saved_and_shown(client):
    tok = register(client)
    cid = add_child(client, tok)
    pol = client.get(f"/v1/children/{cid}/policy", headers=H(tok)).json()["policy"]
    assert pol["day_limits"] is None
    bad = {**pol, "day_limits": [60] * 6}
    assert client.put(f"/v1/children/{cid}/policy", headers=H(tok), json=bad).status_code == 422
    bad = {**pol, "day_limits": [60] * 6 + [2000]}
    assert client.put(f"/v1/children/{cid}/policy", headers=H(tok), json=bad).status_code == 422
    limits = [10, 20, 30, 40, 50, 60, None]
    r = client.put(f"/v1/children/{cid}/policy", headers=H(tok), json={**pol, "day_limits": limits})
    assert r.status_code == 200, r.text
    dtok = pair(client, tok, cid)["token"]
    assert client.get("/v1/device/state", headers=H(dtok)).json()["policy"]["day_limits"] == limits
    kid = client.get(f"/v1/children/{cid}", headers=H(tok)).json()
    assert kid["today"]["limit_minutes"] == limits[local_today().isoweekday() - 1]


def test_monthly_report(client):
    tok = register(client)
    cid = add_child(client, tok)
    dtok = pair(client, tok, cid)["token"]
    client.put("/v1/device/usage", headers=H(dtok), json={"day": local_today().isoformat(), "total_minutes": 90,
                                                         "blocked_attempts": 0, "apps": []})
    rep = client.get("/v1/reports/monthly", headers=H(tok)).json()["children"][0]
    assert len(rep["days"]) == 30 and rep["days"][-1]["total_minutes"] == 90
    assert rep["total_minutes"] == 90 and rep["average_minutes"] == 3

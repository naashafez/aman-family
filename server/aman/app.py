"""AMAN FAMILY API server v2."""

import asyncio
import hmac
import logging
import json
import os
import re
import time
from datetime import date, datetime, timedelta
from pathlib import Path
from typing import Annotated, Callable
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

import anyio

from fastapi import Depends, FastAPI, Header, HTTPException, Request, WebSocket
from fastapi.exceptions import RequestValidationError
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import FileResponse, JSONResponse, RedirectResponse
from fastapi.staticfiles import StaticFiles
from sqlalchemy import delete, func, or_, select
from sqlalchemy import event as sa_event
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session as DbSession
from starlette.concurrency import run_in_threadpool

from . import push
from .calls import CallHub, ice_servers
from .db import (
    Account, ChatFile, ChatKey, ChatMessage, ChatRead, ChatScheduled, Child, LocationPoint, LocationZones, Device, Event, Family, Grant, Invite, Membership, PairingCode, Payment, Session,
    Subscription, Task, Ticket, TicketMessage, TimeRequest, UnlockCode, UsageDay, make_engine, make_sessionmaker, new_id, now,
)
from .schemas import (
    PLANS, AdminReply, CheckoutIn, MessageIn, TestPay, TicketIn,
    AppsBody, BonusBody, ChildIn, ChildPatch, Decision, DeviceEventBody, HealthBody, JoinFamily,
    LockBody, Login, PairBody, PinBody, Policy, Profile, PushToken, Register, RequestIn, TaskDecision,
    TaskIn, TaskSubmit, UnlockBody, UsageBody, default_policy,
    ChatKeyIn, ChatReadIn, ChatSend, LocateIn, LocationIn, ZonesIn, PointsBody, RedeemBody, AppDecision, FindIn, today_limit, ChatScheduleIn,
)
from .security import (
    RateLimiter, digest, hash_password, hash_pin, new_numeric_code, new_token, verify_password,
)

log = logging.getLogger("aman")
VERSION = "2.0.0"
SESSION_TTL = 60 * 60 * 24 * 60
PAIRING_TTL = 15 * 60
INVITE_TTL = 48 * 60 * 60
MAX_CHILDREN = 12
LOW_BATTERY = 15  # percent: the parents hear once when the phone drops to this, unless it is charging
OFFLINE_MINUTES = int(os.environ.get("AMAN_OFFLINE_MINUTES", "90"))
# Protection must stay off this long before the parents are alerted, and one phone alerts at most this often.
PROTECTION_GRACE = int(os.environ.get("AMAN_PROTECTION_GRACE", "180"))
PROTECTION_COOLDOWN = int(os.environ.get("AMAN_PROTECTION_COOLDOWN", "1800"))
PROTECTIONS = ("accessibility", "usage_access", "vpn", "device_admin")
REPORT_WEEKDAY = int(os.environ.get("AMAN_REPORT_WEEKDAY", "7"))  # ISO weekday of the weekly report notice (7 = Sunday)


def fail(code: str, status: int = 400):
    raise HTTPException(status, detail=code)


def tz_of(name: str | None) -> ZoneInfo:
    try:
        return ZoneInfo(name or "UTC")
    except (ZoneInfoNotFoundError, ValueError):
        return ZoneInfo("UTC")


def local_day(tz: str | None, at: int | None = None) -> str:
    return datetime.fromtimestamp(at or time.time(), tz_of(tz)).strftime("%Y-%m-%d")


# Apps made for meeting or chatting with strangers (random video chat, dating, anonymous chat).
RISKY_APP_WORDS = ("omegle", "ome.tv", "chatroulette", "monkey", "wizz", "yubo", "azar", "holla", "livu", "hoop",
                   "tinder", "bumble", "badoo", "kik", "whisper", "tango", "random chat", "stranger", "anonymous chat",
                   "chatspin", "camsurf", "emerald chat", "tellonym", "ask.fm", "sarahah")


def risky_app(package: str, label: str) -> bool:
    text = (package + " " + label).lower()
    return any(w in text for w in RISKY_APP_WORDS)


def loads(s: str | None, default):
    try:
        return json.loads(s) if s else default
    except ValueError:
        return default


def create_app(database_url: str | None = None) -> FastAPI:
    engine = make_engine(database_url)
    Sessions = make_sessionmaker(engine)
    login_limiter = RateLimiter(10, 300)
    code_limiter = RateLimiter(10, 300)
    UNLOCK_CODE_TTL = 10 * 60

    app = FastAPI(title="AMAN FAMILY API", version=VERSION, docs_url="/docs", redoc_url=None)
    app.state.engine = engine
    app.state.limiters = (login_limiter, code_limiter)
    origins = [o for o in os.environ.get("AMAN_CORS_ORIGINS", "").split(",") if o]
    if origins:
        app.add_middleware(CORSMiddleware, allow_origins=origins, allow_methods=["*"],
                           allow_headers=["Authorization", "Content-Type"])

    @app.exception_handler(RequestValidationError)
    async def _validation(_: Request, exc: RequestValidationError):
        fields = [".".join(str(p) for p in e.get("loc", [])[1:]) for e in exc.errors()]
        return JSONResponse({"detail": "invalid_input", "fields": fields}, status_code=422)

    @app.middleware("http")
    async def _headers(request: Request, call_next):
        resp = await call_next(request)
        resp.headers["X-Content-Type-Options"] = "nosniff"
        resp.headers["Referrer-Policy"] = "no-referrer"
        if request.url.path.startswith("/app"):
            # the parent web dashboard: same-origin only, no inline script, not frameable
            resp.headers["Cache-Control"] = "no-cache"
            resp.headers["Content-Security-Policy"] = (
                "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob: https://tile.openstreetmap.org; media-src 'self' blob:; "
                "connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'")
            resp.headers["X-Frame-Options"] = "DENY"
        else:
            resp.headers["Cache-Control"] = "no-store"
        return resp

    # ------------------------------------------------------------ deps ----
    def get_db():
        with Sessions() as db:
            yield db

    Db = Annotated[DbSession, Depends(get_db)]

    def bearer(authorization: str | None, prefix: str) -> str:
        if not authorization or not authorization.startswith("Bearer "):
            fail("unauthorized", 401)
        token = authorization[7:].strip()
        if not token.startswith(prefix + "_"):
            fail("unauthorized", 401)
        return token

    class Ctx:
        def __init__(self, account: Account, family: Family, member: Membership, session: Session):
            self.account, self.family, self.member, self.session = account, family, member, session

    def parent(db: Db, authorization: Annotated[str | None, Header()] = None) -> Ctx:
        token = bearer(authorization, "a")
        s = db.get(Session, digest(token))
        if not s or s.expires < now():
            fail("unauthorized", 401)
        acc = db.get(Account, s.account_id)
        m = db.scalar(select(Membership).where(Membership.account_id == acc.id))
        fam = db.get(Family, m.family_id)
        return Ctx(acc, fam, m, s)

    Parent = Annotated[Ctx, Depends(parent)]

    def device(db: Db, authorization: Annotated[str | None, Header()] = None) -> Device:
        token = bearer(authorization, "d")
        d = db.scalar(select(Device).where(Device.token_hash == digest(token)))
        if not d or d.revoked:
            fail("device_unlinked", 401)
        return d

    Dev = Annotated[Device, Depends(device)]

    # --------------------------------------------------------- helpers ----
    def child_of(db: DbSession, ctx: Ctx, cid: str) -> Child:
        c = db.get(Child, cid)
        if not c or c.family_id != ctx.family.id:
            fail("not_found", 404)
        return c

    def child_tz(db: DbSession, child: Child) -> str:
        d = db.scalar(select(Device).where(Device.child_id == child.id, Device.revoked == 0)
                      .order_by(Device.last_seen.desc()))
        return d.timezone if d else "UTC"

    def emit(db: DbSession, family_id: str, kind: str, child_id: str | None = None,
             data: dict | None = None, actor: str = "", alert: bool = False,
             title: str = "", body: str = "") -> None:
        db.add(Event(family_id=family_id, child_id=child_id, kind=kind, data=json.dumps(data or {}),
                     actor=actor, alert=int(alert)))
        if alert:
            tokens = db.scalars(
                select(Session.push_token).join(Membership, Membership.account_id == Session.account_id)
                .where(Membership.family_id == family_id, Session.push_token.is_not(None),
                       Session.expires > now())).all()
            push.push_async(list(set(tokens)), {"type": "alert", "kind": kind, "child_id": child_id or ""})
            # Parents' apps that are online (kept connected in the background) hear about it at once,
            # without Firebase. Sent after the commit so the app finds the event when it looks.
            accounts = db.scalars(select(Membership.account_id).where(Membership.family_id == family_id)).all()
            live_keys = ["acct:" + a for a in accounts]
            notice = {"t": "alert", "kind": kind, "child": child_id or ""}

            def tell_parents(_session) -> None:
                try:
                    anyio.from_thread.run(hub.notify, live_keys, notice)
                except Exception:  # noqa: BLE001 - best effort; the apps also poll
                    log.debug("alert notice not sent", exc_info=True)

            sa_event.listen(db, "after_commit", tell_parents, once=True)

    def poke(db: DbSession, child_id: str, extra: list[Device] = ()) -> None:
        """Wake the child's phones so a parent action (lock, new rules, extra time) applies in seconds."""
        devs = list(db.scalars(select(Device).where(Device.child_id == child_id, Device.revoked == 0,
                                                    Device.push_token.is_not(None)))) + list(extra)
        push.push_async(list({d.push_token for d in devs if d.push_token}), {"type": "sync"})
        # Phones without Firebase hear it over the live line the app keeps open.
        ids = db.scalars(select(Device.id).where(Device.child_id == child_id, Device.revoked == 0)).all()
        keys = ["dev:" + i for i in ids] + ["dev:" + d.id for d in extra]
        try:
            anyio.from_thread.run(hub.notify, keys, {"t": "sync"})
        except Exception:  # noqa: BLE001 - best effort; the phone also syncs on its own
            log.debug("sync notice not sent", exc_info=True)

    def account_json(a: Account, m: Membership) -> dict:
        return {"id": a.id, "email": a.email, "name": a.name, "locale": a.locale, "role": m.role}

    def device_json(d: Device) -> dict:
        return {"id": d.id, "name": d.name, "model": d.model, "os_version": d.os_version,
                "app_version": d.app_version, "timezone": d.timezone, "last_seen": d.last_seen,
                "health": loads(d.health, {}), "created": d.created,
                "lock_until": d.lock_until if d.lock_until and d.lock_until > now() else None,
                "lock_full": bool(d.lock_full and d.lock_until and d.lock_until > now())}

    def grants_today(db: DbSession, child: Child, day: str) -> list[dict]:
        rows = db.scalars(select(Grant).where(Grant.child_id == child.id, Grant.day == day)).all()
        return [{"minutes": g.minutes, "package": g.package, "source": g.source} for g in rows]

    def child_summary(db: DbSession, c: Child) -> dict:
        tz = child_tz(db, c)
        day = local_day(tz)
        devices = db.scalars(select(Device).where(Device.child_id == c.id, Device.revoked == 0)).all()
        used = db.scalar(select(func.sum(UsageDay.total_minutes))
                         .where(UsageDay.child_id == c.id, UsageDay.day == day)) or 0
        pending = db.scalar(select(func.count()).select_from(TimeRequest)
                            .where(TimeRequest.child_id == c.id, TimeRequest.status == "pending")) or 0
        bonus = sum(g["minutes"] for g in grants_today(db, c, day) if not g["package"])
        policy = loads(c.policy, {})
        return {"id": c.id, "name": c.name, "birth_year": c.birth_year, "avatar": c.avatar,
                "photo": c.photo or 0, "points": c.points, "policy_version": c.policy_version,
                "pending_apps": policy.get("pending_apps", []) if policy.get("approve_new_apps", True) else [],
                "today": {"day": day, "used_minutes": used, "bonus_minutes": bonus,
                          "limit_minutes": today_limit(policy, date.fromisoformat(day).isoweekday())},
                "locked": bool(policy.get("lock_until") and policy["lock_until"] > now())
                or any(d.lock_until and d.lock_until > now() for d in devices),
                "locked_all": bool(policy.get("lock_until") and policy["lock_until"] > now()),
                "pending_requests": pending, "devices": [device_json(d) for d in devices]}

    def policy_dict(c: Child) -> dict:
        """The stored rules with defaults filled in for settings added since they were saved."""
        try:
            return Policy.model_validate(loads(c.policy, {})).model_dump()
        except ValueError:
            return loads(c.policy, {})

    def device_policy(c: Child, d: Device) -> dict:
        """The child's rules as one device applies them: a lock set for this device alone is merged in."""
        pol = policy_dict(c)
        t = now()
        if d.lock_until and d.lock_until > t:
            child_lock = pol.get("lock_until") if (pol.get("lock_until") or 0) > t else None
            pol["lock_until"] = max(d.lock_until, child_lock or 0)
            pol["lock_full"] = bool(d.lock_full) or bool(child_lock and pol.get("lock_full"))
        return pol

    def save_policy(db: DbSession, c: Child, p: Policy) -> None:
        c.policy = p.model_dump_json()
        c.policy_version += 1

    def grant(db: DbSession, child: Child, minutes: int, source: str, package: str | None = None):
        db.add(Grant(child_id=child.id, day=local_day(child_tz(db, child)), minutes=minutes,
                     package=package, source=source))

    def free_child_limit() -> int | None:
        v = os.environ.get("AMAN_FREE_CHILD_LIMIT", "").strip()
        return int(v) if v.isdigit() else None

    def plan_of(db: DbSession, family_id: str) -> dict:
        sub = db.get(Subscription, family_id)
        active = bool(sub and sub.period_end > now())
        return {"plan": sub.plan if active else "free", "premium": active,
                "period_end": sub.period_end if sub else None,
                "cancel_at_period_end": bool(sub and sub.cancel_at_period_end)}

    def issue_session(db: DbSession, acc: Account) -> str:
        token = new_token("a")
        db.add(Session(token_hash=digest(token), account_id=acc.id, expires=now() + SESSION_TTL))
        return token

    def client_ip(request: Request) -> str:
        fwd = request.headers.get("x-forwarded-for") if os.environ.get("AMAN_TRUST_PROXY") else None
        return (fwd.split(",")[0].strip() if fwd else (request.client.host if request.client else "?"))

    # ------------------------------------------------------------ meta ----
    @app.get("/v1/health")
    def health(db: Db):
        db.execute(select(1))
        return {"ok": True, "version": VERSION, "time": now()}

    # ------------------------------------------------------------ app updates ----
    # The newest Android app is published by CI as the GitHub release "android-latest". Phones ask
    # this server (not GitHub) so the source can change later without updating the app.
    update_cache: dict = {"at": 0, "data": None}

    def latest_release() -> dict | None:
        feed = os.environ.get("AMAN_UPDATE_FEED")  # a local JSON file instead of GitHub (tests, own hosting)
        if feed:
            try:
                d = json.loads(Path(feed).read_text())
                return {k: d[k] for k in ("version_code", "version_name", "sha256", "size", "asset")} | {"published": ""}
            except (OSError, ValueError, KeyError):
                return None
        if time.time() - update_cache["at"] < 600:
            return update_cache["data"]
        repo = os.environ.get("AMAN_UPDATE_REPO", "naashafez/aman-family")
        data = update_cache["data"]
        try:
            import urllib.request
            req = urllib.request.Request(f"https://api.github.com/repos/{repo}/releases/tags/android-latest",
                                         headers={"Accept": "application/vnd.github+json", "User-Agent": "aman-server"})
            with urllib.request.urlopen(req, timeout=8) as r:
                rel = json.loads(r.read())
            m = re.search(r"aman-update:\s*(\{.*?\})", rel.get("body") or "")
            info = json.loads(m.group(1)) if m else {}
            asset = next((a for a in rel.get("assets", []) if a.get("name", "").endswith(".apk")), None)
            if asset and isinstance(info.get("version_code"), int) and re.fullmatch(r"[0-9a-f]{64}", info.get("sha256", "")):
                data = {"version_code": info["version_code"], "version_name": str(info.get("version_name", ""))[:40],
                        "sha256": info["sha256"], "size": int(asset.get("size") or 0),
                        "published": rel.get("published_at", ""), "asset": asset["browser_download_url"]}
        except Exception as e:  # GitHub unreachable: keep what we had
            log.warning("update check failed: %s", e)
        update_cache.update(at=time.time(), data=data)
        return data

    @app.get("/v1/app/latest")
    async def app_latest():
        d = await run_in_threadpool(latest_release)
        if not d:
            return {"available": False}
        return {"available": True, **{k: v for k, v in d.items() if k != "asset"}, "url": "/v1/app/download"}

    @app.get("/v1/app/download")
    async def app_download():
        d = await run_in_threadpool(latest_release)
        if not d:
            fail("not_found", 404)
        return RedirectResponse(d["asset"], status_code=302)

    # ------------------------------------------------------------ auth ----
    @app.post("/v1/auth/register", status_code=201)
    def register(body: Register, db: Db, request: Request):
        if not login_limiter.allow("reg:" + client_ip(request)):
            fail("rate_limited", 429)
        email = body.email.lower()
        if db.scalar(select(Account).where(Account.email == email)):
            fail("email_taken", 409)
        acc = Account(email=email, name=body.name, password_hash=hash_password(body.password),
                      locale=body.locale)
        fam = Family(name=body.family_name or body.name)
        db.add_all([acc, fam])
        db.flush()
        m = Membership(family_id=fam.id, account_id=acc.id, role="owner")
        db.add(m)
        token = issue_session(db, acc)
        emit(db, fam.id, "family_created", actor=acc.id)
        try:
            db.commit()
        except IntegrityError:
            db.rollback()
            fail("email_taken", 409)
        return {"token": token, "account": account_json(acc, m)}

    @app.post("/v1/auth/login")
    def login(body: Login, db: Db, request: Request):
        email = body.email.lower()
        if not login_limiter.allow("ip:" + client_ip(request)) or not login_limiter.allow("em:" + email):
            fail("rate_limited", 429)
        acc = db.scalar(select(Account).where(Account.email == email))
        if not verify_password(acc.password_hash if acc else None, body.password):
            fail("invalid_credentials", 401)
        m = db.scalar(select(Membership).where(Membership.account_id == acc.id))
        token = issue_session(db, acc)
        db.commit()
        return {"token": token, "account": account_json(acc, m)}

    @app.post("/v1/auth/logout", status_code=204)
    def logout(ctx: Parent, db: Db):
        db.delete(db.merge(ctx.session))
        db.commit()

    @app.get("/v1/me")
    def me(ctx: Parent):
        return {"account": account_json(ctx.account, ctx.member),
                "family": {"id": ctx.family.id, "name": ctx.family.name, "has_pin": bool(ctx.family.pin_hash)}}

    @app.patch("/v1/me")
    def patch_me(body: Profile, ctx: Parent, db: Db):
        acc = db.merge(ctx.account)
        if body.name is not None:
            acc.name = body.name
        if body.locale is not None:
            acc.locale = body.locale
        db.commit()
        return {"account": account_json(acc, ctx.member)}

    @app.put("/v1/me/push-token", status_code=204)
    def set_push(body: PushToken, ctx: Parent, db: Db):
        db.merge(ctx.session).push_token = body.token
        db.commit()

    @app.get("/v1/me/export")
    def export(ctx: Parent, db: Db):
        children = db.scalars(select(Child).where(Child.family_id == ctx.family.id)).all()
        out = []
        for c in children:
            usage = db.scalars(select(UsageDay).where(UsageDay.child_id == c.id)).all()
            out.append({"child": child_summary(db, c), "policy": policy_dict(c),
                        "usage": [{"day": u.day, "total_minutes": u.total_minutes, "apps": loads(u.apps, [])}
                                  for u in usage]})
        return {"account": account_json(ctx.account, ctx.member), "family": ctx.family.name,
                "children": out, "exported": now()}

    @app.delete("/v1/me", status_code=204)
    def delete_me(ctx: Parent, db: Db):
        """Delete the account. An owner deletion removes the whole family and all its data."""
        if ctx.member.role == "owner":
            fid = ctx.family.id
            chat_purge(db, fid)
            child_ids = db.scalars(select(Child.id).where(Child.family_id == fid)).all()
            for model in (UsageDay, Grant, TimeRequest, Task, PairingCode, UnlockCode, Device):
                db.execute(delete(model).where(model.child_id.in_(child_ids)))
            db.execute(delete(Child).where(Child.family_id == fid))
            db.execute(delete(Event).where(Event.family_id == fid))
            db.execute(delete(Invite).where(Invite.family_id == fid))
            tids = db.scalars(select(Ticket.id).where(Ticket.family_id == fid)).all()
            db.execute(delete(TicketMessage).where(TicketMessage.ticket_id.in_(tids)))
            for model in (Ticket, Payment, Subscription):
                db.execute(delete(model).where(model.family_id == fid))
            members = db.scalars(select(Membership.account_id).where(Membership.family_id == fid)).all()
            db.execute(delete(Membership).where(Membership.family_id == fid))
            db.execute(delete(Session).where(Session.account_id.in_(members)))
            db.execute(delete(Account).where(Account.id.in_(members)))
            db.execute(delete(Family).where(Family.id == fid))
        else:
            db.execute(delete(ChatKey).where(ChatKey.member == "acct:" + ctx.account.id))
            db.execute(delete(Session).where(Session.account_id == ctx.account.id))
            db.execute(delete(Membership).where(Membership.account_id == ctx.account.id))
            db.execute(delete(Account).where(Account.id == ctx.account.id))
        db.commit()

    # ---------------------------------------------------------- family ----
    @app.get("/v1/family")
    def family(ctx: Parent, db: Db):
        rows = db.execute(select(Account, Membership).join(Membership, Membership.account_id == Account.id)
                          .where(Membership.family_id == ctx.family.id)).all()
        children = db.scalars(select(Child).where(Child.family_id == ctx.family.id)
                              .order_by(Child.created)).all()
        unread = db.scalar(select(func.count()).select_from(Event).where(
            Event.family_id == ctx.family.id, Event.alert == 1, Event.read == 0)) or 0
        return {"id": ctx.family.id, "name": ctx.family.name, "has_pin": bool(ctx.family.pin_hash),
                "plan": plan_of(db, ctx.family.id),
                "guardians": [account_json(a, m) for a, m in rows],
                "children": [child_summary(db, c) for c in children], "unread_alerts": unread}

    @app.put("/v1/family/pin", status_code=204)
    def set_pin(body: PinBody, ctx: Parent, db: Db):
        fam = db.merge(ctx.family)
        fam.pin_hash = hash_pin(body.pin)
        for c in db.scalars(select(Child).where(Child.family_id == fam.id)):
            c.policy_version += 1  # make devices refetch the new PIN hash
        emit(db, fam.id, "pin_changed", actor=ctx.account.id)
        db.commit()
        for c in db.scalars(select(Child).where(Child.family_id == fam.id)):
            poke(db, c.id)

    @app.post("/v1/family/invites")
    def invite(ctx: Parent, db: Db):
        if ctx.member.role != "owner":
            fail("forbidden", 403)
        code = new_numeric_code(8)
        db.add(Invite(code_hash=digest("inv:" + code), family_id=ctx.family.id, expires=now() + INVITE_TTL))
        db.commit()
        return {"code": code, "expires": now() + INVITE_TTL}

    @app.post("/v1/family/join")
    def join(body: JoinFamily, ctx: Parent, db: Db, request: Request):
        if not code_limiter.allow("join:" + client_ip(request)):
            fail("rate_limited", 429)
        inv = db.get(Invite, digest("inv:" + body.code))
        if not inv or inv.used or inv.expires < now():
            fail("invalid_code", 404)
        if db.scalar(select(func.count()).select_from(Child).where(Child.family_id == ctx.family.id)):
            fail("family_not_empty", 409)
        inv.used = 1
        old = ctx.family.id
        m = db.merge(ctx.member)
        m.family_id, m.role = inv.family_id, "guardian"
        db.flush()
        if not db.scalar(select(func.count()).select_from(Membership).where(Membership.family_id == old)):
            db.execute(delete(Event).where(Event.family_id == old))
            db.execute(delete(Family).where(Family.id == old))
        emit(db, inv.family_id, "guardian_joined", data={"name": ctx.account.name}, actor=ctx.account.id,
             alert=True, title="AMAN", body=ctx.account.name)
        db.commit()
        return {"family_id": inv.family_id}

    @app.delete("/v1/family/guardians/{account_id}", status_code=204)
    def remove_guardian(account_id: str, ctx: Parent, db: Db):
        if ctx.member.role != "owner" or account_id == ctx.account.id:
            fail("forbidden", 403)
        m = db.scalar(select(Membership).where(Membership.account_id == account_id,
                                               Membership.family_id == ctx.family.id))
        if not m:
            fail("not_found", 404)
        db.execute(delete(Session).where(Session.account_id == account_id))
        fam = Family(name=db.get(Account, account_id).name)
        db.add(fam)
        db.flush()
        m.family_id, m.role = fam.id, "owner"
        emit(db, ctx.family.id, "guardian_removed", actor=ctx.account.id)
        db.commit()

    # -------------------------------------------------------- children ----
    @app.post("/v1/children", status_code=201)
    def add_child(body: ChildIn, ctx: Parent, db: Db):
        n = db.scalar(select(func.count()).select_from(Child).where(Child.family_id == ctx.family.id))
        if n >= MAX_CHILDREN:
            fail("too_many_children", 409)
        free_limit = free_child_limit()
        if free_limit is not None and n >= free_limit and not plan_of(db, ctx.family.id)["premium"]:
            fail("plan_limit", 402)
        c = Child(family_id=ctx.family.id, name=body.name, birth_year=body.birth_year, avatar=body.avatar,
                  policy=default_policy().model_dump_json())
        db.add(c)
        db.flush()
        emit(db, ctx.family.id, "child_added", c.id, {"name": c.name}, ctx.account.id)
        db.commit()
        return child_summary(db, c)

    @app.get("/v1/children/{cid}")
    def get_child(cid: str, ctx: Parent, db: Db):
        c = child_of(db, ctx, cid)
        apps: dict[str, dict] = {}
        for d in db.scalars(select(Device).where(Device.child_id == c.id, Device.revoked == 0)):
            for a in loads(d.apps, []):
                apps.setdefault(a["package"], a)
        return {**child_summary(db, c), "policy": policy_dict(c),
                "apps": sorted(apps.values(), key=lambda a: a.get("label", "").lower())}

    @app.patch("/v1/children/{cid}")
    def patch_child(cid: str, body: ChildPatch, ctx: Parent, db: Db):
        c = child_of(db, ctx, cid)
        for k, v in body.model_dump(exclude_unset=True).items():
            if v is not None or k == "birth_year":
                setattr(c, k, v)
        db.commit()
        return child_summary(db, c)

    @app.delete("/v1/children/{cid}", status_code=204)
    def delete_child(cid: str, ctx: Parent, db: Db):
        c = child_of(db, ctx, cid)
        chat_purge(db, ctx.family.id, c.id)
        photo_path(c.id).unlink(missing_ok=True)
        for model in (UsageDay, Grant, TimeRequest, Task, PairingCode, UnlockCode, Device):
            db.execute(delete(model).where(model.child_id == c.id))
        db.delete(c)
        emit(db, ctx.family.id, "child_removed", cid, {"name": c.name}, ctx.account.id)
        db.commit()

    @app.get("/v1/children/{cid}/policy")
    def get_policy(cid: str, ctx: Parent, db: Db):
        c = child_of(db, ctx, cid)
        return {"version": c.policy_version, "policy": policy_dict(c)}

    @app.put("/v1/children/{cid}/policy")
    def put_policy(cid: str, body: Policy, ctx: Parent, db: Db):
        c = child_of(db, ctx, cid)
        # apps waiting for approval change only through their own decision, never by a stale full save
        body.pending_apps = policy_dict(c).get("pending_apps", [])
        save_policy(db, c, body)
        emit(db, ctx.family.id, "policy_updated", c.id, {"version": c.policy_version}, ctx.account.id)
        db.commit()
        poke(db, c.id)
        return {"version": c.policy_version, "policy": policy_dict(c)}

    @app.post("/v1/children/{cid}/lock")
    def lock(cid: str, body: LockBody, ctx: Parent, db: Db):
        c = child_of(db, ctx, cid)
        p = Policy.model_validate(loads(c.policy, {}))
        until = now() + body.minutes * 60 if body.minutes else None
        full = bool(body.minutes and body.full)
        devices = db.scalars(select(Device).where(Device.child_id == c.id, Device.revoked == 0)).all()
        if body.device_id:
            # one phone or computer only; the child's other devices keep their own state
            d = next((x for x in devices if x.id == body.device_id), None)
            if not d:
                fail("not_found", 404)
            d.lock_until, d.lock_full = until, int(full)
            save_policy(db, c, p)  # new version: the device picks the change up at once
            data = {"minutes": body.minutes, "full": full, "device": d.name}
        else:
            p.lock_until, p.lock_full = until, full
            save_policy(db, c, p)
            if not body.minutes:  # "unlock" without a device opens every device
                for d in devices:
                    d.lock_until, d.lock_full = None, 0
            data = {"minutes": body.minutes, "full": full}
        if not body.minutes:
            db.execute(delete(UnlockCode).where(UnlockCode.child_id == c.id))
        emit(db, ctx.family.id, "locked" if body.minutes else "unlocked", c.id, data, ctx.account.id)
        db.commit()
        poke(db, c.id)
        return {"lock_until": until, "version": c.policy_version}

    @app.post("/v1/children/{cid}/bonus", status_code=201)
    def bonus(cid: str, body: BonusBody, ctx: Parent, db: Db):
        c = child_of(db, ctx, cid)
        grant(db, c, body.minutes, "manual")
        emit(db, ctx.family.id, "bonus_granted", c.id, {"minutes": body.minutes}, ctx.account.id)
        db.commit()
        poke(db, c.id)
        return child_summary(db, c)

    @app.post("/v1/children/{cid}/points")
    def give_points(cid: str, body: PointsBody, ctx: Parent, db: Db):
        """A parent adds points for good behaviour (or takes some back)."""
        c = child_of(db, ctx, cid)
        c.points = max(0, c.points + body.delta)
        emit(db, ctx.family.id, "points_given", c.id, {"points": body.delta, "reason": body.reason}, ctx.account.id)
        db.commit()
        poke(db, c.id)
        return {"points": c.points}

    @app.post("/v1/device/redeem")
    def redeem_points(body: RedeemBody, d: Dev, db: Db):
        """The child swaps points for extra time today, within the limits the parents set."""
        c = db.get(Child, d.child_id)
        rw = device_policy(c, d).get("rewards") or {}
        if not rw.get("enabled", True):
            fail("forbidden", 403)
        cost = -(-body.minutes * int(rw.get("cost_15", 20)) // 15)
        day = local_day(child_tz(db, c))
        used = db.scalar(select(func.coalesce(func.sum(Grant.minutes), 0)).where(
            Grant.child_id == c.id, Grant.day == day, Grant.source == "points")) or 0
        if used + body.minutes > int(rw.get("daily_max_minutes", 60)):
            fail("redeem_limit", 409)
        if c.points < cost:
            fail("not_enough_points", 409)
        c.points -= cost
        grant(db, c, body.minutes, "points")
        emit(db, c.family_id, "points_redeemed", c.id, {"minutes": body.minutes, "points": cost}, "device:" + d.id)
        db.commit()
        poke(db, c.id)
        return {"points": c.points, "minutes": body.minutes, "cost": cost}

    @app.post("/v1/children/{cid}/pairing-code")
    def pairing_code(cid: str, ctx: Parent, db: Db):
        c = child_of(db, ctx, cid)
        db.execute(delete(PairingCode).where(PairingCode.child_id == c.id))
        code = new_numeric_code(8)
        db.add(PairingCode(code_hash=digest("pair:" + code), child_id=c.id, expires=now() + PAIRING_TTL))
        db.commit()
        return {"code": code, "expires": now() + PAIRING_TTL}

    @app.get("/v1/children/{cid}/usage")
    def usage(cid: str, ctx: Parent, db: Db, days: int = 7):
        c = child_of(db, ctx, cid)
        days = max(1, min(days, 60))
        tz = child_tz(db, c)
        today = datetime.now(tz_of(tz)).date()
        wanted = [(today - timedelta(days=i)).isoformat() for i in range(days)][::-1]
        rows = db.scalars(select(UsageDay).where(UsageDay.child_id == c.id, UsageDay.day.in_(wanted))).all()
        by_day: dict[str, dict] = {d: {"day": d, "total_minutes": 0, "blocked_attempts": 0, "apps": {}}
                                   for d in wanted}
        for r in rows:
            e = by_day[r.day]
            e["total_minutes"] += r.total_minutes  # all of the child's phones and computers together
            e["blocked_attempts"] += r.blocked_attempts
            for a in loads(r.apps, []):
                cur = e["apps"].setdefault(a["package"], {**a, "minutes": 0})
                cur["minutes"] += a["minutes"]
        totals: dict[str, dict] = {}
        series = []
        for d in wanted:
            e = by_day[d]
            apps = sorted(e["apps"].values(), key=lambda a: -a["minutes"])
            for a in apps:
                t = totals.setdefault(a["package"], {**a, "minutes": 0})
                t["minutes"] += a["minutes"]
            series.append({**e, "apps": apps[:20]})
        top = sorted(totals.values(), key=lambda a: -a["minutes"])[:15]
        return {"days": series, "top_apps": top,
                "average_minutes": round(sum(s["total_minutes"] for s in series) / len(series))}

    # ------------------------------------------------------- weekly report ----
    def weekly_report(db: DbSession, c: Child, span: int = 7) -> dict:
        """The last [span] days of one child (7 for the week, 30 for the month), compared with the span before."""
        tz = child_tz(db, c)
        today = datetime.now(tz_of(tz)).date()
        days = [(today - timedelta(days=i)).isoformat() for i in range(span * 2)][::-1]
        prev_days, week = days[:span], days[span:]
        rows = db.scalars(select(UsageDay).where(UsageDay.child_id == c.id, UsageDay.day.in_(days))).all()
        per_day = {d: 0 for d in days}
        apps: dict[str, dict] = {}
        cats: dict[str, int] = {}
        blocked = 0
        for r in rows:
            per_day[r.day] += r.total_minutes
            if r.day in week:
                blocked += r.blocked_attempts
                for a in loads(r.apps, []):
                    cur = apps.setdefault(a["package"], {"package": a["package"], "label": a.get("label", ""),
                                                         "category": a.get("category", "other"), "minutes": 0})
                    cur["minutes"] += a["minutes"]
                    cats[a.get("category") or "other"] = cats.get(a.get("category") or "other", 0) + a["minutes"]
        total = sum(per_day[d] for d in week)
        prev = sum(per_day[d] for d in prev_days)
        start = int(datetime.fromisoformat(week[0]).replace(tzinfo=tz_of(tz)).timestamp())
        done = db.scalars(select(Task).where(Task.child_id == c.id, Task.status == "approved",
                                             Task.decided >= start)).all()
        extra = db.scalar(select(func.coalesce(func.sum(Grant.minutes), 0)).where(
            Grant.child_id == c.id, Grant.day.in_(week))) or 0
        alert_rows = db.execute(select(Event.kind, func.count()).where(
            Event.child_id == c.id, Event.alert == 1, Event.created >= start,
            Event.kind.in_(("sos", "tamper_attempt", "protection_off", "device_offline", "battery_low", "power_off",
                           "zone_alarm", "off_route")))
            .group_by(Event.kind)).all()
        return {
            "from": week[0], "to": week[-1],
            "days": [{"day": d, "total_minutes": per_day[d]} for d in week],
            "total_minutes": total, "average_minutes": round(total / span),
            "previous_total_minutes": prev,
            "change_percent": round((total - prev) * 100 / prev) if prev else None,
            "top_apps": sorted(apps.values(), key=lambda a: -a["minutes"])[:5],
            "categories": dict(sorted(cats.items(), key=lambda kv: -kv[1])),
            "blocked_attempts": blocked,
            "tasks_done": len(done), "points_earned": sum(t.reward_points for t in done),
            "extra_minutes": int(extra), "points": c.points,
            "alerts": {k: n for k, n in alert_rows},
        }

    @app.get("/v1/reports/weekly")
    def weekly(ctx: Parent, db: Db):
        kids = db.scalars(select(Child).where(Child.family_id == ctx.family.id).order_by(Child.created)).all()
        return {"children": [{"id": c.id, "name": c.name, "avatar": c.avatar, "photo": c.photo or 0,
                              **weekly_report(db, c)} for c in kids]}

    @app.get("/v1/reports/monthly")
    def monthly(ctx: Parent, db: Db):
        kids = db.scalars(select(Child).where(Child.family_id == ctx.family.id).order_by(Child.created)).all()
        return {"children": [{"id": c.id, "name": c.name, "avatar": c.avatar, "photo": c.photo or 0,
                              **weekly_report(db, c, 30)} for c in kids]}

    @app.delete("/v1/devices/{did}", status_code=204)
    def unlink_device(did: str, ctx: Parent, db: Db):
        d = db.get(Device, did)
        if not d or db.get(Child, d.child_id).family_id != ctx.family.id:
            fail("not_found", 404)
        d.revoked = 1
        emit(db, ctx.family.id, "device_unlinked", d.child_id, {"name": d.name}, ctx.account.id)
        db.commit()
        poke(db, d.child_id, [d])  # the phone learns at once that it was unlinked

    # ------------------------------------------------- requests & tasks ----
    def request_json(r: TimeRequest, child_name: str = "") -> dict:
        return {"id": r.id, "child_id": r.child_id, "child_name": child_name, "kind": r.kind,
                "minutes": r.minutes, "package": r.package, "reason": r.reason, "status": r.status,
                "granted_minutes": r.granted_minutes, "day": r.day, "created": r.created, "decided": r.decided}

    def task_json(t: Task) -> dict:
        return {"id": t.id, "child_id": t.child_id, "title": t.title, "reward_minutes": t.reward_minutes,
                "reward_points": t.reward_points, "status": t.status, "note": t.note, "due": t.due,
                "created": t.created, "submitted": t.submitted, "decided": t.decided}

    @app.get("/v1/requests")
    def list_requests(ctx: Parent, db: Db, status: str = "pending"):
        q = (select(TimeRequest, Child.name).join(Child, Child.id == TimeRequest.child_id)
             .where(Child.family_id == ctx.family.id))
        if status != "all":
            q = q.where(TimeRequest.status == status)
        rows = db.execute(q.order_by(TimeRequest.created.desc()).limit(100)).all()
        return {"requests": [request_json(r, n) for r, n in rows]}

    @app.post("/v1/requests/{rid}/decide")
    def decide(rid: str, body: Decision, ctx: Parent, db: Db):
        r = db.get(TimeRequest, rid)
        c = db.get(Child, r.child_id) if r else None
        if not r or c.family_id != ctx.family.id:
            fail("not_found", 404)
        if r.status != "pending":
            fail("already_decided", 409)
        r.status = "approved" if body.approve else "denied"
        r.decided, r.decided_by = now(), ctx.account.id
        out_code = None
        if body.approve and r.kind == "unlock_code":
            # The code exists only because the child asked; the parent reads it out to the child.
            out_code = new_numeric_code(6)
            db.execute(delete(UnlockCode).where(UnlockCode.child_id == c.id))
            db.add(UnlockCode(child_id=c.id, code_hash=digest(f"unlock:{c.id}:{out_code}"),
                              expires=now() + UNLOCK_CODE_TTL))
        elif body.approve:
            r.granted_minutes = body.minutes or r.minutes
            grant(db, c, r.granted_minutes, "request", r.package if r.kind == "unblock_app" else None)
        emit(db, ctx.family.id, "request_" + r.status, c.id,
             {"minutes": r.granted_minutes, "package": r.package, "kind": r.kind}, ctx.account.id)
        db.commit()
        poke(db, c.id)
        out = request_json(r, c.name)
        if out_code:
            out["unlock_code"], out["expires"] = out_code, now() + UNLOCK_CODE_TTL
        return out

    @app.get("/v1/children/{cid}/tasks")
    def list_tasks(cid: str, ctx: Parent, db: Db):
        c = child_of(db, ctx, cid)
        rows = db.scalars(select(Task).where(Task.child_id == c.id).order_by(Task.created.desc()).limit(100))
        return {"tasks": [task_json(t) for t in rows], "points": c.points}

    @app.post("/v1/children/{cid}/tasks", status_code=201)
    def add_task(cid: str, body: TaskIn, ctx: Parent, db: Db):
        c = child_of(db, ctx, cid)
        t = Task(child_id=c.id, **body.model_dump())
        db.add(t)
        emit(db, ctx.family.id, "task_created", c.id, {"title": t.title}, ctx.account.id)
        db.commit()
        poke(db, c.id)
        return task_json(t)

    @app.post("/v1/tasks/{tid}/decide")
    def decide_task(tid: str, body: TaskDecision, ctx: Parent, db: Db):
        t = db.get(Task, tid)
        c = db.get(Child, t.child_id) if t else None
        if not t or c.family_id != ctx.family.id:
            fail("not_found", 404)
        if t.status not in ("submitted", "open"):
            fail("already_decided", 409)
        t.status = "approved" if body.approve else ("open" if t.status == "submitted" else "rejected")
        t.decided = now()
        if body.approve:
            c.points += t.reward_points
            if t.reward_minutes:
                grant(db, c, t.reward_minutes, "task")
        emit(db, ctx.family.id, "task_" + t.status, c.id, {"title": t.title}, ctx.account.id)
        db.commit()
        poke(db, c.id)
        return task_json(t)

    @app.delete("/v1/tasks/{tid}", status_code=204)
    def delete_task(tid: str, ctx: Parent, db: Db):
        t = db.get(Task, tid)
        if not t or db.get(Child, t.child_id).family_id != ctx.family.id:
            fail("not_found", 404)
        db.delete(t)
        db.commit()

    # --------------------------------------------------- notifications ----
    @app.get("/v1/notifications")
    def notifications(ctx: Parent, db: Db, alerts_only: bool = False, limit: int = 50):
        q = select(Event).where(Event.family_id == ctx.family.id, Event.hidden == 0)
        if alerts_only:
            q = q.where(Event.alert == 1)
        rows = db.scalars(q.order_by(Event.created.desc()).limit(max(1, min(limit, 200)))).all()
        names = dict(db.execute(select(Child.id, Child.name).where(Child.family_id == ctx.family.id)).all())
        return {"events": [{"id": e.id, "kind": e.kind, "child_id": e.child_id,
                            "child_name": names.get(e.child_id, ""), "data": loads(e.data, {}),
                            "alert": bool(e.alert), "read": bool(e.read), "created": e.created} for e in rows]}

    @app.post("/v1/notifications/read", status_code=204)
    def read_all(ctx: Parent, db: Db):
        for e in db.scalars(select(Event).where(Event.family_id == ctx.family.id, Event.read == 0)):
            e.read = 1
        db.commit()

    @app.delete("/v1/notifications/{eid}", status_code=204)
    def clear_one(eid: str, ctx: Parent, db: Db):
        e = db.get(Event, eid)
        if not e or e.family_id != ctx.family.id:
            fail("not_found", 404)
        e.hidden, e.read = 1, 1
        db.commit()

    @app.delete("/v1/notifications", status_code=204)
    def clear_all(ctx: Parent, db: Db):
        for e in db.scalars(select(Event).where(Event.family_id == ctx.family.id, Event.hidden == 0)):
            e.hidden, e.read = 1, 1
        db.commit()

    # ---------------------------------------------------------- device ----
    @app.post("/v1/device/pair", status_code=201)
    def pair(body: PairBody, db: Db, request: Request):
        if not code_limiter.allow("pair:" + client_ip(request)):
            fail("rate_limited", 429)
        pc = db.get(PairingCode, digest("pair:" + body.code))
        if not pc or pc.used or pc.expires < now():
            fail("invalid_code", 404)
        pc.used = 1
        c = db.get(Child, pc.child_id)
        token = new_token("d")
        d = Device(child_id=c.id, name=body.name, model=body.model, os_version=body.os_version,
                   app_version=body.app_version, timezone=str(tz_of(body.timezone)), token_hash=digest(token))
        db.add(d)
        db.flush()
        emit(db, c.family_id, "device_paired", c.id, {"name": d.name, "model": d.model}, "device:" + d.id,
             alert=True, title="AMAN", body=f"{c.name}: {d.name}")
        db.commit()
        return {"token": token, "device_id": d.id, **device_state(d, db)}

    @app.get("/v1/device/state")
    def device_state(d: Dev, db: Db):
        c = db.get(Child, d.child_id)
        fam = db.get(Family, c.family_id)
        day = local_day(d.timezone)
        tasks = db.scalars(select(Task).where(Task.child_id == c.id, Task.status.in_(("open", "submitted")))
                           .order_by(Task.created.desc()).limit(50)).all()
        reqs = db.scalars(select(TimeRequest).where(TimeRequest.child_id == c.id)
                          .order_by(TimeRequest.created.desc()).limit(10)).all()
        # The daily limit is for the child, not per device: time used today on the child's other phones and
        # computers counts too, so moving to another device does not start a fresh allowance.
        pol = device_policy(c, d)
        other = 0
        if pol.get("shared_limit", True):
            other = db.scalar(select(func.coalesce(func.sum(UsageDay.total_minutes), 0)).where(
                UsageDay.child_id == c.id, UsageDay.day == day, UsageDay.device_id != d.id)) or 0
        d.last_seen = now()
        db.commit()
        return {"child": {"id": c.id, "name": c.name, "avatar": c.avatar, "photo": c.photo or 0, "points": c.points},
                "other_minutes": int(other),
                "zones_version": db.scalar(select(LocationZones.version).where(LocationZones.child_id == c.id)) or 0,
                "policy_version": c.policy_version, "policy": pol, "pin_hash": fam.pin_hash,
                "day": day, "grants": grants_today(db, c, day), "tasks": [task_json(t) for t in tasks],
                "requests": [request_json(r) for r in reqs], "server_time": now()}

    @app.put("/v1/device/apps", status_code=204)
    def device_apps(body: AppsBody, d: Dev, db: Db):
        old = {a["package"] for a in loads(d.apps, [])}
        new = [a.model_dump() for a in body.apps if not a.system]
        d.apps = json.dumps(new)
        changed = False
        if old:  # the first list after pairing is not "new apps"
            c = db.get(Child, d.child_id)
            added = [a for a in new if a["package"] not in old][:10]
            pol = policy_dict(c)
            decided = {r["package"] for r in pol.get("app_rules", [])} | set(pol.get("always_allowed", []))
            for a in added:
                risky = risky_app(a["package"], a["label"])
                # A new app waits for a parent's yes, unless the parents already decided about it.
                wait = bool(pol.get("approve_new_apps", True)) and a["package"] not in decided
                if wait and a["package"] not in pol.get("pending_apps", []) and len(pol.get("pending_apps", [])) < 100:
                    pol.setdefault("pending_apps", []).append(a["package"])
                    changed = True
                emit(db, c.family_id, "app_installed", c.id,
                     {"device": d.name, "package": a["package"], "label": a["label"], "risky": risky, "pending": wait},
                     "device:" + d.id, alert=True, title="AMAN", body=f"{c.name}: {a['label']}")
            if changed:
                save_policy(db, c, Policy.model_validate(pol))
        db.commit()
        if changed:
            poke(db, d.child_id)

    @app.post("/v1/children/{cid}/apps/decision")
    def app_decision(cid: str, body: AppDecision, ctx: Parent, db: Db):
        """A parent answers a new app: allow it, or keep it blocked."""
        c = child_of(db, ctx, cid)
        pol = policy_dict(c)
        pol["pending_apps"] = [p for p in pol.get("pending_apps", []) if p != body.package]
        rules = [r for r in pol.get("app_rules", []) if r["package"] != body.package]
        if not body.allow:
            rules.append({"package": body.package, "mode": "block", "limit_minutes": None})
        pol["app_rules"] = rules
        save_policy(db, c, Policy.model_validate(pol))
        label = next((a.get("label", "") for dv in db.scalars(select(Device).where(Device.child_id == c.id))
                      for a in loads(dv.apps, []) if a.get("package") == body.package), "")
        emit(db, ctx.family.id, "app_allowed" if body.allow else "app_blocked", c.id,
             {"package": body.package, "label": label}, ctx.account.id)
        db.commit()
        poke(db, c.id)
        return {"version": c.policy_version, "policy": policy_dict(c)}

    @app.put("/v1/device/usage", status_code=204)
    def device_usage(body: UsageBody, d: Dev, db: Db):
        row = db.scalar(select(UsageDay).where(UsageDay.device_id == d.id, UsageDay.day == body.day))
        if not row:
            row = UsageDay(device_id=d.id, child_id=d.child_id, day=body.day)
            db.add(row)
        row.total_minutes = body.total_minutes
        row.apps = json.dumps([a.model_dump() for a in sorted(body.apps, key=lambda a: -a.minutes)[:100]])
        row.blocked_attempts = body.blocked_attempts
        row.updated = now()
        d.last_seen = now()
        db.commit()

    @app.put("/v1/device/health", status_code=204)
    def device_health(body: HealthBody, d: Dev, db: Db):
        old = loads(d.health, {})
        new = body.model_dump()
        d.health = json.dumps(new)
        d.app_version, d.timezone, d.last_seen = body.app_version, str(tz_of(body.timezone)), now()
        # A protection that drops for a moment (the phone restarting the app, an update) is not worth an alert:
        # remember when it went and tell the parents only if it is still off a few minutes later.
        st = loads(d.prot_state, {}) or {}
        gone, told = st.get("lost", {}), st.get("told", [])
        for k in PROTECTIONS:
            if new[k]:
                gone.pop(k, None)
                told = [x for x in told if x != k]
            elif old.get(k) and k not in gone:
                gone[k] = now()
        st["lost"], st["told"] = gone, told
        d.prot_state = json.dumps(st)
        bat, was = new.get("battery"), old.get("battery")
        if (bat is not None and bat <= LOW_BATTERY and not new.get("charging")
                and (was is None or was > LOW_BATTERY or old.get("charging"))):
            c = db.get(Child, d.child_id)
            emit(db, c.family_id, "battery_low", c.id, {"device": d.name, "battery": bat}, "device:" + d.id,
                 alert=True, title="AMAN", body=f"{c.name}: {bat}%")
        tell_lost(db, d, now())
        db.commit()

    @app.post("/v1/device/events", status_code=204)
    def device_event(body: DeviceEventBody, d: Dev, db: Db):
        c = db.get(Child, d.child_id)
        alert = body.kind in ("tamper_attempt", "protection_off", "sos", "limit_reached", "power_off", "unknown_call",
                              "risk_alert", "zone_alarm", "off_route", "checkin_ok", "checkin_pickup", "checkin_late",
                              "phone_found")
        data = {"device": d.name, "package": body.package, "detail": body.detail}
        if body.kind == "risk_alert":
            # only the kind of danger is ever sent, never the messages
            if body.detail not in ("grooming", "bullying", "self_harm"):
                fail("invalid_input", 422)
            data["label"] = next((a.get("label", "") for a in loads(d.apps, []) if a.get("package") == body.package), "")
        if body.kind == "power_off":
            data["battery"] = loads(d.health, {}).get("battery")
            d.last_seen = now()
            d.offline_alerted = d.last_seen  # the parents already know why it went quiet
        emit(db, c.family_id, body.kind, c.id, data,
             "device:" + d.id, alert=alert, title="AMAN", body=f"{c.name}: {body.kind}")
        db.commit()

    @app.post("/v1/device/requests", status_code=201)
    def device_request(body: RequestIn, d: Dev, db: Db):
        c = db.get(Child, d.child_id)
        pending = db.scalar(select(func.count()).select_from(TimeRequest).where(
            TimeRequest.child_id == c.id, TimeRequest.status == "pending")) or 0
        if pending >= 3:
            fail("too_many_pending", 429)
        if body.kind == "unblock_app" and not body.package:
            fail("package_required", 422)
        if body.kind == "unlock_code":
            # One open unlock request at a time; asking again just reminds the parent.
            db.execute(delete(TimeRequest).where(TimeRequest.child_id == c.id, TimeRequest.kind == "unlock_code",
                                                 TimeRequest.status == "pending"))
        r = TimeRequest(child_id=c.id, device_id=d.id, kind=body.kind, minutes=body.minutes,
                        package=body.package, reason=body.reason, day=local_day(d.timezone))
        db.add(r)
        emit(db, c.family_id, "time_request", c.id, {"minutes": r.minutes, "reason": r.reason,
                                                       "package": r.package, "kind": r.kind}, "device:" + d.id,
             alert=True, title="AMAN",
             body=f"{c.name}: 🔑" if r.kind == "unlock_code" else f"{c.name}: +{r.minutes}")
        db.commit()
        return request_json(r, c.name)

    @app.post("/v1/device/unlock")
    def device_unlock(body: UnlockBody, d: Dev, db: Db, request: Request):
        if not code_limiter.allow("unlock:" + d.id):
            fail("rate_limited", 429)
        c = db.get(Child, d.child_id)
        uc = db.get(UnlockCode, c.id)
        if not uc or uc.expires < now():
            fail("invalid_code", 404)
        if not hmac.compare_digest(uc.code_hash, digest(f"unlock:{c.id}:{body.code}")):
            uc.attempts += 1
            if uc.attempts >= 5:
                db.delete(uc)  # too many guesses: the parent has to create a new code
            db.commit()
            fail("invalid_code", 404)
        db.delete(uc)
        p = Policy.model_validate(loads(c.policy, {}))
        p.lock_until, p.lock_full = None, False
        save_policy(db, c, p)
        d.lock_until, d.lock_full = None, 0  # this device opens; a lock on another device stays
        emit(db, c.family_id, "unlocked_by_code", c.id, {"device": d.name}, "device:" + d.id,
             alert=True, title="AMAN", body=f"{c.name}: 🔓")
        db.commit()
        poke(db, c.id)
        return {"version": c.policy_version, "policy": device_policy(c, d)}

    @app.delete("/v1/device/requests/{rid}", status_code=204)
    def withdraw_request(rid: str, d: Dev, db: Db):
        r = db.get(TimeRequest, rid)
        if not r or r.child_id != d.child_id:
            fail("not_found", 404)
        if r.status == "pending":
            r.status = "withdrawn"
            db.commit()

    @app.post("/v1/device/tasks/{tid}/submit")
    def submit_task(tid: str, body: TaskSubmit, d: Dev, db: Db):
        t = db.get(Task, tid)
        if not t or t.child_id != d.child_id:
            fail("not_found", 404)
        if t.status != "open":
            fail("not_open", 409)
        t.status, t.note, t.submitted = "submitted", body.note, now()
        c = db.get(Child, d.child_id)
        emit(db, c.family_id, "task_submitted", c.id, {"title": t.title}, "device:" + d.id, alert=True,
             title="AMAN", body=f"{c.name}: {t.title}")
        db.commit()
        return task_json(t)

    @app.put("/v1/device/push-token", status_code=204)
    def device_push(body: PushToken, d: Dev, db: Db):
        d.push_token = body.token
        db.commit()

    @app.post("/v1/device/unlink", status_code=204)
    def device_unlink(d: Dev, db: Db):
        """Called by the child app after the guardian PIN was entered on the device."""
        d.revoked = 1
        c = db.get(Child, d.child_id)
        emit(db, c.family_id, "device_unlinked", c.id, {"name": d.name, "by": "device_pin"},
             "device:" + d.id, alert=True, title="AMAN", body=f"{c.name}: {d.name}")
        db.commit()

    # ----------------------------------------------------------- calls ----
    def call_identify(token: str) -> dict | None:
        with Sessions() as db:
            if token.startswith("a_"):
                s = db.get(Session, digest(token))
                if not s or s.expires < now():
                    return None
                acc = db.get(Account, s.account_id)
                m = db.scalar(select(Membership).where(Membership.account_id == acc.id))
                return {"key": "acct:" + acc.id, "family_id": m.family_id, "name": acc.name, "kind": "parent"}
            if token.startswith("d_"):
                d = db.scalar(select(Device).where(Device.token_hash == digest(token)))
                if not d or d.revoked:
                    return None
                c = db.get(Child, d.child_id)
                return {"key": "dev:" + d.id, "family_id": c.family_id, "name": c.name, "kind": "child",
                        "child_id": c.id}
        return None

    def call_targets(peer, to: str):
        """Parents call one child (all of its phones ring); a child calls its parents (all of them ring)."""
        with Sessions() as db:
            if peer.kind == "parent":
                c = db.get(Child, to)
                if not c or c.family_id != peer.family_id:
                    return None
                devs = db.scalars(select(Device).where(Device.child_id == c.id, Device.revoked == 0)).all()
                return c.id, ["dev:" + d.id for d in devs], [d.push_token for d in devs if d.push_token]
            if to != "parents":
                return None
            accs = db.scalars(select(Membership.account_id).where(Membership.family_id == peer.family_id)).all()
            tokens = db.scalars(select(Session.push_token).where(
                Session.account_id.in_(accs), Session.push_token.is_not(None), Session.expires > now())).all()
            return peer.child_id, ["acct:" + a for a in accs], list(set(tokens))

    def call_ended(call, status: str, seconds: int) -> None:
        with Sessions() as db:
            c = db.get(Child, call.child_id)
            if not c:
                return
            missed_by_parent = status == "missed" and call.caller.kind == "child"
            emit(db, call.family_id, "call_" + status, c.id,
                 {"from": call.caller.name, "from_kind": call.caller.kind, "video": call.video,
                  "mode": call.mode, "seconds": seconds}, call.caller.key, alert=missed_by_parent,
                 title="AMAN", body=f"{c.name}: ☎")
            db.commit()

    hub = CallHub(call_identify, call_targets, push.push_async, call_ended)

    # ------------------------------------------------ protection switched off for real
    def tell_lost(db: DbSession, d: Device, t: int) -> bool:
        """Alert the parents about protection that has stayed off for PROTECTION_GRACE seconds, once per
        switch-off and at most once every PROTECTION_COOLDOWN seconds per phone."""
        st = loads(d.prot_state, {}) or {}
        told = st.get("told", [])
        due = [k for k, since in st.get("lost", {}).items() if t - since >= PROTECTION_GRACE and k not in told]
        if not due:
            return False
        st["told"] = told + due
        quiet = t - st.get("alerted", 0) < PROTECTION_COOLDOWN
        if not quiet:
            st["alerted"] = t
        d.prot_state = json.dumps(st)
        if quiet:
            return False
        c = db.get(Child, d.child_id)
        if not c:
            return False
        emit(db, c.family_id, "protection_off", c.id, {"device": d.name, "lost": due}, "device:" + d.id,
             alert=True, title="AMAN", body=f"{c.name}: {', '.join(due)}")
        return True

    def check_protection(at: int | None = None) -> int:
        """Alerts for phones whose protection went off and has not come back (they may not report again)."""
        t = at or now()
        sent = 0
        with Sessions() as db:
            for d in db.scalars(select(Device).where(Device.revoked == 0,
                                                     Device.prot_state.contains('"lost": {"'))).all():
                sent += tell_lost(db, d, t)
            db.commit()
        return sent

    app.state.check_protection = check_protection

    # ------------------------------------------------ lost contact with a child's phone
    def check_offline() -> int:
        """Alert the parents once when a child's phone has been silent for a while (switched off, flat battery,
        no network). A phone connected to the live hub counts as in touch. Computers are skipped: they are
        switched off every night. Returns the number of alerts sent."""
        limit = now() - OFFLINE_MINUTES * 60
        sent = 0
        with Sessions() as db:
            devs = db.scalars(select(Device).where(Device.revoked == 0, Device.last_seen < limit,
                                                   Device.last_seen > now() - 2 * 86400)).all()
            for d in devs:
                if (d.os_version or "").startswith("Windows") or d.offline_alerted == d.last_seen:
                    continue
                if hub.online("dev:" + d.id):
                    d.last_seen = now()
                    continue
                c = db.get(Child, d.child_id)
                if not c:
                    continue
                d.offline_alerted = d.last_seen
                emit(db, c.family_id, "device_offline", c.id,
                     {"device": d.name, "battery": loads(d.health, {}).get("battery"),
                      "minutes": (now() - d.last_seen) // 60, "since": d.last_seen},
                     "device:" + d.id, alert=True, title="AMAN", body=c.name)
                sent += 1
            db.commit()
        return sent

    app.state.check_offline = check_offline

    def send_weekly_notices(at: int | None = None) -> int:
        """Once a week (Sunday from 18:00 in the children's time zone) tell the parents their report is ready."""
        t = at or now()
        sent = 0
        with Sessions() as db:
            for fam in db.scalars(select(Family)).all():
                kids = db.scalars(select(Child).where(Child.family_id == fam.id)).all()
                if not kids:
                    continue
                local = datetime.fromtimestamp(t, tz_of(child_tz(db, kids[0])))
                iso = local.isocalendar()
                week = f"{iso[0]}-W{iso[1]:02d}"
                if local.isoweekday() != REPORT_WEEKDAY or local.hour < 18 or fam.report_week == week:
                    continue
                fam.report_week = week
                total = sum(weekly_report(db, c)["total_minutes"] for c in kids)
                emit(db, fam.id, "weekly_report", None, {"minutes": total, "children": len(kids)},
                     alert=True, title="AMAN", body="📊")
                sent += 1
            db.commit()
        return sent

    app.state.send_weekly_notices = send_weekly_notices

    async def _offline_loop():
        while True:
            await asyncio.sleep(300)
            try:
                await run_in_threadpool(check_offline)
                await run_in_threadpool(send_weekly_notices)
            except Exception:  # noqa: BLE001 - keep watching
                pass

    async def _schedule_loop():
        while True:
            await asyncio.sleep(20)
            try:
                await run_in_threadpool(app.state.publish_scheduled)
                await run_in_threadpool(check_protection)
            except Exception:  # noqa: BLE001 - keep sending
                log.warning("scheduled messages failed", exc_info=True)

    @app.on_event("startup")
    async def _start_watchdog():
        if os.environ.get("AMAN_OFFLINE_WATCH", "1") != "0":
            app.state.offline_task = asyncio.create_task(_offline_loop())
            app.state.schedule_task = asyncio.create_task(_schedule_loop())
    app.state.calls = hub

    @app.websocket("/v1/calls/ws")
    async def calls_ws(ws: WebSocket):
        await hub.serve(ws)

    @app.get("/v1/calls/ice")
    def calls_ice(ctx: Parent):
        return {"ice_servers": ice_servers("acct:" + ctx.account.id)}

    # ------------------------------------------------------------ chat ----
    # End-to-end encrypted family messages. Every signed-in app (a parent's login, a child's phone) has
    # its own key pair and publishes only the public key. A message is encrypted once with a random key,
    # and that key is wrapped for each recipient app; attachments are encrypted the same way before
    # upload. The server relays and stores ciphertext it cannot read.
    # Conversations: "family" (all parents and children) and "child:<id>" (that child and the parents).
    def files_dir() -> Path:
        return Path(os.environ.get("AMAN_FILES_DIR", "data/chat-files"))

    def max_file() -> int:
        return int(os.environ.get("AMAN_MAX_FILE_MB", "50")) * 1024 * 1024

    chat_limiter = RateLimiter(120, 60)

    class Me:
        def __init__(self, family_id: str, member: str, owner: str, name: str, kind: str,
                     child_id: str | None, peer: str):
            self.family_id, self.member, self.owner, self.name = family_id, member, owner, name
            self.kind, self.child_id, self.peer = kind, child_id, peer

    def chat_me(db: Db, authorization: Annotated[str | None, Header()] = None) -> Me:
        if authorization and authorization.startswith("Bearer d_"):
            d = device(db, authorization)
            c = db.get(Child, d.child_id)
            return Me(c.family_id, "child:" + c.id, "dev:" + d.id, c.name, "child", c.id, "dev:" + d.id)
        ctx = parent(db, authorization)
        return Me(ctx.family.id, "acct:" + ctx.account.id, "sess:" + ctx.session.token_hash, ctx.account.name,
                  "parent", None, "acct:" + ctx.account.id)

    Member = Annotated[Me, Depends(chat_me)]

    # ------------------------------------------------------------------ child profile photo
    # A small picture the parents choose for the child. Only members of the family can fetch it.
    def photo_path(cid: str) -> Path:
        return files_dir() / "photos" / (cid + ".img")

    @app.put("/v1/children/{cid}/photo")
    async def put_photo(cid: str, request: Request, authorization: Annotated[str | None, Header()] = None):
        def check():
            with Sessions() as db:
                ctx = parent(db, authorization)
                child_of(db, ctx, cid)
        await run_in_threadpool(check)
        data = await request.body()
        if len(data) > 2 * 1024 * 1024:
            fail("too_large", 413)
        if not (data.startswith(b"\xff\xd8\xff") or data.startswith(b"\x89PNG\r\n\x1a\n")
                or (data[:4] == b"RIFF" and data[8:12] == b"WEBP")):
            fail("invalid_input", 422)
        path = photo_path(cid)
        path.parent.mkdir(parents=True, exist_ok=True)
        tmp = path.with_suffix(".part")
        tmp.write_bytes(data)
        tmp.replace(path)

        def save():
            with Sessions() as db:
                ctx = parent(db, authorization)
                c = child_of(db, ctx, cid)
                c.photo = (c.photo or 0) + 1
                c.policy_version += 1  # the child's phones pick the new picture up on their next sync
                db.commit()
                return child_summary(db, c)
        return await run_in_threadpool(save)

    @app.delete("/v1/children/{cid}/photo")
    def delete_photo(cid: str, ctx: Parent, db: Db):
        c = child_of(db, ctx, cid)
        photo_path(cid).unlink(missing_ok=True)
        c.photo = 0
        c.policy_version += 1
        db.commit()
        return child_summary(db, c)

    @app.get("/v1/children/{cid}/photo")
    def get_photo(cid: str, me: Member, db: Db):
        c = db.get(Child, cid)
        if not c or c.family_id != me.family_id or not c.photo:
            fail("not_found", 404)
        path = photo_path(cid)
        if not path.exists():
            fail("not_found", 404)
        head = path.open("rb").read(12)
        kind = "image/png" if head.startswith(b"\x89PNG") else "image/webp" if head[:4] == b"RIFF" else "image/jpeg"
        return FileResponse(path, media_type=kind, headers={"Cache-Control": "private, max-age=86400"})

    def conv_ok(db: DbSession, me: Me, conv: str) -> str:
        if conv == "family":
            return conv
        if not conv.startswith("child:"):
            fail("not_found", 404)
        cid = conv[6:]
        if me.kind == "child" and cid != me.child_id:
            fail("not_found", 404)
        c = db.get(Child, cid)
        if not c or c.family_id != me.family_id:
            fail("not_found", 404)
        return conv

    def conv_members(db: DbSession, family_id: str, conv: str) -> list[str]:
        out = ["acct:" + a for a in db.scalars(select(Membership.account_id).where(Membership.family_id == family_id))]
        if conv == "family":
            out += ["child:" + c for c in db.scalars(select(Child.id).where(Child.family_id == family_id))]
        else:
            out.append(conv)
        return out

    def live_keys(db: DbSession, family_id: str, members: list[str]) -> list[ChatKey]:
        """Keys of apps that are still signed in: expired logins and unpaired phones drop out."""
        keys = db.scalars(select(ChatKey).where(ChatKey.family_id == family_id, ChatKey.member.in_(members))).all()
        out = []
        for k in keys:
            if k.owner.startswith("sess:"):
                s = db.get(Session, k.owner[5:])
                if s and s.expires > now():
                    out.append(k)
            elif k.owner.startswith("dev:"):
                d = db.get(Device, k.owner[4:])
                if d and not d.revoked:
                    out.append(k)
        return out

    def peers_of(db: DbSession, members: list[str]) -> tuple[list[str], list[str]]:
        """Hub keys and push tokens for these members."""
        keys, tokens = [], []
        accs = [m[5:] for m in members if m.startswith("acct:")]
        kids = [m[6:] for m in members if m.startswith("child:")]
        keys += ["acct:" + a for a in accs]
        tokens += db.scalars(select(Session.push_token).where(Session.account_id.in_(accs),
                             Session.push_token.is_not(None), Session.expires > now())).all()
        for d in db.scalars(select(Device).where(Device.child_id.in_(kids), Device.revoked == 0)):
            keys.append("dev:" + d.id)
            if d.push_token:
                tokens.append(d.push_token)
        return keys, list(set(tokens))

    def conv_title(db: DbSession, conv: str) -> str:
        if conv == "family":
            return ""
        c = db.get(Child, conv[6:])
        return c.name if c else ""

    def message_json(m: ChatMessage, key_ids: set[str]) -> dict:
        keys = loads(m.keys, {})
        mine = next((keys[k] for k in key_ids if k in keys), None)
        return {"id": m.id, "conv": m.conv, "seq": m.seq, "created": m.created, "sender": m.sender,
                "sender_name": m.sender_name, "sender_key": m.sender_key, "deleted": bool(m.deleted),
                "header": loads(m.header, {}) if not m.deleted else None,
                "body": m.body if not m.deleted and mine else None, "key": mine if not m.deleted else None,
                "files": loads(m.files, []) if not m.deleted else []}

    def my_key_ids(db: DbSession, me: Me) -> set[str]:
        k = db.scalar(select(ChatKey).where(ChatKey.owner == me.owner))
        return {k.id} if k else set()

    def notify(members: list[str], keys: list[str], tokens: list[str], msg: dict) -> None:
        try:
            anyio.from_thread.run(hub.notify, keys, msg)
        except Exception:  # noqa: BLE001 - a live notice is best effort; apps also poll
            log.warning("chat notice failed", exc_info=True)
        push.push_async(tokens, {"type": "chat", "conv": msg.get("conv", "")})

    @app.put("/v1/chat/key")
    def chat_key(body: ChatKeyIn, me: Member, db: Db):
        k = db.scalar(select(ChatKey).where(ChatKey.owner == me.owner))
        if k and k.public_key == body.public_key:
            return {"key_id": k.id}
        if k:  # a new key for this app (e.g. data cleared): old messages stay unreadable for it
            db.delete(k)
            db.flush()
        k = ChatKey(family_id=me.family_id, member=me.member, owner=me.owner, public_key=body.public_key)
        db.add(k)
        db.commit()
        return {"key_id": k.id}

    @app.get("/v1/chat/conversations")
    def chat_conversations(me: Member, db: Db):
        convs = ["family"]
        if me.kind == "child":
            convs.append("child:" + me.child_id)
        else:
            convs += ["child:" + c for c in db.scalars(select(Child.id).where(Child.family_id == me.family_id)
                                                     .order_by(Child.created))]
        out = []
        for conv in convs:
            last = db.scalar(select(ChatMessage).where(ChatMessage.family_id == me.family_id, ChatMessage.conv == conv)
                             .order_by(ChatMessage.seq.desc()).limit(1))
            r = db.scalar(select(ChatRead).where(ChatRead.family_id == me.family_id, ChatRead.conv == conv,
                                                 ChatRead.member == me.member))
            read = r.seq if r else 0
            unread = db.scalar(select(func.count()).select_from(ChatMessage).where(
                ChatMessage.family_id == me.family_id, ChatMessage.conv == conv, ChatMessage.seq > read,
                ChatMessage.sender != me.member, ChatMessage.deleted == 0)) or 0
            ch = db.get(Child, conv[6:]) if conv.startswith("child:") else None
            out.append({"id": conv, "title": conv_title(db, conv), "photo": (ch.photo or 0) if ch else 0,
                        "avatar": ch.avatar if ch else "", "last_seq": last.seq if last else 0,
                        "last_at": last.created if last else 0, "last_sender": last.sender_name if last else "",
                        "unread": unread})
        return {"conversations": out, "me": me.member}

    def mark(db: DbSession, me: Me, conv: str, *, read: int = 0, delivered: int = 0) -> bool:
        """Move this member's received / read marks forward. True when anything changed."""
        delivered = max(delivered, read)
        r = db.scalar(select(ChatRead).where(ChatRead.family_id == me.family_id, ChatRead.conv == conv,
                                             ChatRead.member == me.member))
        if not r:
            r = ChatRead(family_id=me.family_id, conv=conv, member=me.member, seq=0, delivered=0)
            db.add(r)
        old = (r.seq or 0, r.delivered or 0)
        r.seq = max(old[0], read)
        r.delivered = max(old[1], delivered, r.seq)
        return (r.seq, r.delivered) != old

    def receipts(db: DbSession, family_id: str, conv: str) -> list[dict]:
        """Who can receive this conversation, and how far each has received and read."""
        members = conv_members(db, family_id, conv)
        with_app = {k.member for k in live_keys(db, family_id, members)}
        marks = {r.member: r for r in db.scalars(select(ChatRead).where(ChatRead.family_id == family_id,
                                                                         ChatRead.conv == conv))}
        names = {"acct:" + a.id: a.name for a in db.scalars(select(Account).join(
            Membership, Membership.account_id == Account.id).where(Membership.family_id == family_id))}
        names.update({"child:" + c.id: c.name for c in db.scalars(select(Child).where(Child.family_id == family_id))})
        return [{"member": m, "name": names.get(m, ""),
                 "delivered": max((marks[m].delivered or 0), marks[m].seq or 0) if m in marks else 0,
                 "read": (marks[m].seq or 0) if m in marks else 0}
                for m in members if m in with_app]

    def tell_receipts(db: DbSession, family_id: str, conv: str) -> None:
        keys, _ = peers_of(db, conv_members(db, family_id, conv))
        try:
            anyio.from_thread.run(hub.notify, keys, {"t": "chat_receipt", "conv": conv})
        except Exception:  # noqa: BLE001 - best effort; apps also refresh when they open the chat
            log.warning("receipt notice failed", exc_info=True)

    @app.get("/v1/chat/receipts")
    def chat_receipts(conv: str, me: Member, db: Db):
        conv = conv_ok(db, me, conv)
        return {"receipts": receipts(db, me.family_id, conv)}

    @app.get("/v1/chat/recipients")
    def chat_recipients(conv: str, me: Member, db: Db):
        conv = conv_ok(db, me, conv)
        keys = live_keys(db, me.family_id, conv_members(db, me.family_id, conv))
        return {"keys": [{"key_id": k.id, "member": k.member, "public_key": k.public_key} for k in keys]}

    @app.get("/v1/chat/messages")
    def chat_messages(conv: str, me: Member, db: Db, after: int = 0, before: int = 0, limit: int = 50):
        conv = conv_ok(db, me, conv)
        q = select(ChatMessage).where(ChatMessage.family_id == me.family_id, ChatMessage.conv == conv)
        if after:
            rows = db.scalars(q.where(ChatMessage.seq > after).order_by(ChatMessage.seq).limit(min(limit, 200))).all()
        else:
            if before:
                q = q.where(ChatMessage.seq < before)
            rows = list(reversed(db.scalars(q.order_by(ChatMessage.seq.desc()).limit(min(limit, 200))).all()))
        ids = my_key_ids(db, me)
        # Fetching messages means one of this member's apps has them: the senders get their second tick.
        top = max((m.seq for m in rows if m.sender != me.member), default=0)
        if top and mark(db, me, conv, delivered=top):
            db.commit()
            tell_receipts(db, me.family_id, conv)
        return {"messages": [message_json(m, ids) for m in rows], "receipts": receipts(db, me.family_id, conv)}

    @app.post("/v1/chat/messages")
    def chat_send(body: ChatSend, me: Member, db: Db):
        if not chat_limiter.allow(me.owner):
            fail("rate_limited", 429)
        conv = conv_ok(db, me, body.conv)
        sender = db.scalar(select(ChatKey).where(ChatKey.owner == me.owner))
        if not sender:
            fail("no_key", 409)
        members = conv_members(db, me.family_id, conv)
        valid = {k.id for k in live_keys(db, me.family_id, members)}
        keys = {k: w for k, w in body.keys.items() if k in valid}
        if sender.id not in keys:
            fail("invalid_input", 422)
        files = []
        for fid in body.files:
            f = db.get(ChatFile, fid)
            if not f or f.family_id != me.family_id or f.conv != conv or f.uploader != me.member or f.message_id:
                fail("not_found", 404)
            files.append(f)
        m = post_message(db, me, conv, sender.id, body.header.model_dump_json(), body.body, keys, files)
        return message_json(m, {sender.id})

    def post_message(db: DbSession, me: Me, conv: str, sender_key: str, header: str, body: str,
                     keys: dict, files: list) -> ChatMessage:
        members = conv_members(db, me.family_id, conv)
        m = ChatMessage(family_id=me.family_id, conv=conv, sender=me.member, sender_name=me.name,
                        sender_key=sender_key, header=header, body=body,
                        keys=json.dumps(keys), files=json.dumps([f.id for f in files]))
        db.add(m)
        db.flush()
        for f in files:
            f.message_id = m.id
        mark(db, me, conv, read=m.seq)
        db.commit()
        hub_keys, tokens = peers_of(db, [x for x in members if x != me.member])
        own, _ = peers_of(db, [me.member])  # the sender's other apps
        notify(members, hub_keys + own, tokens,
               {"t": "chat", "conv": conv, "seq": m.seq, "from": me.name, "sender": me.member})
        return m

    # ------------------------------------------------------------ scheduled messages (reminders)
    def scheduled_json(s: ChatScheduled, key_ids: set[str]) -> dict:
        keys = loads(s.keys, {})
        mine = next((keys[k] for k in key_ids if k in keys), None)
        return {"id": s.id, "conv": s.conv, "send_at": s.send_at, "created": s.created, "sender": s.sender,
                "sender_name": s.sender_name, "sender_key": s.sender_key, "header": loads(s.header, {}),
                "body": s.body if mine else None, "key": mine, "deleted": False, "files": [], "seq": 0}

    @app.post("/v1/chat/scheduled")
    def chat_schedule(body: ChatScheduleIn, me: Member, db: Db):
        if me.kind != "parent":
            fail("forbidden", 403)
        if not chat_limiter.allow(me.owner):
            fail("rate_limited", 429)
        if body.message.files:
            fail("invalid_input", 422)  # reminders are text: attachments are linked when a message is sent
        if not now() + 30 <= body.send_at <= now() + 366 * 86400:
            fail("invalid_input", 422)
        conv = conv_ok(db, me, body.message.conv)
        sender = db.scalar(select(ChatKey).where(ChatKey.owner == me.owner))
        if not sender:
            fail("no_key", 409)
        valid = {k.id for k in live_keys(db, me.family_id, conv_members(db, me.family_id, conv))}
        keys = {k: w for k, w in body.message.keys.items() if k in valid}
        if sender.id not in keys:
            fail("invalid_input", 422)
        if db.scalar(select(func.count()).select_from(ChatScheduled).where(ChatScheduled.family_id == me.family_id)) >= 200:
            fail("too_many", 409)
        s = ChatScheduled(family_id=me.family_id, conv=conv, sender=me.member, sender_name=me.name, owner=me.owner,
                          sender_key=sender.id, header=body.message.header.model_dump_json(), body=body.message.body,
                          keys=json.dumps(keys), send_at=body.send_at)
        db.add(s)
        db.commit()
        return scheduled_json(s, {sender.id})

    @app.get("/v1/chat/scheduled")
    def chat_scheduled(conv: str, me: Member, db: Db):
        if me.kind != "parent":
            return {"scheduled": []}
        conv = conv_ok(db, me, conv)
        rows = db.scalars(select(ChatScheduled).where(ChatScheduled.family_id == me.family_id, ChatScheduled.conv == conv)
                          .order_by(ChatScheduled.send_at)).all()
        ids = my_key_ids(db, me)
        return {"scheduled": [scheduled_json(s, ids) for s in rows]}

    @app.delete("/v1/chat/scheduled/{sid}", status_code=204)
    def chat_unschedule(sid: str, me: Member, db: Db):
        s = db.get(ChatScheduled, sid)
        if not s or s.family_id != me.family_id or me.kind != "parent":
            fail("not_found", 404)
        db.delete(s)
        db.commit()

    def publish_scheduled(at: int | None = None) -> int:
        """Send every reminder that is due (also catches up after the server was down)."""
        t = at or now()
        done = 0
        with Sessions() as db:
            for s in db.scalars(select(ChatScheduled).where(ChatScheduled.send_at <= t).limit(200)).all():
                fam = db.get(Family, s.family_id)
                keys = loads(s.keys, {})
                # Only apps that can still receive (a phone removed since then drops out).
                valid = {k.id for k in live_keys(db, s.family_id, conv_members(db, s.family_id, s.conv))}
                keys = {k: w for k, w in keys.items() if k in valid or k == s.sender_key}
                conv_alive = s.conv == "family" or (db.get(Child, s.conv[6:]) is not None)
                if fam and conv_alive and keys:
                    sender = Me(s.family_id, s.sender, s.owner, s.sender_name, "parent", None, s.sender)
                    db.delete(s)
                    post_message(db, sender, s.conv, s.sender_key, s.header, s.body, keys, [])
                    done += 1
                else:
                    db.delete(s)
                    db.commit()
        return done

    app.state.publish_scheduled = publish_scheduled

    @app.delete("/v1/chat/messages/{mid}", status_code=204)
    def chat_delete(mid: str, me: Member, db: Db):
        """Delete for everyone: the sender can delete their own messages, a parent any message."""
        m = db.get(ChatMessage, mid)
        if not m or m.family_id != me.family_id:
            fail("not_found", 404)
        conv_ok(db, me, m.conv)
        if m.sender != me.member and me.kind != "parent":
            fail("forbidden", 403)
        for f in db.scalars(select(ChatFile).where(ChatFile.message_id == m.id)):
            (files_dir() / f.id).unlink(missing_ok=True)
            db.delete(f)
        m.deleted, m.body, m.keys, m.header, m.files = 1, "", "{}", "{}", "[]"
        db.commit()
        hub_keys, _ = peers_of(db, conv_members(db, me.family_id, m.conv))
        notify([], hub_keys, [], {"t": "chat", "conv": m.conv, "seq": m.seq, "deleted": m.id})

    @app.post("/v1/chat/read", status_code=204)
    def chat_read(body: ChatReadIn, me: Member, db: Db):
        conv_ok(db, me, body.conv)
        if mark(db, me, body.conv, read=body.seq):
            db.commit()
            tell_receipts(db, me.family_id, body.conv)

    @app.post("/v1/chat/delivered", status_code=204)
    def chat_delivered(body: ChatReadIn, me: Member, db: Db):
        """An app got a message without opening the chat (a notification): the sender gets the second tick."""
        conv_ok(db, me, body.conv)
        if mark(db, me, body.conv, delivered=body.seq):
            db.commit()
            tell_receipts(db, me.family_id, body.conv)

    @app.post("/v1/chat/files")
    async def chat_upload(request: Request, conv: str, authorization: Annotated[str | None, Header()] = None):
        """Upload one encrypted attachment (raw bytes). It is attached when the message is sent."""
        if not re.match(r"^(family|child:[0-9a-f-]{36})$", conv):
            fail("invalid_input", 422)

        def check():
            with Sessions() as db:
                me = chat_me(db, authorization)
                conv_ok(db, me, conv)
                return me
        me = await run_in_threadpool(check)
        if not chat_limiter.allow(me.owner):
            fail("rate_limited", 429)
        declared = request.headers.get("content-length")
        if declared and declared.isdigit() and int(declared) > max_file():
            fail("too_large", 413)
        files_dir().mkdir(parents=True, exist_ok=True)
        fid = new_id()
        tmp = files_dir() / (fid + ".part")
        size, limit = 0, max_file()
        try:
            with open(tmp, "wb") as out:
                async for chunk in request.stream():
                    size += len(chunk)
                    if size > limit:
                        fail("too_large", 413)
                    out.write(chunk)
            if size < 28:  # an AES-GCM IV and tag at least
                fail("invalid_input", 422)
            tmp.rename(files_dir() / fid)
        finally:
            tmp.unlink(missing_ok=True)

        def save():
            with Sessions() as db:
                cutoff = now() - 24 * 3600  # uploads never attached to a message are dropped after a day
                for old in db.scalars(select(ChatFile).where(ChatFile.message_id.is_(None), ChatFile.created < cutoff)):
                    (files_dir() / old.id).unlink(missing_ok=True)
                    db.delete(old)
                db.add(ChatFile(id=fid, family_id=me.family_id, conv=conv, uploader=me.member, size=size))
                db.commit()
        await run_in_threadpool(save)
        return {"id": fid, "size": size}

    @app.get("/v1/chat/files/{fid}")
    def chat_download(fid: str, me: Member, db: Db):
        f = db.get(ChatFile, fid)
        if not f or f.family_id != me.family_id or not (f.message_id or f.uploader == me.member):
            fail("not_found", 404)
        conv_ok(db, me, f.conv)
        path = files_dir() / f.id
        if not path.exists():
            fail("not_found", 404)
        return FileResponse(path, media_type="application/octet-stream")

    def chat_purge(db: DbSession, family_id: str, child_id: str | None = None) -> None:
        """Remove a family's (or one child's) chat data, files on disk included."""
        fq = select(ChatFile).where(ChatFile.family_id == family_id)
        mq = delete(ChatMessage).where(ChatMessage.family_id == family_id)
        kq = delete(ChatKey).where(ChatKey.family_id == family_id)
        rq = delete(ChatRead).where(ChatRead.family_id == family_id)
        sq = delete(ChatScheduled).where(ChatScheduled.family_id == family_id)
        if child_id:
            sq = sq.where(ChatScheduled.conv == "child:" + child_id)
            conv = "child:" + child_id
            fq = fq.where(ChatFile.conv == conv)
            mq = mq.where(ChatMessage.conv == conv)
            kq = kq.where(ChatKey.member == conv)
            rq = rq.where(or_(ChatRead.conv == conv, ChatRead.member == conv))
        for f in db.scalars(fq):
            (files_dir() / f.id).unlink(missing_ok=True)
            db.delete(f)
        for q in (mq, kq, rq, sq):
            db.execute(q)
        lq = delete(LocationPoint).where(LocationPoint.family_id == family_id)
        zq = delete(LocationZones).where(LocationZones.family_id == family_id)
        if child_id:
            lq = lq.where(LocationPoint.child_id == child_id)
            zq = zq.where(LocationZones.child_id == child_id)
        db.execute(lq)
        db.execute(zq)

    # -------------------------------------------------------- location ----
    # Positions are encrypted on the child's phone exactly like chat messages (conversation
    # "loc:<child id>"), for the keys of the parents' apps and the child's own devices. The server
    # keeps ciphertext, the device and the time: it can never draw anyone on a map.
    LOCATION_DAYS = 30
    loc_limiter = RateLimiter(40, 600)
    locate_limiter = RateLimiter(20, 600)

    def child_members(db: DbSession, me: Me, cid: str) -> list[str]:
        conv_ok(db, me, "child:" + cid)
        return conv_members(db, me.family_id, "child:" + cid)

    def point_json(p: LocationPoint, key_ids: set[str], names: dict[str, str]) -> dict:
        keys = loads(p.keys, {})
        mine = next((keys[k] for k in key_ids if k in keys), None)
        return {"id": p.id, "child_id": p.child_id, "device_id": p.device_id, "device": names.get(p.device_id, ""),
                "reason": p.reason, "created": p.created, "seq": p.seq,
                "header": loads(p.header, {}), "body": p.body if mine else None, "key": mine}

    def device_names(db: DbSession, ids: set[str]) -> dict[str, str]:
        if not ids:
            return {}
        return {d.id: d.name for d in db.scalars(select(Device).where(Device.id.in_(ids)))}

    @app.post("/v1/device/location", status_code=201)
    def device_location(body: LocationIn, d: Dev, db: Db):
        if not loc_limiter.allow(d.id):
            fail("rate_limited", 429)
        c = db.get(Child, d.child_id)
        members = conv_members(db, c.family_id, "child:" + c.id)
        live = live_keys(db, c.family_id, members)
        keys = {k: w for k, w in body.keys.items() if k in {x.id for x in live}}
        if not any(x.member.startswith("acct:") and x.id in keys for x in live):
            fail("no_recipients", 409)  # no parent could read it

        p = LocationPoint(family_id=c.family_id, child_id=c.id, device_id=d.id, reason=body.reason,
                          header=body.header.model_dump_json(), body=body.body, keys=json.dumps(keys))
        db.add(p)
        db.execute(delete(LocationPoint).where(LocationPoint.child_id == c.id,
                                               LocationPoint.created < now() - LOCATION_DAYS * 86400))
        db.commit()
        parents = [m for m in members if m.startswith("acct:")]
        hub_keys, tokens = peers_of(db, parents)
        msg = {"t": "location", "child": c.id, "device": d.id, "reason": p.reason, "seq": p.seq}
        try:
            anyio.from_thread.run(hub.notify, hub_keys, msg)
        except Exception:  # noqa: BLE001 - best effort, the map also polls
            log.warning("location notice failed", exc_info=True)
        if p.reason in ("sos", "request"):
            push.push_async(tokens, {"type": "location", "child_id": c.id, "reason": p.reason})
        return {"id": p.id, "seq": p.seq}

    @app.get("/v1/location/latest")
    def location_latest(me: Member, db: Db):
        """The last known position of every device of every child (a child only sees their own)."""
        if me.kind == "child":
            cids = [me.child_id]
        else:
            cids = list(db.scalars(select(Child.id).where(Child.family_id == me.family_id)))
        ids = my_key_ids(db, me)
        out = []
        devs = db.scalars(select(Device).where(Device.child_id.in_(cids), Device.revoked == 0)).all()
        names = {d.id: d.name for d in devs}
        for dv in devs:
            p = db.scalar(select(LocationPoint).where(LocationPoint.child_id == dv.child_id,
                                                      LocationPoint.device_id == dv.id)
                          .order_by(LocationPoint.seq.desc()).limit(1))
            if p:
                out.append(point_json(p, ids, names))
        return {"points": out}

    @app.get("/v1/location/history")
    def location_history(child_id: str, me: Member, db: Db, since: int = 0, until: int = 0, limit: int = 500):
        child_members(db, me, child_id)
        q = select(LocationPoint).where(LocationPoint.child_id == child_id, LocationPoint.family_id == me.family_id)
        if since:
            q = q.where(LocationPoint.created >= since)
        if until:
            q = q.where(LocationPoint.created <= until)
        rows = list(reversed(db.scalars(q.order_by(LocationPoint.seq.desc()).limit(max(1, min(limit, 2000)))).all()))
        ids = my_key_ids(db, me)
        names = device_names(db, {p.device_id for p in rows})
        return {"points": [point_json(p, ids, names) for p in rows]}

    @app.post("/v1/location/locate", status_code=202)
    def location_locate(body: LocateIn, me: Member, db: Db):
        """Ask the child's devices for a fresh position now."""
        if me.kind != "parent":
            fail("forbidden", 403)
        child_members(db, me, body.child_id)
        if not locate_limiter.allow(me.owner):
            fail("rate_limited", 429)
        hub_keys, tokens = peers_of(db, ["child:" + body.child_id])
        try:
            anyio.from_thread.run(hub.notify, hub_keys, {"t": "locate", "child": body.child_id})
        except Exception:  # noqa: BLE001
            log.warning("locate notice failed", exc_info=True)
        push.push_async(tokens, {"type": "locate"})
        return {"devices": len(hub_keys)}

    @app.post("/v1/children/{cid}/find", status_code=202)
    def find_phone(cid: str, body: FindIn, me: Member, db: Db):
        """A parent makes the child's phone ring loudly (even on silent) to find it."""
        if me.kind != "parent":
            fail("forbidden", 403)
        child_members(db, me, cid)
        if not locate_limiter.allow("find:" + me.owner):
            fail("rate_limited", 429)
        devs = db.scalars(select(Device).where(Device.child_id == cid, Device.revoked == 0)).all()
        if body.device_id:
            devs = [d for d in devs if d.id == body.device_id]
        keys = ["dev:" + d.id for d in devs]
        online = [k for k in keys if hub.online(k)]
        try:
            anyio.from_thread.run(hub.notify, keys, {"t": "find"})
        except Exception:  # noqa: BLE001
            log.warning("find notice failed", exc_info=True)
        push.push_async([d.push_token for d in devs if d.push_token], {"type": "find"})
        return {"devices": len(online)}

    @app.post("/v1/children/{cid}/update-app", status_code=202)
    def ask_update(cid: str, me: Member, db: Db):
        """A parent asks the child's phones to download the newest app now."""
        if me.kind != "parent":
            fail("forbidden", 403)
        child_members(db, me, cid)
        if not locate_limiter.allow("upd:" + me.owner):
            fail("rate_limited", 429)
        hub_keys, tokens = peers_of(db, ["child:" + cid])
        try:
            anyio.from_thread.run(hub.notify, hub_keys, {"t": "update"})
        except Exception:  # noqa: BLE001
            log.warning("update notice failed", exc_info=True)
        push.push_async(tokens, {"type": "update"})
        return {"devices": len(hub_keys)}

    @app.get("/v1/location/zones")
    def location_zones(child_id: str, me: Member, db: Db):
        members = child_members(db, me, child_id)
        z = db.get(LocationZones, child_id)
        if not z or z.family_id != me.family_id:
            return {"zones": None}
        keys = loads(z.keys, {})
        mine = next((keys[k] for k in my_key_ids(db, me) if k in keys), None)
        # stale: an app (e.g. a newly paired phone) cannot read them yet; a parent app then saves them again
        stale = any(k.id not in keys for k in live_keys(db, me.family_id, members))
        return {"zones": {"version": z.version, "updated": z.updated, "header": loads(z.header, {}),
                          "body": z.body if mine else None, "key": mine, "stale": stale}}

    @app.put("/v1/location/zones")
    def location_zones_put(body: ZonesIn, me: Member, db: Db):
        if me.kind != "parent":
            fail("forbidden", 403)
        members = child_members(db, me, body.child_id)
        valid = {k.id for k in live_keys(db, me.family_id, members)}
        keys = {k: w for k, w in body.keys.items() if k in valid}
        mine = my_key_ids(db, me)
        if not keys or not mine & set(keys):
            fail("invalid_input", 422)
        z = db.get(LocationZones, body.child_id)
        if not z:
            z = LocationZones(child_id=body.child_id, family_id=me.family_id, version=0)
            db.add(z)
        z.header, z.body, z.keys = body.header.model_dump_json(), body.body, json.dumps(keys)
        z.version += 1
        z.updated = now()
        db.commit()
        poke(db, body.child_id)
        return {"version": z.version}

    # --------------------------------------------------------- support ----
    def ticket_json(t: Ticket, messages: list[TicketMessage] | None = None, family_name: str = "") -> dict:
        out = {"id": t.id, "subject": t.subject, "category": t.category, "status": t.status,
               "created": t.created, "updated": t.updated, "family_id": t.family_id}
        if family_name:
            out["family_name"] = family_name
        if messages is not None:
            out["messages"] = [{"id": m.id, "author": m.author, "author_name": m.author_name, "body": m.body,
                                "created": m.created} for m in messages]
        return out

    def messages_of(db: DbSession, tid: str) -> list[TicketMessage]:
        return list(db.scalars(select(TicketMessage).where(TicketMessage.ticket_id == tid)
                               .order_by(TicketMessage.seq)))

    def ticket_of(db: DbSession, ctx: Ctx, tid: str) -> Ticket:
        t = db.get(Ticket, tid)
        if not t or t.family_id != ctx.family.id:
            fail("not_found", 404)
        return t

    @app.get("/v1/tickets")
    def list_tickets(ctx: Parent, db: Db):
        rows = db.scalars(select(Ticket).where(Ticket.family_id == ctx.family.id)
                          .order_by(Ticket.updated.desc()).limit(100))
        return {"tickets": [ticket_json(t) for t in rows]}

    @app.post("/v1/tickets", status_code=201)
    def create_ticket(body: TicketIn, ctx: Parent, db: Db):
        open_n = db.scalar(select(func.count()).select_from(Ticket).where(
            Ticket.family_id == ctx.family.id, Ticket.status != "closed")) or 0
        if open_n >= 10:
            fail("too_many_open_tickets", 409)
        t = Ticket(family_id=ctx.family.id, account_id=ctx.account.id, subject=body.subject, category=body.category)
        db.add(t)
        db.flush()
        db.add(TicketMessage(ticket_id=t.id, author="user", author_name=ctx.account.name, body=body.body))
        emit(db, ctx.family.id, "ticket_opened", data={"title": t.subject}, actor=ctx.account.id)
        db.commit()
        return ticket_json(t, messages_of(db, t.id))

    @app.get("/v1/tickets/{tid}")
    def get_ticket(tid: str, ctx: Parent, db: Db):
        t = ticket_of(db, ctx, tid)
        return ticket_json(t, messages_of(db, t.id))

    @app.post("/v1/tickets/{tid}/messages", status_code=201)
    def ticket_message(tid: str, body: MessageIn, ctx: Parent, db: Db):
        t = ticket_of(db, ctx, tid)
        if t.status == "closed":
            fail("ticket_closed", 409)
        db.add(TicketMessage(ticket_id=t.id, author="user", author_name=ctx.account.name, body=body.body))
        t.status, t.updated = "open", now()
        db.commit()
        return ticket_json(t, messages_of(db, t.id))

    @app.post("/v1/tickets/{tid}/close")
    def close_ticket(tid: str, ctx: Parent, db: Db):
        t = ticket_of(db, ctx, tid)
        t.status, t.updated = "closed", now()
        db.commit()
        return ticket_json(t, messages_of(db, t.id))

    # --------------------------------------------------------- billing ----
    def billing_provider() -> str:
        return os.environ.get("AMAN_BILLING_PROVIDER", "test")

    def payment_json(p: Payment) -> dict:
        return {"id": p.id, "plan": p.plan, "amount_cents": p.amount_cents, "currency": p.currency,
                "provider": p.provider, "status": p.status, "created": p.created, "paid": p.paid}

    @app.get("/v1/billing")
    def billing(ctx: Parent, db: Db):
        pays = db.scalars(select(Payment).where(Payment.family_id == ctx.family.id)
                          .order_by(Payment.created.desc()).limit(50))
        return {"current": plan_of(db, ctx.family.id), "provider": billing_provider(),
                "free_child_limit": free_child_limit(),
                "plans": [{"id": k, **v} for k, v in PLANS.items()],
                "payments": [payment_json(p) for p in pays if p.status != "pending"]}

    @app.post("/v1/billing/checkout", status_code=201)
    def checkout(body: CheckoutIn, ctx: Parent, db: Db):
        if ctx.member.role != "owner":
            fail("forbidden", 403)
        if billing_provider() != "test":
            fail("provider_not_configured", 501)
        plan = PLANS[body.plan]
        p = Payment(family_id=ctx.family.id, account_id=ctx.account.id, plan=body.plan,
                    amount_cents=plan["amount_cents"], currency=plan["currency"], provider="test")
        db.add(p)
        db.commit()
        return {"checkout_id": p.id, **payment_json(p)}

    @app.post("/v1/billing/test/pay")
    def test_pay(body: TestPay, ctx: Parent, db: Db):
        """Test-mode card processor: numbers ending in 0002 are declined, anything else is approved.
        Nothing is charged; no card data is stored."""
        if billing_provider() != "test":
            fail("provider_not_configured", 501)
        p = db.get(Payment, body.checkout_id)
        if not p or p.family_id != ctx.family.id:
            fail("not_found", 404)
        if p.status != "pending":
            fail("already_decided", 409)
        if body.card_number.endswith("0002"):
            p.status = "failed"
            emit(db, ctx.family.id, "payment_failed", data={"plan": p.plan}, actor=ctx.account.id)
            db.commit()
            fail("card_declined", 402)
        p.status, p.paid = "paid", now()
        sub = db.get(Subscription, ctx.family.id)
        start = max(now(), sub.period_end) if sub else now()
        end = start + PLANS[p.plan]["days"] * 86400
        if sub:
            sub.plan, sub.period_end, sub.cancel_at_period_end, sub.updated = p.plan, end, 0, now()
        else:
            db.add(Subscription(family_id=ctx.family.id, plan=p.plan, period_end=end, provider="test"))
        emit(db, ctx.family.id, "payment_succeeded", data={"plan": p.plan}, actor=ctx.account.id)
        db.commit()
        return {"payment": payment_json(p), "current": plan_of(db, ctx.family.id)}

    @app.post("/v1/billing/cancel")
    def cancel_plan(ctx: Parent, db: Db):
        if ctx.member.role != "owner":
            fail("forbidden", 403)
        sub = db.get(Subscription, ctx.family.id)
        if not sub or sub.period_end <= now():
            fail("no_subscription", 404)
        sub.cancel_at_period_end, sub.updated = 1, now()
        emit(db, ctx.family.id, "plan_canceled", data={"plan": sub.plan}, actor=ctx.account.id)
        db.commit()
        return {"current": plan_of(db, ctx.family.id)}

    # ----------------------------------------------------------- admin ----
    def admin(authorization: Annotated[str | None, Header()] = None) -> str:
        expected = os.environ.get("AMAN_ADMIN_TOKEN", "")
        if len(expected) < 24:
            fail("not_found", 404)  # admin API disabled unless a strong token is configured
        given = authorization[7:].strip() if authorization and authorization.startswith("Bearer ") else ""
        if not hmac.compare_digest(given.encode(), expected.encode()):
            fail("unauthorized", 401)
        return "admin"

    Admin = Annotated[str, Depends(admin)]

    @app.get("/v1/admin/stats")
    def admin_stats(_: Admin, db: Db):
        count = lambda q: db.scalar(q) or 0  # noqa: E731
        day = now() - 86400
        revenue = db.execute(select(Payment.currency, func.sum(Payment.amount_cents))
                             .where(Payment.status == "paid").group_by(Payment.currency)).all()
        return {
            "families": count(select(func.count()).select_from(Family)),
            "accounts": count(select(func.count()).select_from(Account)),
            "children": count(select(func.count()).select_from(Child)),
            "devices": count(select(func.count()).select_from(Device).where(Device.revoked == 0)),
            "devices_active_24h": count(select(func.count()).select_from(Device)
                                        .where(Device.revoked == 0, Device.last_seen > day)),
            "premium_families": count(select(func.count()).select_from(Subscription)
                                      .where(Subscription.period_end > now())),
            "open_tickets": count(select(func.count()).select_from(Ticket).where(Ticket.status == "open")),
            "revenue": {c: cents for c, cents in revenue},
            "billing_provider": billing_provider(),
        }

    @app.get("/v1/admin/families")
    def admin_families(_: Admin, db: Db, q: str = "", limit: int = 50):
        stmt = (select(Family, Account).join(Membership, Membership.family_id == Family.id)
                .join(Account, Account.id == Membership.account_id).where(Membership.role == "owner"))
        if q:
            like = "%" + q.lower().replace("%", "").replace("_", "") + "%"
            stmt = stmt.where(func.lower(Account.email).like(like) | func.lower(Family.name).like(like))
        rows = db.execute(stmt.order_by(Family.created.desc()).limit(max(1, min(limit, 200)))).all()
        out = []
        for fam, owner in rows:
            out.append({"id": fam.id, "name": fam.name, "owner_email": owner.email, "owner_name": owner.name,
                        "created": fam.created, "plan": plan_of(db, fam.id),
                        "children": db.scalar(select(func.count()).select_from(Child)
                                              .where(Child.family_id == fam.id)) or 0})
        return {"families": out}

    @app.get("/v1/admin/tickets")
    def admin_tickets(_: Admin, db: Db, status: str = "open"):
        stmt = select(Ticket, Family.name).join(Family, Family.id == Ticket.family_id)
        if status != "all":
            stmt = stmt.where(Ticket.status == status)
        rows = db.execute(stmt.order_by(Ticket.updated.desc()).limit(200)).all()
        return {"tickets": [ticket_json(t, family_name=n) for t, n in rows]}

    @app.get("/v1/admin/tickets/{tid}")
    def admin_ticket(tid: str, _: Admin, db: Db):
        t = db.get(Ticket, tid) or fail("not_found", 404)
        return ticket_json(t, messages_of(db, t.id), db.get(Family, t.family_id).name)

    @app.post("/v1/admin/tickets/{tid}/reply")
    def admin_reply(tid: str, body: AdminReply, _: Admin, db: Db):
        t = db.get(Ticket, tid) or fail("not_found", 404)
        db.add(TicketMessage(ticket_id=t.id, author="staff", author_name="AMAN", body=body.body))
        t.status, t.updated = ("closed" if body.close else "answered"), now()
        emit(db, t.family_id, "ticket_reply", data={"title": t.subject}, actor="admin", alert=True,
             title="AMAN", body=t.subject)
        db.commit()
        return ticket_json(t, messages_of(db, t.id), db.get(Family, t.family_id).name)

    # ------------------------------------------------------ web dashboard ----
    web_dir = os.path.join(os.path.dirname(__file__), "web")
    if os.path.isdir(web_dir):
        app.mount("/app", StaticFiles(directory=web_dir, html=True), name="web")

        @app.get("/", include_in_schema=False)
        def index():
            return RedirectResponse("/app/")

    app.state.helpers = {"emit": emit}
    return app

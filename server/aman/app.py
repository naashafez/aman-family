"""AMAN FAMILY API server v2."""

import json
import os
import time
from datetime import datetime, timedelta
from typing import Annotated, Callable
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

from fastapi import Depends, FastAPI, Header, HTTPException, Request
from fastapi.exceptions import RequestValidationError
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse, RedirectResponse
from fastapi.staticfiles import StaticFiles
from sqlalchemy import delete, func, select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session as DbSession

from . import push
from .db import (
    Account, Child, Device, Event, Family, Grant, Invite, Membership, PairingCode, Session, Task,
    TimeRequest, UsageDay, make_engine, make_sessionmaker, now,
)
from .schemas import (
    AppsBody, BonusBody, ChildIn, ChildPatch, Decision, DeviceEventBody, HealthBody, JoinFamily,
    LockBody, Login, PairBody, PinBody, Policy, Profile, PushToken, Register, RequestIn, TaskDecision,
    TaskIn, TaskSubmit, UsageBody, default_policy,
)
from .security import (
    RateLimiter, digest, hash_password, hash_pin, new_numeric_code, new_token, verify_password,
)

VERSION = "2.0.0"
SESSION_TTL = 60 * 60 * 24 * 60
PAIRING_TTL = 15 * 60
INVITE_TTL = 48 * 60 * 60
MAX_CHILDREN = 12


def fail(code: str, status: int = 400):
    raise HTTPException(status, detail=code)


def tz_of(name: str | None) -> ZoneInfo:
    try:
        return ZoneInfo(name or "UTC")
    except (ZoneInfoNotFoundError, ValueError):
        return ZoneInfo("UTC")


def local_day(tz: str | None, at: int | None = None) -> str:
    return datetime.fromtimestamp(at or time.time(), tz_of(tz)).strftime("%Y-%m-%d")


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
                "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; "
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
            push.push_async(list(set(tokens)), title or kind, body,
                            {"kind": kind, "child_id": child_id or ""})

    def account_json(a: Account, m: Membership) -> dict:
        return {"id": a.id, "email": a.email, "name": a.name, "locale": a.locale, "role": m.role}

    def device_json(d: Device) -> dict:
        return {"id": d.id, "name": d.name, "model": d.model, "os_version": d.os_version,
                "app_version": d.app_version, "timezone": d.timezone, "last_seen": d.last_seen,
                "health": loads(d.health, {}), "created": d.created}

    def grants_today(db: DbSession, child: Child, day: str) -> list[dict]:
        rows = db.scalars(select(Grant).where(Grant.child_id == child.id, Grant.day == day)).all()
        return [{"minutes": g.minutes, "package": g.package, "source": g.source} for g in rows]

    def child_summary(db: DbSession, c: Child) -> dict:
        tz = child_tz(db, c)
        day = local_day(tz)
        devices = db.scalars(select(Device).where(Device.child_id == c.id, Device.revoked == 0)).all()
        used = db.scalar(select(func.max(UsageDay.total_minutes))
                         .where(UsageDay.child_id == c.id, UsageDay.day == day)) or 0
        pending = db.scalar(select(func.count()).select_from(TimeRequest)
                            .where(TimeRequest.child_id == c.id, TimeRequest.status == "pending")) or 0
        bonus = sum(g["minutes"] for g in grants_today(db, c, day) if not g["package"])
        policy = loads(c.policy, {})
        return {"id": c.id, "name": c.name, "birth_year": c.birth_year, "avatar": c.avatar,
                "points": c.points, "policy_version": c.policy_version,
                "today": {"day": day, "used_minutes": used, "bonus_minutes": bonus,
                          "limit_minutes": policy.get("daily_limit_minutes")},
                "locked": bool(policy.get("lock_until") and policy["lock_until"] > now()),
                "pending_requests": pending, "devices": [device_json(d) for d in devices]}

    def save_policy(db: DbSession, c: Child, p: Policy) -> None:
        c.policy = p.model_dump_json()
        c.policy_version += 1

    def grant(db: DbSession, child: Child, minutes: int, source: str, package: str | None = None):
        db.add(Grant(child_id=child.id, day=local_day(child_tz(db, child)), minutes=minutes,
                     package=package, source=source))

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
            out.append({"child": child_summary(db, c), "policy": loads(c.policy, {}),
                        "usage": [{"day": u.day, "total_minutes": u.total_minutes, "apps": loads(u.apps, [])}
                                  for u in usage]})
        return {"account": account_json(ctx.account, ctx.member), "family": ctx.family.name,
                "children": out, "exported": now()}

    @app.delete("/v1/me", status_code=204)
    def delete_me(ctx: Parent, db: Db):
        """Delete the account. An owner deletion removes the whole family and all its data."""
        if ctx.member.role == "owner":
            fid = ctx.family.id
            child_ids = db.scalars(select(Child.id).where(Child.family_id == fid)).all()
            for model in (UsageDay, Grant, TimeRequest, Task, PairingCode, Device):
                db.execute(delete(model).where(model.child_id.in_(child_ids)))
            db.execute(delete(Child).where(Child.family_id == fid))
            db.execute(delete(Event).where(Event.family_id == fid))
            db.execute(delete(Invite).where(Invite.family_id == fid))
            members = db.scalars(select(Membership.account_id).where(Membership.family_id == fid)).all()
            db.execute(delete(Membership).where(Membership.family_id == fid))
            db.execute(delete(Session).where(Session.account_id.in_(members)))
            db.execute(delete(Account).where(Account.id.in_(members)))
            db.execute(delete(Family).where(Family.id == fid))
        else:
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
        return {**child_summary(db, c), "policy": loads(c.policy, {}),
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
        for model in (UsageDay, Grant, TimeRequest, Task, PairingCode, Device):
            db.execute(delete(model).where(model.child_id == c.id))
        db.delete(c)
        emit(db, ctx.family.id, "child_removed", cid, {"name": c.name}, ctx.account.id)
        db.commit()

    @app.get("/v1/children/{cid}/policy")
    def get_policy(cid: str, ctx: Parent, db: Db):
        c = child_of(db, ctx, cid)
        return {"version": c.policy_version, "policy": loads(c.policy, {})}

    @app.put("/v1/children/{cid}/policy")
    def put_policy(cid: str, body: Policy, ctx: Parent, db: Db):
        c = child_of(db, ctx, cid)
        save_policy(db, c, body)
        emit(db, ctx.family.id, "policy_updated", c.id, {"version": c.policy_version}, ctx.account.id)
        db.commit()
        return {"version": c.policy_version, "policy": loads(c.policy, {})}

    @app.post("/v1/children/{cid}/lock")
    def lock(cid: str, body: LockBody, ctx: Parent, db: Db):
        c = child_of(db, ctx, cid)
        p = Policy.model_validate(loads(c.policy, {}))
        p.lock_until = now() + body.minutes * 60 if body.minutes else None
        save_policy(db, c, p)
        emit(db, ctx.family.id, "locked" if body.minutes else "unlocked", c.id,
             {"minutes": body.minutes}, ctx.account.id)
        db.commit()
        return {"lock_until": p.lock_until, "version": c.policy_version}

    @app.post("/v1/children/{cid}/bonus", status_code=201)
    def bonus(cid: str, body: BonusBody, ctx: Parent, db: Db):
        c = child_of(db, ctx, cid)
        grant(db, c, body.minutes, "manual")
        emit(db, ctx.family.id, "bonus_granted", c.id, {"minutes": body.minutes}, ctx.account.id)
        db.commit()
        return child_summary(db, c)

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
            e["total_minutes"] = max(e["total_minutes"], r.total_minutes)  # several devices: busiest one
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

    @app.delete("/v1/devices/{did}", status_code=204)
    def unlink_device(did: str, ctx: Parent, db: Db):
        d = db.get(Device, did)
        if not d or db.get(Child, d.child_id).family_id != ctx.family.id:
            fail("not_found", 404)
        d.revoked = 1
        emit(db, ctx.family.id, "device_unlinked", d.child_id, {"name": d.name}, ctx.account.id)
        db.commit()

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
        if body.approve:
            r.granted_minutes = body.minutes or r.minutes
            grant(db, c, r.granted_minutes, "request", r.package if r.kind == "unblock_app" else None)
        emit(db, ctx.family.id, "request_" + r.status, c.id,
             {"minutes": r.granted_minutes, "package": r.package}, ctx.account.id)
        db.commit()
        return request_json(r, c.name)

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
        q = select(Event).where(Event.family_id == ctx.family.id)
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
        d.last_seen = now()
        db.commit()
        return {"child": {"id": c.id, "name": c.name, "avatar": c.avatar, "points": c.points},
                "policy_version": c.policy_version, "policy": loads(c.policy, {}), "pin_hash": fam.pin_hash,
                "day": day, "grants": grants_today(db, c, day), "tasks": [task_json(t) for t in tasks],
                "requests": [request_json(r) for r in reqs], "server_time": now()}

    @app.put("/v1/device/apps", status_code=204)
    def device_apps(body: AppsBody, d: Dev, db: Db):
        d.apps = json.dumps([a.model_dump() for a in body.apps if not a.system])
        db.commit()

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
        critical = ("accessibility", "usage_access", "vpn", "device_admin")
        lost = [k for k in critical if old.get(k) and not new[k]]
        if lost:
            c = db.get(Child, d.child_id)
            emit(db, c.family_id, "protection_off", c.id, {"device": d.name, "lost": lost}, "device:" + d.id,
                 alert=True, title="AMAN", body=f"{c.name}: {', '.join(lost)}")
        db.commit()

    @app.post("/v1/device/events", status_code=204)
    def device_event(body: DeviceEventBody, d: Dev, db: Db):
        c = db.get(Child, d.child_id)
        alert = body.kind in ("tamper_attempt", "protection_off", "sos", "limit_reached")
        emit(db, c.family_id, body.kind, c.id, {"device": d.name, "package": body.package, "detail": body.detail},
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
        r = TimeRequest(child_id=c.id, device_id=d.id, kind=body.kind, minutes=body.minutes,
                        package=body.package, reason=body.reason, day=local_day(d.timezone))
        db.add(r)
        emit(db, c.family_id, "time_request", c.id, {"minutes": r.minutes, "reason": r.reason,
                                                       "package": r.package}, "device:" + d.id,
             alert=True, title="AMAN", body=f"{c.name}: +{r.minutes}")
        db.commit()
        return request_json(r, c.name)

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

    @app.post("/v1/device/unlink", status_code=204)
    def device_unlink(d: Dev, db: Db):
        """Called by the child app after the guardian PIN was entered on the device."""
        d.revoked = 1
        c = db.get(Child, d.child_id)
        emit(db, c.family_id, "device_unlinked", c.id, {"name": d.name, "by": "device_pin"},
             "device:" + d.id, alert=True, title="AMAN", body=f"{c.name}: {d.name}")
        db.commit()

    # ------------------------------------------------------ web dashboard ----
    web_dir = os.path.join(os.path.dirname(__file__), "web")
    if os.path.isdir(web_dir):
        app.mount("/app", StaticFiles(directory=web_dir, html=True), name="web")

        @app.get("/", include_in_schema=False)
        def index():
            return RedirectResponse("/app/")

    app.state.helpers = {"emit": emit}
    return app

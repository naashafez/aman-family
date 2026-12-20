"""Database models for AMAN FAMILY server v2.

Works with PostgreSQL in production and SQLite for development and tests.
All timestamps are Unix seconds (UTC). JSON documents are stored as text so the
schema stays portable between both databases.
"""
from __future__ import annotations

import os
import time
import uuid
from pathlib import Path

from sqlalchemy import (
    BigInteger, ForeignKey, Index, Integer, String, Text, UniqueConstraint, create_engine, event,
)
from sqlalchemy.engine import Engine, make_url
from sqlalchemy.orm import DeclarativeBase, Mapped, mapped_column, sessionmaker


def now() -> int:
    return int(time.time())


def new_id() -> str:
    return str(uuid.uuid4())


class Base(DeclarativeBase):
    pass


class Account(Base):
    __tablename__ = "accounts"
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    email: Mapped[str] = mapped_column(String(254), unique=True)
    name: Mapped[str] = mapped_column(String(80))
    password_hash: Mapped[str] = mapped_column(Text)
    locale: Mapped[str] = mapped_column(String(2), default="ar")
    created: Mapped[int] = mapped_column(Integer, default=now)


class Family(Base):
    __tablename__ = "families"
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    name: Mapped[str] = mapped_column(String(80))
    # PBKDF2 hash of the guardian PIN, shared with paired devices so the PIN
    # can be checked offline on the child's phone.
    pin_hash: Mapped[str | None] = mapped_column(Text, nullable=True)
    created: Mapped[int] = mapped_column(Integer, default=now)
    report_week: Mapped[str] = mapped_column(String(10), default="")  # ISO week of the last weekly report notice


class Membership(Base):
    __tablename__ = "memberships"
    __table_args__ = (UniqueConstraint("family_id", "account_id"),)
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    family_id: Mapped[str] = mapped_column(ForeignKey("families.id", ondelete="CASCADE"), index=True)
    account_id: Mapped[str] = mapped_column(ForeignKey("accounts.id", ondelete="CASCADE"), index=True)
    role: Mapped[str] = mapped_column(String(12))  # owner | guardian
    created: Mapped[int] = mapped_column(Integer, default=now)


class Session(Base):
    __tablename__ = "sessions"
    token_hash: Mapped[str] = mapped_column(String(64), primary_key=True)
    account_id: Mapped[str] = mapped_column(ForeignKey("accounts.id", ondelete="CASCADE"), index=True)
    created: Mapped[int] = mapped_column(Integer, default=now)
    expires: Mapped[int] = mapped_column(Integer)
    push_token: Mapped[str | None] = mapped_column(Text, nullable=True)


class Invite(Base):
    __tablename__ = "invites"
    code_hash: Mapped[str] = mapped_column(String(64), primary_key=True)
    family_id: Mapped[str] = mapped_column(ForeignKey("families.id", ondelete="CASCADE"), index=True)
    expires: Mapped[int] = mapped_column(Integer)
    used: Mapped[int] = mapped_column(Integer, default=0)


class Child(Base):
    __tablename__ = "children"
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    family_id: Mapped[str] = mapped_column(ForeignKey("families.id", ondelete="CASCADE"), index=True)
    name: Mapped[str] = mapped_column(String(60))
    birth_year: Mapped[int | None] = mapped_column(Integer, nullable=True)
    avatar: Mapped[str] = mapped_column(String(24), default="star")
    photo: Mapped[int] = mapped_column(Integer, default=0)  # version of the profile photo; 0 = none
    policy: Mapped[str] = mapped_column(Text)
    policy_version: Mapped[int] = mapped_column(Integer, default=1)
    points: Mapped[int] = mapped_column(Integer, default=0)
    created: Mapped[int] = mapped_column(Integer, default=now)


class PairingCode(Base):
    __tablename__ = "pairing_codes"
    code_hash: Mapped[str] = mapped_column(String(64), primary_key=True)
    child_id: Mapped[str] = mapped_column(ForeignKey("children.id", ondelete="CASCADE"), index=True)
    expires: Mapped[int] = mapped_column(Integer)
    used: Mapped[int] = mapped_column(Integer, default=0)


class UnlockCode(Base):
    """One-time code a parent creates when the child asks to open a locked phone."""
    __tablename__ = "unlock_codes"
    child_id: Mapped[str] = mapped_column(ForeignKey("children.id", ondelete="CASCADE"), primary_key=True)
    code_hash: Mapped[str] = mapped_column(String(64))
    expires: Mapped[int] = mapped_column(Integer)
    attempts: Mapped[int] = mapped_column(Integer, default=0)


class Device(Base):
    __tablename__ = "devices"
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    child_id: Mapped[str] = mapped_column(ForeignKey("children.id", ondelete="CASCADE"), index=True)
    name: Mapped[str] = mapped_column(String(80))
    model: Mapped[str] = mapped_column(String(80), default="")
    os_version: Mapped[str] = mapped_column(String(40), default="")
    app_version: Mapped[str] = mapped_column(String(40), default="")
    timezone: Mapped[str] = mapped_column(String(64), default="UTC")
    token_hash: Mapped[str] = mapped_column(String(64), unique=True)
    health: Mapped[str] = mapped_column(Text, default="{}")
    apps: Mapped[str] = mapped_column(Text, default="[]")
    revoked: Mapped[int] = mapped_column(Integer, default=0)
    last_seen: Mapped[int] = mapped_column(Integer, default=now)
    created: Mapped[int] = mapped_column(Integer, default=now)
    push_token: Mapped[str | None] = mapped_column(Text, nullable=True)
    # A lock for this device only (the child's other phones or computers stay open).
    lock_until: Mapped[int | None] = mapped_column(Integer, nullable=True)
    lock_full: Mapped[int] = mapped_column(Integer, default=0)
    # The last_seen value the parents were already told about ("lost contact"), so they hear it once.
    offline_alerted: Mapped[int] = mapped_column(Integer, default=0)
    # Protection the phone lost and since when: {"lost": {"accessibility": ts}, "told": [...], "alerted": ts}
    prot_state: Mapped[str] = mapped_column(Text, default="{}")


class UsageDay(Base):
    __tablename__ = "usage_days"
    __table_args__ = (UniqueConstraint("device_id", "day"),)
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    device_id: Mapped[str] = mapped_column(ForeignKey("devices.id", ondelete="CASCADE"), index=True)
    child_id: Mapped[str] = mapped_column(ForeignKey("children.id", ondelete="CASCADE"), index=True)
    day: Mapped[str] = mapped_column(String(10))  # YYYY-MM-DD in the device's timezone
    total_minutes: Mapped[int] = mapped_column(Integer, default=0)
    apps: Mapped[str] = mapped_column(Text, default="[]")
    blocked_attempts: Mapped[int] = mapped_column(Integer, default=0)
    updated: Mapped[int] = mapped_column(Integer, default=now)


class TimeRequest(Base):
    __tablename__ = "time_requests"
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    child_id: Mapped[str] = mapped_column(ForeignKey("children.id", ondelete="CASCADE"), index=True)
    device_id: Mapped[str | None] = mapped_column(ForeignKey("devices.id", ondelete="SET NULL"), nullable=True)
    kind: Mapped[str] = mapped_column(String(16))  # extra_time | unblock_app | unlock_code
    minutes: Mapped[int] = mapped_column(Integer, default=0)
    package: Mapped[str | None] = mapped_column(String(200), nullable=True)
    reason: Mapped[str] = mapped_column(String(300), default="")
    status: Mapped[str] = mapped_column(String(12), default="pending")
    granted_minutes: Mapped[int] = mapped_column(Integer, default=0)
    day: Mapped[str] = mapped_column(String(10))
    created: Mapped[int] = mapped_column(Integer, default=now)
    decided: Mapped[int | None] = mapped_column(Integer, nullable=True)
    decided_by: Mapped[str | None] = mapped_column(String(36), nullable=True)


class Grant(Base):
    __tablename__ = "grants"
    __table_args__ = (Index("ix_grants_child_day", "child_id", "day"),)
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    child_id: Mapped[str] = mapped_column(ForeignKey("children.id", ondelete="CASCADE"))
    day: Mapped[str] = mapped_column(String(10))
    minutes: Mapped[int] = mapped_column(Integer)
    package: Mapped[str | None] = mapped_column(String(200), nullable=True)
    source: Mapped[str] = mapped_column(String(12))  # request | task | manual
    created: Mapped[int] = mapped_column(Integer, default=now)


class Task(Base):
    __tablename__ = "tasks"
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    child_id: Mapped[str] = mapped_column(ForeignKey("children.id", ondelete="CASCADE"), index=True)
    title: Mapped[str] = mapped_column(String(120))
    reward_minutes: Mapped[int] = mapped_column(Integer, default=0)
    reward_points: Mapped[int] = mapped_column(Integer, default=0)
    status: Mapped[str] = mapped_column(String(12), default="open")  # open|submitted|approved|rejected
    note: Mapped[str] = mapped_column(String(300), default="")
    due: Mapped[int | None] = mapped_column(Integer, nullable=True)
    created: Mapped[int] = mapped_column(Integer, default=now)
    submitted: Mapped[int | None] = mapped_column(Integer, nullable=True)
    decided: Mapped[int | None] = mapped_column(Integer, nullable=True)


class Event(Base):
    """Family notification feed (also the audit trail)."""
    __tablename__ = "events"
    __table_args__ = (Index("ix_events_family_created", "family_id", "created"),)
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    family_id: Mapped[str] = mapped_column(ForeignKey("families.id", ondelete="CASCADE"))
    child_id: Mapped[str | None] = mapped_column(String(36), nullable=True)
    kind: Mapped[str] = mapped_column(String(40))
    data: Mapped[str] = mapped_column(Text, default="{}")
    actor: Mapped[str] = mapped_column(String(48), default="")
    alert: Mapped[int] = mapped_column(Integer, default=0)
    read: Mapped[int] = mapped_column(Integer, default=0)
    created: Mapped[int] = mapped_column(Integer, default=now)
    hidden: Mapped[int] = mapped_column(Integer, default=0)  # cleared from the feed; kept for the reports


class Subscription(Base):
    """One row per family that ever paid. No row (or an expired period) means the free plan."""
    __tablename__ = "subscriptions"
    family_id: Mapped[str] = mapped_column(ForeignKey("families.id", ondelete="CASCADE"), primary_key=True)
    plan: Mapped[str] = mapped_column(String(24))
    period_end: Mapped[int] = mapped_column(Integer)
    cancel_at_period_end: Mapped[int] = mapped_column(Integer, default=0)
    provider: Mapped[str] = mapped_column(String(24), default="test")
    updated: Mapped[int] = mapped_column(Integer, default=now)


class Payment(Base):
    __tablename__ = "payments"
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    family_id: Mapped[str] = mapped_column(ForeignKey("families.id", ondelete="CASCADE"), index=True)
    account_id: Mapped[str] = mapped_column(String(36))
    plan: Mapped[str] = mapped_column(String(24))
    amount_cents: Mapped[int] = mapped_column(Integer)
    currency: Mapped[str] = mapped_column(String(3))
    provider: Mapped[str] = mapped_column(String(24))
    status: Mapped[str] = mapped_column(String(12), default="pending")  # pending | paid | failed
    created: Mapped[int] = mapped_column(Integer, default=now)
    paid: Mapped[int | None] = mapped_column(Integer, nullable=True)


class Ticket(Base):
    __tablename__ = "tickets"
    __table_args__ = (Index("ix_tickets_status_updated", "status", "updated"),)
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    family_id: Mapped[str] = mapped_column(ForeignKey("families.id", ondelete="CASCADE"), index=True)
    account_id: Mapped[str] = mapped_column(String(36))
    subject: Mapped[str] = mapped_column(String(120))
    category: Mapped[str] = mapped_column(String(20))
    status: Mapped[str] = mapped_column(String(12), default="open")  # open | answered | closed
    created: Mapped[int] = mapped_column(Integer, default=now)
    updated: Mapped[int] = mapped_column(Integer, default=now)


class TicketMessage(Base):
    __tablename__ = "ticket_messages"
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    ticket_id: Mapped[str] = mapped_column(ForeignKey("tickets.id", ondelete="CASCADE"), index=True)
    author: Mapped[str] = mapped_column(String(8))  # user | staff
    author_name: Mapped[str] = mapped_column(String(80), default="")
    body: Mapped[str] = mapped_column(Text)
    created: Mapped[int] = mapped_column(Integer, default=now)
    # microsecond timestamp: keeps message order stable when several arrive within one second
    seq: Mapped[int] = mapped_column(BigInteger, default=lambda: time.time_ns() // 1000)


class ChatKey(Base):
    """Public key of one signed-in app (a parent's login or a child's phone) for end-to-end encrypted chat.
    The private key never leaves that app; the server only stores and hands out public keys."""
    __tablename__ = "chat_keys"
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    family_id: Mapped[str] = mapped_column(ForeignKey("families.id", ondelete="CASCADE"), index=True)
    member: Mapped[str] = mapped_column(String(48), index=True)  # acct:<account id> | child:<child id>
    owner: Mapped[str] = mapped_column(String(80), unique=True)  # sess:<token hash> | dev:<device id>
    public_key: Mapped[str] = mapped_column(Text)  # P-256 SubjectPublicKeyInfo, base64
    created: Mapped[int] = mapped_column(Integer, default=now)


class ChatMessage(Base):
    """An encrypted message. The server sees who wrote to which conversation and when, never the content:
    body is AES-GCM ciphertext, and keys holds the message key wrapped for each recipient key."""
    __tablename__ = "chat_messages"
    __table_args__ = (Index("ix_chat_conv_seq", "family_id", "conv", "seq"),)
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    family_id: Mapped[str] = mapped_column(ForeignKey("families.id", ondelete="CASCADE"), index=True)
    conv: Mapped[str] = mapped_column(String(48))  # family | child:<child id>
    sender: Mapped[str] = mapped_column(String(48))  # acct:<id> | child:<id>
    sender_name: Mapped[str] = mapped_column(String(80), default="")
    sender_key: Mapped[str] = mapped_column(String(36), default="")
    header: Mapped[str] = mapped_column(Text, default="{}")  # {"v":1,"eph":..,"iv":..}
    body: Mapped[str] = mapped_column(Text, default="")
    keys: Mapped[str] = mapped_column(Text, default="{}")  # {key id: wrapped key}
    files: Mapped[str] = mapped_column(Text, default="[]")  # ids of encrypted attachments
    deleted: Mapped[int] = mapped_column(Integer, default=0)
    created: Mapped[int] = mapped_column(Integer, default=now)
    seq: Mapped[int] = mapped_column(BigInteger, default=lambda: time.time_ns() // 1000)


class ChatFile(Base):
    """An encrypted attachment stored on disk; the key to open it is inside the encrypted message."""
    __tablename__ = "chat_files"
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    family_id: Mapped[str] = mapped_column(ForeignKey("families.id", ondelete="CASCADE"), index=True)
    conv: Mapped[str] = mapped_column(String(48))
    uploader: Mapped[str] = mapped_column(String(48))
    size: Mapped[int] = mapped_column(Integer)
    message_id: Mapped[str | None] = mapped_column(String(36), nullable=True, index=True)
    created: Mapped[int] = mapped_column(Integer, default=now)


class ChatScheduled(Base):
    """A message a parent wrote now to be delivered later (a reminder). Encrypted like any message: the
    server keeps the ciphertext and the time, never the content, and publishes it when it is due."""
    __tablename__ = "chat_scheduled"
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    family_id: Mapped[str] = mapped_column(ForeignKey("families.id", ondelete="CASCADE"), index=True)
    conv: Mapped[str] = mapped_column(String(48))
    sender: Mapped[str] = mapped_column(String(48))
    sender_name: Mapped[str] = mapped_column(String(80), default="")
    owner: Mapped[str] = mapped_column(String(80))  # the app that wrote it (sess:<hash>)
    sender_key: Mapped[str] = mapped_column(String(36), default="")
    header: Mapped[str] = mapped_column(Text, default="{}")
    body: Mapped[str] = mapped_column(Text, default="")
    keys: Mapped[str] = mapped_column(Text, default="{}")
    send_at: Mapped[int] = mapped_column(Integer, index=True)
    created: Mapped[int] = mapped_column(Integer, default=now)


class ChatRead(Base):
    """How far each member has received and read in a conversation: unread badges and message ticks."""
    __tablename__ = "chat_reads"
    __table_args__ = (UniqueConstraint("family_id", "conv", "member"),)
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    family_id: Mapped[str] = mapped_column(ForeignKey("families.id", ondelete="CASCADE"), index=True)
    conv: Mapped[str] = mapped_column(String(48))
    member: Mapped[str] = mapped_column(String(48))
    seq: Mapped[int] = mapped_column(BigInteger, default=0)
    delivered: Mapped[int] = mapped_column(BigInteger, default=0)  # highest message one of their apps fetched


class LocationPoint(Base):
    """One encrypted position of a child's device. Only the family's apps can read it: the server stores
    when and from which device, never where. Kept for LOCATION_DAYS days."""
    __tablename__ = "location_points"
    __table_args__ = (Index("ix_loc_child_seq", "child_id", "seq"),)
    id: Mapped[str] = mapped_column(String(36), primary_key=True, default=new_id)
    family_id: Mapped[str] = mapped_column(ForeignKey("families.id", ondelete="CASCADE"), index=True)
    child_id: Mapped[str] = mapped_column(String(36))
    device_id: Mapped[str] = mapped_column(String(36))
    reason: Mapped[str] = mapped_column(String(16), default="auto")  # auto | request | sos | zone | manual
    header: Mapped[str] = mapped_column(Text, default="{}")
    body: Mapped[str] = mapped_column(Text, default="")
    keys: Mapped[str] = mapped_column(Text, default="{}")
    created: Mapped[int] = mapped_column(Integer, default=now)
    seq: Mapped[int] = mapped_column(BigInteger, default=lambda: time.time_ns() // 1000)


class LocationZones(Base):
    """A child's safe places (home, school...), encrypted like a message for the parents and the child's
    devices, which check arrivals and departures themselves."""
    __tablename__ = "location_zones"
    child_id: Mapped[str] = mapped_column(String(36), primary_key=True)
    family_id: Mapped[str] = mapped_column(ForeignKey("families.id", ondelete="CASCADE"), index=True)
    header: Mapped[str] = mapped_column(Text, default="{}")
    body: Mapped[str] = mapped_column(Text, default="")
    keys: Mapped[str] = mapped_column(Text, default="{}")
    version: Mapped[int] = mapped_column(Integer, default=1)
    updated: Mapped[int] = mapped_column(Integer, default=now)


def make_engine(url: str | None = None) -> Engine:
    url = url or os.environ.get("AMAN_DATABASE_URL") or "sqlite:///data/aman.db"
    parsed = make_url(url)
    backend = parsed.get_backend_name()
    if backend == "sqlite":
        if parsed.database not in (None, "", ":memory:"):
            Path(parsed.database).parent.mkdir(parents=True, exist_ok=True)
        kwargs: dict = {"connect_args": {"check_same_thread": False, "timeout": 15}}
        if parsed.database in (None, "", ":memory:"):
            from sqlalchemy.pool import StaticPool
            kwargs["poolclass"] = StaticPool
        engine = create_engine(url, **kwargs)

        @event.listens_for(engine, "connect")
        def _pragmas(conn, _):  # pragma: no cover - trivial
            cur = conn.cursor()
            cur.execute("PRAGMA foreign_keys=ON")
            cur.execute("PRAGMA journal_mode=WAL")
            cur.close()
        return engine
    if backend != "postgresql":
        raise ValueError("Use SQLite or PostgreSQL")
    return create_engine(url, pool_pre_ping=True, pool_size=10, max_overflow=20)


# Columns added after the first release. create_all() makes new tables but never alters existing
# ones, so these are added in place on start-up. Additive only: nothing is dropped or rewritten.
ADDED_COLUMNS: list[tuple[str, str, str]] = [
    ("devices", "push_token", "TEXT"),
    ("devices", "lock_until", "INTEGER"),
    ("devices", "lock_full", "INTEGER DEFAULT 0"),
    ("devices", "offline_alerted", "INTEGER DEFAULT 0"),
    ("devices", "prot_state", "TEXT DEFAULT '{}'"),
    ("events", "hidden", "INTEGER DEFAULT 0"),
    ("families", "report_week", "VARCHAR(10) DEFAULT ''"),
    ("children", "photo", "INTEGER DEFAULT 0"),
    ("chat_reads", "delivered", "BIGINT DEFAULT 0"),
]


def upgrade(engine: Engine) -> list[str]:
    from sqlalchemy import inspect, text
    insp = inspect(engine)
    done = []
    with engine.begin() as conn:
        for table, column, ddl in ADDED_COLUMNS:
            if table in insp.get_table_names() and column not in {c["name"] for c in insp.get_columns(table)}:
                conn.execute(text(f"ALTER TABLE {table} ADD COLUMN {column} {ddl}"))
                done.append(f"{table}.{column}")
    return done


def make_sessionmaker(engine: Engine) -> sessionmaker:
    Base.metadata.create_all(engine)
    upgrade(engine)
    return sessionmaker(engine, expire_on_commit=False)

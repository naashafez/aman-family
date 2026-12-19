"""Request/response schemas and the child policy document."""
from __future__ import annotations

import re
from typing import Literal

from pydantic import BaseModel, ConfigDict, EmailStr, Field, field_validator, model_validator

Locale = Literal["ar", "tr", "en", "es", "fr", "ru"]
HHMM = re.compile(r"^([01]\d|2[0-3]):[0-5]\d$")
PACKAGE = re.compile(r"^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$")
DOMAIN = re.compile(r"^(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}$")

APP_CATEGORIES = ("game", "social", "video", "audio", "image", "news", "maps", "productivity", "other")
WEB_CATEGORIES = ("adult", "gambling", "social", "games", "video")


class Strict(BaseModel):
    model_config = ConfigDict(extra="forbid", str_strip_whitespace=True)


# ---------------------------------------------------------------- policy ----
class Schedule(Strict):
    id: str = Field(min_length=1, max_length=40)
    kind: Literal["bedtime", "study", "exam", "custom"]
    name: str = Field(default="", max_length=60)
    days: list[int] = Field(min_length=1, max_length=7)  # ISO weekday 1=Mon .. 7=Sun
    start: str
    end: str
    enabled: bool = True
    allowed_packages: list[str] = Field(default_factory=list, max_length=200)

    @field_validator("days")
    @classmethod
    def _days(cls, v: list[int]) -> list[int]:
        if any(d < 1 or d > 7 for d in v):
            raise ValueError("days must be 1..7")
        return sorted(set(v))

    @field_validator("start", "end")
    @classmethod
    def _time(cls, v: str) -> str:
        if not HHMM.match(v):
            raise ValueError("time must be HH:MM")
        return v

    @model_validator(mode="after")
    def _distinct(self):
        if self.start == self.end:
            raise ValueError("start and end must differ")
        return self


class AppRule(Strict):
    package: str = Field(max_length=200)
    mode: Literal["allow", "block", "limit"]
    limit_minutes: int | None = Field(default=None, ge=1, le=1440)

    @field_validator("package")
    @classmethod
    def _pkg(cls, v: str) -> str:
        if not PACKAGE.match(v):
            raise ValueError("invalid package name")
        return v

    @model_validator(mode="after")
    def _limit(self):
        if self.mode == "limit" and self.limit_minutes is None:
            raise ValueError("limit_minutes required for limit mode")
        if self.mode != "limit":
            self.limit_minutes = None
        return self


class WebPolicy(Strict):
    enabled: bool = True
    safe_dns: bool = True
    blocked_categories: list[Literal["adult", "gambling", "social", "games", "video"]] = Field(
        default_factory=lambda: ["adult", "gambling"])
    blocked_domains: list[str] = Field(default_factory=list, max_length=500)
    allowed_domains: list[str] = Field(default_factory=list, max_length=500)

    @field_validator("blocked_domains", "allowed_domains")
    @classmethod
    def _domains(cls, v: list[str]) -> list[str]:
        out = []
        for d in v:
            d = d.strip().lower().removeprefix("http://").removeprefix("https://").split("/")[0]
            d = d.removeprefix("www.")
            if not DOMAIN.match(d):
                raise ValueError(f"invalid domain: {d}")
            out.append(d)
        return sorted(set(out))


class LocationPolicy(Strict):
    enabled: bool = True  # share the child's position with the parents (end-to-end encrypted)
    interval_minutes: int = Field(default=15, ge=5, le=60)


class TrustedContact(Strict):
    name: str = Field(min_length=1, max_length=60)
    number: str = Field(pattern=r"^\+?[0-9 ()-]{3,24}$")


class ContactsPolicy(Strict):
    """Calls from numbers that are not in the child's phone book nor in the trusted list."""
    block_unknown_calls: bool = False
    alert_unknown_calls: bool = True
    trusted: list[TrustedContact] = Field(default_factory=list, max_length=50)


class RewardsPolicy(Strict):
    """Points from tasks (or given by a parent) can be swapped by the child for extra screen time."""
    enabled: bool = True
    cost_15: int = Field(default=20, ge=1, le=1000)  # points for 15 minutes
    daily_max_minutes: int = Field(default=60, ge=0, le=240)  # most minutes bought with points in one day


class RedeemBody(Strict):
    minutes: Literal[15, 30, 45, 60]


class PointsBody(Strict):
    delta: int = Field(ge=-1000, le=1000)
    reason: str = Field(default="", max_length=100)

    @field_validator("delta")
    @classmethod
    def _nz(cls, v: int) -> int:
        if v == 0:
            raise ValueError("delta must not be 0")
        return v


class Policy(Strict):
    daily_limit_minutes: int | None = Field(default=None, ge=0, le=1440)
    weekend_limit_minutes: int | None = Field(default=None, ge=0, le=1440)
    weekend_days: list[int] = Field(default_factory=lambda: [5, 6], max_length=7)  # ISO: Fri+Sat
    # A different limit for each weekday, Monday first (ISO 1..7). When set it replaces the daily and
    # weekend limits; an empty day (None) has no limit.
    day_limits: list[int | None] | None = Field(default=None, min_length=7, max_length=7)
    blocked_categories: list[Literal[APP_CATEGORIES]] = Field(default_factory=list)  # type: ignore[valid-type]
    app_rules: list[AppRule] = Field(default_factory=list, max_length=500)
    always_allowed: list[str] = Field(default_factory=list, max_length=100)
    schedules: list[Schedule] = Field(default_factory=list, max_length=30)
    web: WebPolicy = Field(default_factory=WebPolicy)
    lock_until: int | None = None  # epoch seconds; instant "lock now"
    lock_full: bool = False  # while locked, cover the whole phone (only calls stay open)
    paused: bool = False  # parent temporarily disabled all restrictions
    location: LocationPolicy = Field(default_factory=LocationPolicy)
    shared_limit: bool = True  # one daily allowance for all of the child's devices (else one per device)
    uninstall_protection: bool = True
    rewards: RewardsPolicy = Field(default_factory=RewardsPolicy)
    contacts: ContactsPolicy = Field(default_factory=ContactsPolicy)
    risk_alerts: bool = True  # on-device check of chat apps for grooming, bullying and self-harm signs
    approve_new_apps: bool = True  # a newly installed app stays closed until a parent allows it
    # Apps waiting for a parent's answer. Kept by the server (a parent decides through its own endpoint).
    pending_apps: list[str] = Field(default_factory=list, max_length=100)

    @field_validator("day_limits")
    @classmethod
    def _dl(cls, v: list[int | None] | None) -> list[int | None] | None:
        if v is not None and any(m is not None and not 0 <= m <= 1440 for m in v):
            raise ValueError("day limits must be 0..1440")
        return v

    @field_validator("weekend_days")
    @classmethod
    def _wd(cls, v: list[int]) -> list[int]:
        if any(d < 1 or d > 7 for d in v):
            raise ValueError("days must be 1..7")
        return sorted(set(v))

    @field_validator("always_allowed", "pending_apps")
    @classmethod
    def _pkgs(cls, v: list[str]) -> list[str]:
        for p in v:
            if not PACKAGE.match(p):
                raise ValueError(f"invalid package: {p}")
        return sorted(set(v))

    @model_validator(mode="after")
    def _unique(self):
        pk = [r.package for r in self.app_rules]
        if len(pk) != len(set(pk)):
            raise ValueError("duplicate app rule")
        ids = [s.id for s in self.schedules]
        if len(ids) != len(set(ids)):
            raise ValueError("duplicate schedule id")
        return self


def default_policy() -> Policy:
    # Nothing is limited until the parent chooses it: a phone must never lock "by itself" right after
    # pairing. The schedules are ready-made but switched off.
    return Policy(
        daily_limit_minutes=None,
        schedules=[
            Schedule(id="bedtime", kind="bedtime", name="", days=[1, 2, 3, 4, 5, 6, 7],
                     start="21:30", end="07:00", enabled=False),
            Schedule(id="study", kind="study", name="", days=[1, 2, 3, 4, 7],
                     start="16:00", end="18:00", enabled=False),
        ],
    )


# ------------------------------------------------------------------ auth ----
class Register(Strict):
    email: EmailStr
    password: str = Field(min_length=8, max_length=128)
    name: str = Field(min_length=1, max_length=80)
    family_name: str = Field(default="", max_length=80)
    locale: Locale = "ar"


class Login(Strict):
    email: EmailStr
    password: str = Field(min_length=1, max_length=128)


class PushToken(Strict):
    token: str = Field(min_length=10, max_length=4096)


class Profile(Strict):
    name: str | None = Field(default=None, min_length=1, max_length=80)
    locale: Locale | None = None


class PinBody(Strict):
    pin: str = Field(pattern=r"^\d{4,8}$")


class JoinFamily(Strict):
    code: str = Field(pattern=r"^[0-9]{8}$")

    @field_validator("code", mode="before")
    @classmethod
    def _code(cls, v):
        return ascii_digits(v) if isinstance(v, str) else v


# -------------------------------------------------------------- children ----
class ChildIn(Strict):
    name: str = Field(min_length=1, max_length=60)
    birth_year: int | None = Field(default=None, ge=1990, le=2100)
    avatar: str = Field(default="star", max_length=24)


class ChildPatch(Strict):
    name: str | None = Field(default=None, min_length=1, max_length=60)
    birth_year: int | None = Field(default=None, ge=1990, le=2100)
    avatar: str | None = Field(default=None, max_length=24)


class LockBody(Strict):
    minutes: int = Field(ge=0, le=24 * 60)  # 0 = unlock
    full: bool = False  # cover the whole phone, not only apps
    device_id: str | None = Field(default=None, max_length=36)  # only this phone or computer; none = all


class BonusBody(Strict):
    minutes: int = Field(ge=1, le=600)


# ---------------------------------------------------------------- device ----
def ascii_digits(v: str) -> str:
    """Arabic-Indic / Persian keyboards type ٠١٢ or ۰۱۲; codes are stored with 0-9."""
    return "".join(str(int(c)) if c.isdigit() else c for c in v.strip())


class PairBody(Strict):
    code: str = Field(pattern=r"^[0-9]{8}$")
    name: str = Field(min_length=1, max_length=80)
    model: str = Field(default="", max_length=80)
    os_version: str = Field(default="", max_length=40)
    app_version: str = Field(default="", max_length=40)
    timezone: str = Field(default="UTC", max_length=64)

    @field_validator("code", mode="before")
    @classmethod
    def _code(cls, v):
        return ascii_digits(v) if isinstance(v, str) else v


class AppInfo(Strict):
    package: str = Field(max_length=200)
    label: str = Field(max_length=120)
    category: str = Field(default="other", max_length=20)
    system: bool = False


class AppsBody(Strict):
    apps: list[AppInfo] = Field(max_length=1000)


class AppUsage(Strict):
    package: str = Field(max_length=200)
    label: str = Field(default="", max_length=120)
    minutes: int = Field(ge=0, le=1440)
    category: str = Field(default="other", max_length=20)


class UsageBody(Strict):
    day: str = Field(pattern=r"^\d{4}-\d{2}-\d{2}$")
    total_minutes: int = Field(ge=0, le=1440)
    apps: list[AppUsage] = Field(default_factory=list, max_length=500)
    blocked_attempts: int = Field(default=0, ge=0, le=100000)


class HealthBody(Strict):
    accessibility: bool
    usage_access: bool
    vpn: bool
    device_admin: bool
    notifications: bool = True
    battery_optimization_ignored: bool = False
    battery: int | None = Field(default=None, ge=0, le=100)
    charging: bool | None = None
    app_version: str = Field(default="", max_length=40)
    timezone: str = Field(default="UTC", max_length=64)
    location: bool | None = None  # location allowed all the time (None: an app without location)
    call_screening: bool | None = None  # the app may screen calls from unknown numbers
    accessibility_stalled: bool = False  # on in Settings but stopped by the phone: switch it off and on
    last_error: str | None = Field(default=None, max_length=600)  # the app's last crash, for support
    device_owner: bool = False  # maximum protection: Android itself keeps the app on and its permissions locked
    self_repair: bool = False  # auto-repair: the app may switch its own protection back on


class DeviceEventBody(Strict):
    kind: Literal["limit_reached", "blocked_app", "tamper_attempt", "protection_off", "pin_unlock", "sos",
                  "zone_enter", "zone_leave", "power_off", "unknown_call", "risk_alert",
                  "zone_alarm", "off_route", "checkin_ok", "checkin_pickup", "checkin_late", "phone_found"]
    package: str | None = Field(default=None, max_length=200)
    detail: str = Field(default="", max_length=300)


class RequestIn(Strict):
    kind: Literal["extra_time", "unblock_app", "unlock_code"] = "extra_time"
    minutes: int = Field(default=15, ge=5, le=240)
    package: str | None = Field(default=None, max_length=200)
    reason: str = Field(default="", max_length=300)


class Decision(Strict):
    approve: bool
    minutes: int | None = Field(default=None, ge=1, le=600)


class TaskIn(Strict):
    title: str = Field(min_length=1, max_length=120)
    reward_minutes: int = Field(default=0, ge=0, le=240)
    reward_points: int = Field(default=0, ge=0, le=1000)
    due: int | None = None


class TaskSubmit(Strict):
    note: str = Field(default="", max_length=300)


class TaskDecision(Strict):
    approve: bool


# --------------------------------------------------------------- support ----
class TicketIn(Strict):
    subject: str = Field(min_length=3, max_length=120)
    category: Literal["technical", "billing", "account", "suggestion", "other"] = "technical"
    body: str = Field(min_length=1, max_length=4000)


class MessageIn(Strict):
    body: str = Field(min_length=1, max_length=4000)


class AdminReply(Strict):
    body: str = Field(min_length=1, max_length=4000)
    close: bool = False


# --------------------------------------------------------------- billing ----
PLANS = {
    "family_monthly": {"amount_cents": 499, "currency": "USD", "days": 30},
    "family_yearly": {"amount_cents": 3999, "currency": "USD", "days": 365},
}


class CheckoutIn(Strict):
    plan: Literal["family_monthly", "family_yearly"]


class TestPay(Strict):
    checkout_id: str = Field(min_length=1, max_length=36)
    card_number: str = Field(pattern=r"^\d{12,19}$")


class UnlockBody(Strict):
    code: str = Field(pattern=r"^[0-9]{6}$")

    @field_validator("code", mode="before")
    @classmethod
    def _code(cls, v):
        return ascii_digits(v) if isinstance(v, str) else v


# ------------------------------------------------------------------ chat ----
# End-to-end encrypted: the server stores ciphertext and wrapped keys it cannot open.
B64 = r"^[A-Za-z0-9+/=_-]*$"
CONV = r"^(family|child:[0-9a-f-]{36})$"


def wrapped_keys(v: dict[str, str]) -> dict[str, str]:
    for k, w in v.items():
        if len(k) > 36 or not 20 <= len(w) <= 200 or not re.match(B64, w):
            raise ValueError("bad wrapped key")
    return v


class ChatKeyIn(Strict):
    public_key: str = Field(min_length=40, max_length=400, pattern=B64)


class ChatHeader(Strict):
    v: Literal[1] = 1
    eph: str = Field(min_length=40, max_length=400, pattern=B64)  # sender's one-time public key
    iv: str = Field(min_length=12, max_length=32, pattern=B64)


class ChatSend(Strict):
    conv: str = Field(pattern=CONV)
    header: ChatHeader
    body: str = Field(min_length=16, max_length=256 * 1024, pattern=B64)
    keys: dict[str, str] = Field(min_length=1, max_length=100)
    files: list[str] = Field(default_factory=list, max_length=10)

    @field_validator("keys")
    @classmethod
    def _keys(cls, v: dict[str, str]) -> dict[str, str]:
        return wrapped_keys(v)


class ChatScheduleIn(Strict):
    send_at: int = Field(gt=0)  # epoch seconds
    message: ChatSend


class ChatReadIn(Strict):
    conv: str = Field(pattern=CONV)
    seq: int = Field(ge=0)


class LocationIn(Strict):
    header: ChatHeader
    body: str = Field(min_length=16, max_length=8 * 1024, pattern=B64)
    keys: dict[str, str] = Field(min_length=1, max_length=100)
    reason: Literal["auto", "request", "sos", "zone", "manual", "battery", "checkin"] = "auto"

    @field_validator("keys")
    @classmethod
    def _keys(cls, v: dict[str, str]) -> dict[str, str]:
        return wrapped_keys(v)


class ZonesIn(Strict):
    child_id: str = Field(min_length=36, max_length=36)
    header: ChatHeader
    body: str = Field(min_length=16, max_length=64 * 1024, pattern=B64)
    keys: dict[str, str] = Field(min_length=1, max_length=100)

    @field_validator("keys")
    @classmethod
    def _keys(cls, v: dict[str, str]) -> dict[str, str]:
        return wrapped_keys(v)


class LocateIn(Strict):
    child_id: str = Field(min_length=36, max_length=36)


class AppDecision(Strict):
    package: str = Field(max_length=200)
    allow: bool

    @field_validator("package")
    @classmethod
    def _pkg(cls, v: str) -> str:
        if not PACKAGE.match(v):
            raise ValueError("invalid package name")
        return v


class FindIn(Strict):
    device_id: str | None = Field(default=None, max_length=64)


def today_limit(policy: dict, iso_day: int) -> int | None:
    """The base daily limit (without extra time) for an ISO weekday, as the devices apply it."""
    days = policy.get("day_limits")
    if isinstance(days, list) and len(days) == 7:
        return days[iso_day - 1]
    weekend = policy.get("weekend_limit_minutes")
    if weekend is not None and iso_day in policy.get("weekend_days", [5, 6]):
        return weekend
    return policy.get("daily_limit_minutes")

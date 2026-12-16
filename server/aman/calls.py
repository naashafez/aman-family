"""Voice and video calls between parents and a child's phone.

Media flows peer to peer over WebRTC; this module only relays the call set-up (signalling) over one
WebSocket per signed-in app, and hands out short-lived TURN credentials for networks where a direct
connection is impossible. Call state lives in memory, so the API runs as a single process.

Protocol (JSON objects with a "t" field):
  client -> server   auth{token} | call{to, video, mode} | accept{call} | decline{call} | hangup{call}
                     signal{call, data} | ping
  server -> client   ready{me} | calling{call, ice} | ring{call, from, video, mode, ice} | accepted{call}
                     signal{call, data} | ended{call, reason} | error{code} | pong
"""
from __future__ import annotations

import asyncio
import base64
import hashlib
import hmac
import json
import os
import secrets
import time
from dataclasses import dataclass, field
from typing import Callable

from fastapi import WebSocket, WebSocketDisconnect
from starlette.concurrency import run_in_threadpool

RING_SECONDS = 45
AUTH_SECONDS = 10
MAX_MESSAGE = 64 * 1024


def ice_servers(user: str) -> list[dict]:
    """STUN for direct connections plus our TURN relay (time-limited REST credentials, RFC 8489 style)."""
    servers: list[dict] = [{"urls": ["stun:stun.l.google.com:19302"]}]
    secret = os.environ.get("AMAN_TURN_SECRET", "")
    host = os.environ.get("AMAN_TURN_HOST", "")
    if secret and host:
        username = f"{int(time.time()) + 6 * 3600}:{user}"
        cred = base64.b64encode(hmac.new(secret.encode(), username.encode(), hashlib.sha1).digest()).decode()
        servers.insert(0, {"urls": [f"stun:{host}:3478"]})
        servers.append({"urls": [f"turn:{host}:3478?transport=udp", f"turn:{host}:3478?transport=tcp"],
                        "username": username, "credential": cred})
    return servers


@dataclass(eq=False)
class Peer:
    ws: WebSocket
    key: str  # "acct:<account id>" or "dev:<device id>"
    family_id: str
    name: str
    kind: str  # "parent" | "child"
    child_id: str | None = None

    async def send(self, msg: dict) -> None:
        try:
            # a phone that vanished without closing must not hold up messages to everyone else
            await asyncio.wait_for(self.ws.send_json(msg), SEND_SECONDS)
        except Exception:  # noqa: BLE001 - a dead socket is cleaned up by its own reader
            pass


MODES = ("call", "listen", "watch")
SEND_SECONDS = 5


@dataclass(eq=False)
class Call:
    id: str
    family_id: str
    child_id: str
    caller: Peer
    targets: set[str]
    video: bool
    callee: Peer | None = None
    # "call" (both talk), "listen" (hear around the child) or "watch" (see the child's camera). The last two are
    # only asked by a parent and only start when the child taps "allow" on their own phone.
    mode: str = "call"
    created: float = field(default_factory=time.time)
    answered: float | None = None
    timer: asyncio.Task | None = None
    rang: bool = False  # a phone of the callee said it is ringing; the caller was told


class CallHub:
    """identify(token) -> dict | None, targets(identity, to) -> (child_id, keys, push tokens) | None,
    push(tokens, data) and on_end(call, status, seconds) are supplied by the app (sync, DB-backed)."""

    def __init__(self, identify: Callable, targets: Callable, push: Callable, on_end: Callable):
        self.identify, self.targets, self.push, self.on_end = identify, targets, push, on_end
        self.peers: dict[str, set[Peer]] = {}
        self.calls: dict[str, Call] = {}

    # ---------------------------------------------------------------- helpers
    def online(self, key: str) -> set[Peer]:
        return self.peers.get(key, set())

    async def notify(self, keys: list[str], msg: dict) -> None:
        """Tell every online app of these members about something new (e.g. a chat message)."""
        for key in set(keys):
            for p in list(self.online(key)):
                await p.send(msg)

    def busy(self, keys: set[str]) -> bool:
        for c in self.calls.values():
            if c.caller.key in keys or (c.callee and c.callee.key in keys) or (not c.answered and c.targets & keys):
                return True
        return False

    def call_of(self, peer: Peer, cid: str) -> Call | None:
        c = self.calls.get(str(cid))
        return c if c and c.family_id == peer.family_id else None

    async def end(self, call: Call, reason: str, by: Peer | None = None) -> None:
        if self.calls.pop(call.id, None) is None:
            return
        if call.timer and call.timer is not asyncio.current_task():
            call.timer.cancel()
        msg = {"t": "ended", "call": call.id, "reason": reason}
        if by is not call.caller:
            await call.caller.send(msg)
        if call.callee:
            if by is not call.callee:
                await call.callee.send(msg)
        else:
            for key in call.targets:
                for p in self.online(key):
                    if p is not by:
                        await p.send(msg)
        seconds = int(time.time() - call.answered) if call.answered else 0
        status = "answered" if call.answered else ("declined" if reason == "declined" else "missed")
        await run_in_threadpool(self.on_end, call, status, seconds)

    async def ring_later(self, call: Call) -> None:
        await asyncio.sleep(RING_SECONDS)
        if call.id in self.calls and not call.answered:
            await self.end(call, "no_answer")

    def ring_msg(self, call: Call, key: str) -> dict:
        return {"t": "ring", "call": call.id, "video": call.video, "mode": call.mode, "ice": ice_servers(key),
                "from": {"name": call.caller.name, "kind": call.caller.kind}}

    # ------------------------------------------------------------- the socket
    async def serve(self, ws: WebSocket) -> None:
        await ws.accept()
        try:
            first = await asyncio.wait_for(ws.receive_json(), AUTH_SECONDS)
        except Exception:  # noqa: BLE001 - timeout, bad JSON or disconnect
            await ws.close(code=4401)
            return
        ident = None
        if isinstance(first, dict) and first.get("t") == "auth" and isinstance(first.get("token"), str):
            ident = await run_in_threadpool(self.identify, first["token"][:200])
        if not ident:
            await ws.send_json({"t": "error", "code": "unauthorized"})
            await ws.close(code=4401)
            return
        peer = Peer(ws, ident["key"], ident["family_id"], ident["name"], ident["kind"], ident.get("child_id"))
        self.peers.setdefault(peer.key, set()).add(peer)
        await peer.send({"t": "ready", "me": {"kind": peer.kind, "name": peer.name}})
        # A phone woken by a push notification connects after the ring went out: ring it now.
        for c in list(self.calls.values()):
            if not c.answered and peer.key in c.targets:
                await peer.send(self.ring_msg(c, peer.key))
        try:
            while True:
                raw = await ws.receive_text()
                if len(raw) > MAX_MESSAGE:
                    continue
                try:
                    msg = json.loads(raw)
                except ValueError:
                    continue
                if isinstance(msg, dict):
                    await self.handle(peer, msg)
        except WebSocketDisconnect:
            pass
        except Exception:  # noqa: BLE001 - never let one socket take the hub down
            pass
        finally:
            self.peers.get(peer.key, set()).discard(peer)
            if not self.peers.get(peer.key):
                self.peers.pop(peer.key, None)
            for c in list(self.calls.values()):
                if c.caller is peer or c.callee is peer:
                    await self.end(c, "disconnected", by=peer)

    async def handle(self, peer: Peer, msg: dict) -> None:
        t = msg.get("t")
        if t == "ping":
            await peer.send({"t": "pong"})
        elif t == "call":
            await self.start(peer, msg)
        elif t == "accept":
            c = self.call_of(peer, msg.get("call"))
            if not c or peer.key not in c.targets:
                return
            if c.answered:
                await peer.send({"t": "ended", "call": c.id, "reason": "answered_elsewhere"})
                return
            c.callee, c.answered = peer, time.time()
            if c.timer:
                c.timer.cancel()
            for key in c.targets:  # the other phones of the same child stop ringing
                for p in self.online(key):
                    if p is not peer:
                        await p.send({"t": "ended", "call": c.id, "reason": "answered_elsewhere"})
            await c.caller.send({"t": "accepted", "call": c.id})
        elif t == "ringing":
            # The callee's phone shows the call and rings: let the caller see "Ringing…" rather than "Calling…".
            c = self.call_of(peer, msg.get("call"))
            if c and not c.answered and not c.rang and peer.key in c.targets:
                c.rang = True
                await c.caller.send({"t": "ringing", "call": c.id})
        elif t == "decline":
            c = self.call_of(peer, msg.get("call"))
            if c and not c.answered and peer.key in c.targets:
                await self.end(c, "declined", by=peer)
        elif t == "hangup":
            c = self.call_of(peer, msg.get("call"))
            if c and (peer is c.caller or peer is c.callee):
                await self.end(c, "hangup", by=peer)
        elif t == "signal":
            c = self.call_of(peer, msg.get("call"))
            if not c or not c.callee or not isinstance(msg.get("data"), dict):
                return
            other = c.callee if peer is c.caller else c.caller if peer is c.callee else None
            if other:
                await other.send({"t": "signal", "call": c.id, "data": msg["data"]})

    async def start(self, peer: Peer, msg: dict) -> None:
        if any(c.caller is peer or c.callee is peer for c in self.calls.values()):
            await peer.send({"t": "error", "code": "already_in_call"})
            return
        mode = str(msg.get("mode") or "call")
        if mode not in MODES or (mode != "call" and peer.kind != "parent"):
            await peer.send({"t": "error", "code": "invalid_mode"})
            return
        found = await run_in_threadpool(self.targets, peer, str(msg.get("to", ""))[:64])
        if not found:
            await peer.send({"t": "error", "code": "not_found"})
            return
        child_id, keys, tokens = found
        keys = set(keys)
        if not keys:
            await peer.send({"t": "error", "code": "no_device"})
            return
        if self.busy(keys):
            await peer.send({"t": "error", "code": "busy"})
            return
        video = mode == "watch" or (mode == "call" and bool(msg.get("video")))
        call = Call(secrets.token_hex(8), peer.family_id, child_id, peer, keys, video, mode=mode)
        self.calls[call.id] = call
        call.timer = asyncio.create_task(self.ring_later(call))
        # reach: how many of the callee's phones are connected right now (0 = offline; a push may still wake one)
        reach = sum(len(self.online(k)) for k in keys)
        await peer.send({"t": "calling", "call": call.id, "ice": ice_servers(peer.key), "reach": reach})
        for key in keys:
            for p in self.online(key):
                await p.send(self.ring_msg(call, key))
        if tokens:
            await run_in_threadpool(self.push, list(tokens), {
                "type": "call", "call_id": call.id, "from": peer.name, "video": "1" if call.video else "0", "mode": call.mode})

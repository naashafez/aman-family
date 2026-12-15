"""Deployment check for calls: the call WebSocket answers through Caddy (wss) and the TURN relay
answers a STUN binding request. Usage: python3 check_calls_stack.py <host>"""
import asyncio
import json
import os
import socket
import ssl
import struct
import sys

import websockets

host = sys.argv[1]


async def ws_check() -> None:
    ctx = ssl.create_default_context()
    ctx.check_hostname, ctx.verify_mode = False, ssl.CERT_NONE  # the CI stack uses Caddy's local CA
    async with websockets.connect(f"wss://{host}/v1/calls/ws", ssl=ctx) as ws:
        await ws.send(json.dumps({"t": "auth", "token": "a_not-a-real-token"}))
        reply = json.loads(await asyncio.wait_for(ws.recv(), 10))
        assert reply == {"t": "error", "code": "unauthorized"}, reply
    print("calls websocket through Caddy: ok")


def stun_check() -> None:
    txid = os.urandom(12)
    req = struct.pack("!HHI", 0x0001, 0, 0x2112A442) + txid  # Binding Request, RFC 5389
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    s.settimeout(3)
    for _ in range(10):
        try:
            s.sendto(req, (socket.gethostbyname(host), 3478))
            data, _ = s.recvfrom(2048)
            mtype, _, cookie = struct.unpack("!HHI", data[:8])
            assert mtype == 0x0101 and cookie == 0x2112A442 and data[8:20] == txid
            print("TURN relay answers STUN on udp/3478: ok")
            return
        except (socket.timeout, OSError):
            continue
    raise SystemExit("TURN relay did not answer on udp/3478")


asyncio.run(ws_check())
stun_check()

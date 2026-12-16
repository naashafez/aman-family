"""Plays the parent's side of a call for the emulator test, over the real call WebSocket.

  python3 call_peer.py <ws-url> <parent-token> call <child-id>   ring the child, wait for "accepted", hang up
  python3 call_peer.py <ws-url> <parent-token> decline            wait for the child's call, decline it
  python3 call_peer.py <ws-url> <parent-token> listen <child-id>  ask to hear around the child, wait for "allow", stop
Prints RINGING / ACCEPTED / RING / DONE so the shell script can follow along."""
import asyncio
import json
import sys

import websockets


async def main(url: str, token: str, mode: str, target: str = "") -> None:
    async with websockets.connect(url) as ws:
        await ws.send(json.dumps({"t": "auth", "token": token}))
        assert json.loads(await ws.recv())["t"] == "ready"

        async def wait(kind: str, timeout: float = 90) -> dict:
            while True:
                m = json.loads(await asyncio.wait_for(ws.recv(), timeout))
                if m.get("t") == kind:
                    return m
                if m.get("t") in ("error", "ended"):
                    raise SystemExit(f"unexpected: {m}")

        if mode in ("call", "listen"):
            await ws.send(json.dumps({"t": "call", "to": target, "video": False, "mode": mode}))
            call = (await wait("calling"))["call"]
            print("RINGING", flush=True)
            await wait("ringing")  # the phone itself says it rings (the caller shows "Ringing…")
            print("PHONE RINGS", flush=True)
            await wait("accepted")
            print("ACCEPTED", flush=True)
            await asyncio.sleep(4)
            await ws.send(json.dumps({"t": "hangup", "call": call}))
        else:
            ring = await wait("ring")
            await ws.send(json.dumps({"t": "ringing", "call": ring["call"]}))
            print("RING", ring["from"]["kind"], flush=True)
            await asyncio.sleep(2)
            await ws.send(json.dumps({"t": "decline", "call": ring["call"]}))
        await asyncio.sleep(1)
        print("DONE", flush=True)


asyncio.run(main(*sys.argv[1:]))

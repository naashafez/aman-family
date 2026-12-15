"""Test helper: an encrypted-chat participant driven from the command line (uses chat_crypto.py).

  python3 chat_peer.py <api> <token> <key.pem> send <conv> <text> [file]
  python3 chat_peer.py <api> <token> <key.pem> wait <conv> <text> [seconds]
      waits for a message whose text contains <text>, decrypts it and its attachments, prints JSON
  python3 chat_peer.py <api> <device token> <key.pem> location <child id> <lat,lon> [reason]
      sends an encrypted position, as a child's phone does
  python3 chat_peer.py <api> <token> <key.pem> zones <child id> -
      prints the child's safe places, decrypted
  python3 chat_peer.py <api> <token> <key.pem> where <child id> -
      prints the child's last positions, decrypted
The key file is created on first use and the public key published for this token.
"""
from __future__ import annotations

import json
import os
import sys
import time
import urllib.parse
import urllib.request

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import chat_crypto as cc  # noqa: E402
from cryptography.hazmat.primitives import serialization  # noqa: E402


def call(base, token, method, path, body=None, raw=None):
    data = raw if raw is not None else (json.dumps(body).encode() if body is not None else None)
    req = urllib.request.Request(base.rstrip("/") + path, data=data, method=method)
    req.add_header("Authorization", "Bearer " + token)
    if body is not None:
        req.add_header("Content-Type", "application/json")
    if raw is not None:
        req.add_header("Content-Type", "application/octet-stream")
    with urllib.request.urlopen(req, timeout=30) as r:
        out = r.read()
        return out if raw is None and method == "GET" and path.startswith("/v1/chat/files/") else (json.loads(out) if out else None)


def identity(base, token, path):
    if os.path.exists(path):
        key = serialization.load_pem_private_key(open(path, "rb").read(), None)
    else:
        key = cc.new_key()
        open(path, "wb").write(key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8,
                                                 serialization.NoEncryption()))
    kid = call(base, token, "PUT", "/v1/chat/key", {"public_key": cc.public_b64(key)})["key_id"]
    return key, kid


def main():
    base, token, keyfile, cmd, conv, text = sys.argv[1:7]
    key, kid = identity(base, token, keyfile)
    q = urllib.parse.quote(conv)
    if cmd == "location":
        lat, lon = (float(x) for x in text.split(","))
        rec = call(base, token, "GET", f"/v1/chat/recipients?conv=child:{conv}")["keys"]
        m = cc.encrypt("loc:" + conv, {"lat": lat, "lon": lon, "acc": 15, "t": int(time.time() * 1000), "bat": 80}, rec)
        r = call(base, token, "POST", "/v1/device/location", {"header": m["header"], "body": m["body"], "keys": m["keys"],
                                                             "reason": sys.argv[7] if len(sys.argv) > 7 else "auto"})
        print(json.dumps({"sent": r["id"], "recipients": len(m["keys"])}))
        return
    if cmd == "zones":
        z = call(base, token, "GET", f"/v1/location/zones?child_id={conv}")["zones"]
        print(json.dumps(cc.decrypt({**z, "conv": "zones:" + conv}, key, kid) if z and z.get("key") else None, ensure_ascii=False))
        return
    if cmd == "where":
        pts = call(base, token, "GET", f"/v1/location/history?child_id={conv}&limit=20")["points"]
        print(json.dumps([{**cc.decrypt({**p, "conv": "loc:" + conv}, key, kid), "reason": p["reason"]}
                          for p in pts if p.get("key")]))
        return
    if cmd == "send":
        files = []
        if len(sys.argv) > 7:
            p = sys.argv[7]
            data = open(p, "rb").read()
            stored, fkey = cc.encrypt_file(data)
            up = call(base, token, "POST", f"/v1/chat/files?conv={q}", raw=stored)
            mime = "image/png" if p.endswith(".png") else "image/jpeg" if p.endswith(".jpg") else "application/octet-stream"
            files.append({"id": up["id"], "key": fkey, "name": os.path.basename(p), "mime": mime, "size": len(data)})
        rec = call(base, token, "GET", f"/v1/chat/recipients?conv={q}")["keys"]
        body = cc.encrypt(conv, {"text": text, "files": files}, rec)
        body["files"] = [f["id"] for f in files]
        m = call(base, token, "POST", "/v1/chat/messages", body)
        print(json.dumps({"sent": m["id"], "recipients": len(rec)}))
        return
    deadline = time.time() + (float(sys.argv[7]) if len(sys.argv) > 7 else 60)
    while time.time() < deadline:
        for m in call(base, token, "GET", f"/v1/chat/messages?conv={q}&limit=100")["messages"]:
            if not m.get("key"):
                continue
            p = cc.decrypt(m, key, kid)
            if text in p.get("text", ""):
                files = []
                for f in p.get("files", []):
                    plain = cc.decrypt_file(call(base, token, "GET", f"/v1/chat/files/{f['id']}"), f["key"])
                    files.append({"name": f["name"], "mime": f["mime"], "size": len(plain), "ok": len(plain) == f["size"]})
                print(json.dumps({"text": p["text"], "from": m["sender_name"], "files": files}, ensure_ascii=False))
                return
        time.sleep(1)
    print("TIMEOUT")
    sys.exit(1)


if __name__ == "__main__":
    main()

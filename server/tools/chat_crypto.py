"""Reference implementation of AMAN FAMILY's end-to-end encrypted chat (scheme v1).

The Android app (chat/ChatCrypto.kt) and the web dashboard (web/chat.js) implement exactly this; the
tests use it to check that the server never needs, and never gets, anything it could read.

Keys       every signed-in app has a P-256 key pair; the public key is published as base64 SubjectPublicKeyInfo.
Message    a random 32-byte key K encrypts the JSON payload with AES-256-GCM (12-byte IV), with
           "aman-chat-v1|<conversation>" as associated data so a message cannot be moved to another chat.
Wrapping   a one-time P-256 key pair (eph) is made per message. For each recipient key R:
           wk = HKDF-SHA256(ECDH(eph, R), salt = 32 zero bytes, info = "aman-chat-v1 wrap|<key id>", 32 bytes)
           wrapped = iv(12) || AES-256-GCM(wk, iv, K)
Files      each attachment has its own random key F: stored = iv(12) || AES-256-GCM(F, iv, bytes).
           F, the file id and its name/type travel inside the encrypted payload.
Payload    {"text": str, "files": [{"id", "key", "name", "mime", "size", "thumb"?}]}
All binary values are standard base64 with padding.
"""
from __future__ import annotations

import base64
import json
import os

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives.kdf.hkdf import HKDF

V = "aman-chat-v1"


def b64(b: bytes) -> str:
    return base64.b64encode(b).decode()


def unb64(s: str) -> bytes:
    return base64.b64decode(s)


def new_key() -> ec.EllipticCurvePrivateKey:
    return ec.generate_private_key(ec.SECP256R1())


def public_b64(k: ec.EllipticCurvePrivateKey) -> str:
    return b64(k.public_key().public_bytes(serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo))


def _load_public(s: str) -> ec.EllipticCurvePublicKey:
    return serialization.load_der_public_key(unb64(s))  # type: ignore[return-value]


def _wrap_key(priv: ec.EllipticCurvePrivateKey, pub_b64: str, key_id: str) -> bytes:
    shared = priv.exchange(ec.ECDH(), _load_public(pub_b64))
    return HKDF(hashes.SHA256(), 32, b"\0" * 32, f"{V} wrap|{key_id}".encode()).derive(shared)


def encrypt(conv: str, payload: dict, recipients: list[dict]) -> dict:
    """recipients: [{"key_id", "public_key"}] (from /v1/chat/recipients). Returns the body for POST /v1/chat/messages."""
    k = os.urandom(32)
    iv = os.urandom(12)
    body = AESGCM(k).encrypt(iv, json.dumps(payload).encode(), f"{V}|{conv}".encode())
    eph = new_key()
    keys = {}
    for r in recipients:
        wiv = os.urandom(12)
        keys[r["key_id"]] = b64(wiv + AESGCM(_wrap_key(eph, r["public_key"], r["key_id"])).encrypt(wiv, k, None))
    return {"conv": conv, "header": {"v": 1, "eph": public_b64(eph), "iv": b64(iv)}, "body": b64(body), "keys": keys}


def decrypt(msg: dict, my_key: ec.EllipticCurvePrivateKey, my_key_id: str) -> dict:
    """msg as returned by GET /v1/chat/messages for this app."""
    wrapped = unb64(msg["key"])
    wk = _wrap_key(my_key, msg["header"]["eph"], my_key_id)
    k = AESGCM(wk).decrypt(wrapped[:12], wrapped[12:], None)
    plain = AESGCM(k).decrypt(unb64(msg["header"]["iv"]), unb64(msg["body"]), f"{V}|{msg['conv']}".encode())
    return json.loads(plain)


def encrypt_file(data: bytes) -> tuple[bytes, str]:
    """Returns (bytes to upload, base64 key to put in the payload)."""
    f = os.urandom(32)
    iv = os.urandom(12)
    return iv + AESGCM(f).encrypt(iv, data, None), b64(f)


def decrypt_file(stored: bytes, key_b64: str) -> bytes:
    return AESGCM(unb64(key_b64)).decrypt(stored[:12], stored[12:], None)

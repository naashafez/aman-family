"""Optional Firebase Cloud Messaging (HTTP v1) sender.

Enabled only when AMAN_FCM_SERVICE_ACCOUNT points to a Firebase service-account
JSON file. Without it, notifications stay in the in-app feed and the apps pick
them up by polling, so the system works fully without Firebase.
"""
from __future__ import annotations

import base64
import json
import logging
import os
import threading
import time
import urllib.parse
import urllib.request

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import padding

log = logging.getLogger("aman.push")
_SCOPE = "https://www.googleapis.com/auth/firebase.messaging"


def _b64(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode()


class FcmSender:
    def __init__(self, service_account_path: str):
        with open(service_account_path, encoding="utf-8") as f:
            self.sa = json.load(f)
        self.key = serialization.load_pem_private_key(self.sa["private_key"].encode(), password=None)
        self._token: str | None = None
        self._token_exp = 0.0
        self._lock = threading.Lock()

    def _access_token(self) -> str:
        with self._lock:
            if self._token and time.time() < self._token_exp - 60:
                return self._token
            iat = int(time.time())
            header = _b64(json.dumps({"alg": "RS256", "typ": "JWT"}).encode())
            claims = _b64(json.dumps({
                "iss": self.sa["client_email"], "scope": _SCOPE, "aud": self.sa["token_uri"],
                "iat": iat, "exp": iat + 3600}).encode())
            signing_input = f"{header}.{claims}".encode()
            sig = _b64(self.key.sign(signing_input, padding.PKCS1v15(), hashes.SHA256()))
            body = urllib.parse.urlencode({
                "grant_type": "urn:ietf:params:oauth:grant-type:jwt-bearer",
                "assertion": f"{header}.{claims}.{sig}"}).encode()
            with urllib.request.urlopen(urllib.request.Request(self.sa["token_uri"], data=body), timeout=10) as r:
                data = json.load(r)
            self._token = data["access_token"]
            self._token_exp = time.time() + int(data.get("expires_in", 3600))
            return self._token

    def send(self, token: str, data: dict[str, str]) -> None:
        """Data-only, high priority: the app wakes up and builds a localized notification itself
        (parent) or syncs its rules at once (child)."""
        url = f"https://fcm.googleapis.com/v1/projects/{self.sa['project_id']}/messages:send"
        msg = {"message": {"token": token, "data": data, "android": {"priority": "high", "ttl": "3600s"}}}
        req = urllib.request.Request(url, data=json.dumps(msg).encode(), method="POST", headers={
            "Authorization": f"Bearer {self._access_token()}", "Content-Type": "application/json"})
        with urllib.request.urlopen(req, timeout=10):
            pass


_sender: FcmSender | None = None
_init_done = False


def sender() -> FcmSender | None:
    global _sender, _init_done
    if not _init_done:
        _init_done = True
        path = os.environ.get("AMAN_FCM_SERVICE_ACCOUNT")
        if path:
            try:
                _sender = FcmSender(path)
            except Exception:  # pragma: no cover - configuration error
                log.exception("FCM disabled: cannot load service account")
    return _sender


def push_async(tokens: list[str], data: dict[str, str]) -> None:
    s = sender()
    if not s or not tokens:
        return

    def run():
        for t in tokens:
            try:
                s.send(t, data)
            except Exception as e:  # pragma: no cover - network
                log.warning("push failed: %s", e)

    threading.Thread(target=run, daemon=True).start()

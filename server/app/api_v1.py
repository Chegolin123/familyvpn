from __future__ import annotations

import threading
import time

from fastapi import APIRouter, Depends, HTTPException, Request, Response
from fastapi.responses import JSONResponse
from pydantic import BaseModel

from . import db, peers, security
from .deps import get_conn

router = APIRouter(prefix="/api/v1")

_RATE_WINDOW = 300.0
_RATE_LIMIT = 30
_attempts: dict[str, list[float]] = {}
_attempts_lock = threading.Lock()


def _rate_limited(ip: str) -> bool:
    now = time.monotonic()
    with _attempts_lock:
        stamps = [t for t in _attempts.get(ip, []) if now - t < _RATE_WINDOW]
        if len(stamps) >= _RATE_LIMIT:
            _attempts[ip] = stamps
            return True
        stamps.append(now)
        _attempts[ip] = stamps
        if len(_attempts) > 1000:
            for key in list(_attempts)[:200]:
                _attempts.pop(key, None)
    return False


class EnrollIn(BaseModel):
    code: str
    name: str = "Устройство"
    pubkey: str


def build_profile(conn, device) -> dict:
    settings = db.get_settings(conn)
    return {
        "rev": settings["rev"],
        "device": {
            "id": device["id"],
            "name": device["name"],
            "address": f"{device['ip']}/32",
            "pubkey": device["pubkey"],
            "psk": device["psk"],
        },
        "network": db.settings_network(settings),
    }


def _bearer(request: Request) -> str:
    header = request.headers.get("authorization", "")
    if header.lower().startswith("bearer "):
        return header[7:].strip()
    return ""


@router.get("/health")
def health():
    return {"ok": True}


@router.post("/enroll")
def enroll(payload: EnrollIn, request: Request, conn=Depends(get_conn)):
    cfg = request.app.state.config
    client_ip = request.client.host if request.client else "unknown"
    if _rate_limited(client_ip):
        raise HTTPException(status_code=429, detail="too_many_requests")

    code = security.normalize_code(payload.code)
    if not code:
        raise HTTPException(status_code=422, detail="invalid_code")
    name = (payload.name or "").strip()[:64] or "Устройство"
    try:
        pubkey = security.validate_pubkey(payload.pubkey)
    except ValueError:
        raise HTTPException(status_code=422, detail="bad_pubkey")

    invite = conn.execute("SELECT * FROM invites WHERE code = ?", (code,)).fetchone()
    if invite is None or invite["revoked_at"]:
        raise HTTPException(status_code=403, detail="invalid_code")
    if invite["used_count"] >= invite["max_uses"]:
        raise HTTPException(status_code=410, detail="invite_exhausted")

    existing = conn.execute(
        "SELECT id, revoked_at FROM devices WHERE pubkey = ?", (pubkey,)
    ).fetchone()
    if existing is not None and existing["revoked_at"] is None:
        raise HTTPException(status_code=409, detail="pubkey_in_use")

    settings = db.get_settings(conn)
    try:
        ip = db.allocate_ip(
            conn, settings["subnet"], exclude_id=existing["id"] if existing is not None else None
        )
    except (ValueError, RuntimeError):
        raise HTTPException(status_code=507, detail="no_free_addresses")

    token = security.generate_token()
    psk = security.generate_psk()
    now = db.utcnow()
    with conn:
        if existing is not None:
            conn.execute("DELETE FROM devices WHERE id = ?", (existing["id"],))
        cur = conn.execute(
            "INSERT INTO devices (name, invite_id, pubkey, psk, ip, token_hash, created_at) "
            "VALUES (?, ?, ?, ?, ?, ?, ?)",
            (name, invite["id"], pubkey, psk, ip, security.hash_token(token), now),
        )
        conn.execute("UPDATE invites SET used_count = used_count + 1 WHERE id = ?", (invite["id"],))
        db.add_event(conn, "enroll", f"{name} ({ip})")
        device_id = cur.lastrowid
        peers.write_peers(conn, cfg.shared_dir)

    device = db.get_device(conn, device_id)
    return {"token": token, "device_id": device_id, "profile": build_profile(conn, device)}


@router.get("/profile")
def profile(request: Request, conn=Depends(get_conn)):
    token = _bearer(request)
    if not token:
        raise HTTPException(status_code=401, detail="unauthorized")
    device = conn.execute(
        "SELECT * FROM devices WHERE token_hash = ?", (security.hash_token(token),)
    ).fetchone()
    if device is None:
        raise HTTPException(status_code=401, detail="unauthorized")
    if device["revoked_at"]:
        raise HTTPException(status_code=401, detail="revoked")

    payload = build_profile(conn, device)
    etag = f'"rev-{payload["rev"]}"'
    inm = request.headers.get("if-none-match", "").strip()
    if inm in (etag, f"W/{etag}"):
        return Response(status_code=304, headers={"ETag": etag})

    with conn:
        conn.execute(
            "UPDATE devices SET last_seen_at = ? WHERE id = ?", (db.utcnow(), device["id"])
        )
    return JSONResponse(payload, headers={"ETag": etag})

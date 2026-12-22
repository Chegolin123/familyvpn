from __future__ import annotations

import sys
import threading
import time
from datetime import datetime, timedelta, timezone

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
def health(request: Request):
    """Живой ли процесс и читается ли БД (SELECT принуждает открыть заголовок файла)."""
    try:
        conn = db.connect(request.app.state.config.db_path)
        try:
            conn.execute("SELECT 1")
            conn.execute("SELECT COUNT(*) FROM sqlite_master")
        finally:
            conn.close()
    except Exception:
        return JSONResponse(status_code=503, content={"ok": False, "db": False})
    return {"ok": True, "db": True}


@router.post("/enroll")
def enroll(payload: EnrollIn, request: Request, conn=Depends(get_conn)):
    cfg = request.app.state.config
    client_ip = request.client.host if request.client else "unknown"
    if _rate_limited(client_ip):
        raise HTTPException(status_code=429, detail="too_many_requests")

    code = security.normalize_code(payload.code)
    if not code:
        raise HTTPException(status_code=422, detail="invalid_code")
    if len(code) < 16:
        # Короткие legacy-коды (~8 символов) больше не принимаются: энтропии мало, перебор дешёв.
        raise HTTPException(status_code=404, detail="invalid_code")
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

    token = security.generate_token()
    psk = security.generate_psk()
    now = db.utcnow()
    # Атомарный захват инвайта: BEGIN IMMEDIATE сериализует писателей, условный
    # UPDATE не даст двум enroll пройти по одному одноразовому коду.
    conn.execute("BEGIN IMMEDIATE")
    try:
        cur = conn.execute(
            "UPDATE invites SET used_count = used_count + 1 "
            "WHERE id = ? AND revoked_at IS NULL AND used_count < max_uses",
            (invite["id"],),
        )
        if cur.rowcount != 1:
            conn.rollback()
            fresh = conn.execute(
                "SELECT * FROM invites WHERE id = ?", (invite["id"],)
            ).fetchone()
            if fresh is None or fresh["revoked_at"]:
                raise HTTPException(status_code=403, detail="invalid_code")
            raise HTTPException(status_code=410, detail="invite_exhausted")

        settings = db.get_settings(conn)
        try:
            ip = db.allocate_ip(
                conn,
                settings["subnet"],
                exclude_id=existing["id"] if existing is not None else None,
            )
        except (ValueError, RuntimeError):
            conn.rollback()
            raise HTTPException(status_code=507, detail="no_free_addresses")

        if existing is not None:
            db.delete_device(conn, existing["id"])
        cur = conn.execute(
            "INSERT INTO devices (name, invite_id, pubkey, psk, ip, token_hash, created_at) "
            "VALUES (?, ?, ?, ?, ?, ?, ?)",
            (name, invite["id"], pubkey, psk, ip, security.hash_token(token), now),
        )
        db.add_event(conn, "enroll", f"{name} ({ip})")
        device_id = cur.lastrowid
        conn.commit()
    except HTTPException:
        raise
    except Exception:
        conn.rollback()
        raise

    try:
        peers.write_peers(conn, cfg.shared_dir)
    except Exception as exc:  # устройство в БД есть; пир применится при следующей перезаписи peers.json
        print(f"enroll: write_peers failed: {exc}", file=sys.stderr)

    device = db.get_device(conn, device_id)
    return {"token": token, "device_id": device_id, "profile": build_profile(conn, device)}


def _touch_device(conn, device) -> None:
    """last_seen не чаще раза в минуту (сравнение по префиксу минуты, как в chat._touch)."""
    now = db.utcnow()
    if (device["last_seen_at"] or "")[:16] != now[:16]:
        with conn:
            conn.execute(
                "UPDATE devices SET last_seen_at = ? WHERE id = ?", (now, device["id"])
            )


@router.get("/profile")
def profile(request: Request, conn=Depends(get_conn)):
    token = _bearer(request)
    if not token:
        raise HTTPException(status_code=401, detail="unauthorized")
    device = db.find_device_by_token(conn, security.hash_token(token))
    if device is None:
        raise HTTPException(status_code=401, detail="unauthorized")
    if device["revoked_at"]:
        raise HTTPException(status_code=401, detail="revoked")

    payload = build_profile(conn, device)
    etag = f'"rev-{payload["rev"]}"'
    inm = request.headers.get("if-none-match", "").strip()
    if inm in (etag, f"W/{etag}"):
        _touch_device(conn, device)
        return Response(status_code=304, headers={"ETag": etag})

    _touch_device(conn, device)
    return JSONResponse(payload, headers={"ETag": etag})


@router.post("/auth/rotate-token")
def rotate_token(request: Request, conn=Depends(get_conn)):
    """Выдать новый токен устройства; старый остаётся валиден ещё 24 часа (grace),
    чтобы приложение успело переключиться без потери соединения."""
    token = _bearer(request)
    if not token:
        raise HTTPException(status_code=401, detail="unauthorized")
    device = db.find_device_by_token(conn, security.hash_token(token))
    if device is None:
        raise HTTPException(status_code=401, detail="unauthorized")
    if device["revoked_at"]:
        raise HTTPException(status_code=401, detail="revoked")
    new_token = security.generate_token()
    grace_until = (
        datetime.now(timezone.utc) + timedelta(hours=24)
    ).isoformat(timespec="seconds")
    with conn:
        conn.execute(
            "UPDATE devices SET prev_token_hash = token_hash, prev_token_until = ?, "
            "token_hash = ? WHERE id = ?",
            (grace_until, security.hash_token(new_token), device["id"]),
        )
        db.add_event(conn, "token_rotate", device["name"])
    return {"token": new_token}

from __future__ import annotations

import hmac
import ipaddress
import json
import secrets
import sqlite3
import threading
import time
import urllib.parse
from datetime import datetime
from pathlib import Path

from fastapi import APIRouter, Depends, HTTPException, Request
from fastapi.responses import HTMLResponse, RedirectResponse
from fastapi.templating import Jinja2Templates

from . import chat as _chat
from . import db, peers, security
from .deps import get_conn

BASE = Path(__file__).parent
templates = Jinja2Templates(directory=str(BASE / "templates"))


def _ts_human(epoch) -> str:
    try:
        value = int(epoch)
    except (TypeError, ValueError):
        return "—"
    if value <= 0:
        return "—"
    return datetime.fromtimestamp(value).strftime("%d.%m.%Y %H:%M")


def _bytes_human(value) -> str:
    try:
        n = float(value)
    except (TypeError, ValueError):
        return "—"
    for unit in ("Б", "КБ", "МБ", "ГБ", "ТБ"):
        if abs(n) < 1024 or unit == "ТБ":
            text = f"{n:.1f}"
            if text.endswith(".0"):
                text = text[:-2]
            return f"{text} {unit}"
        n /= 1024
    return "—"


templates.env.filters["ts"] = _ts_human
templates.env.filters["bytes"] = _bytes_human
templates.env.filters["code"] = security.format_code

router = APIRouter(prefix="/admin")

AWG_FIELDS = [
    ("Jc", "Jc", "4"),
    ("Jmin", "Jmin", "10"),
    ("Jmax", "Jmax", "50"),
    ("S1", "S1", ""),
    ("S2", "S2", ""),
    ("S3", "S3", ""),
    ("S4", "S4", ""),
    ("H1", "H1", ""),
    ("H2", "H2", ""),
    ("H3", "H3", ""),
    ("H4", "H4", ""),
    ("I1", "I1", "<r 2><b 0x...>"),
    ("I2", "I2", ""),
    ("I3", "I3", ""),
    ("I4", "I4", ""),
    ("I5", "I5", ""),
    ("HeaderProtectionKey", "HeaderProtectionKey (base64/hex)", ""),
    ("ContentPaddingAddition", "ContentPaddingAddition", "10-100"),
    ("RekeyAfterTime", "RekeyAfterTime", "100-120"),
    ("RekeyTimeout", "RekeyTimeout", ""),
    ("RejectAfterTime", "RejectAfterTime", ""),
    ("KeepaliveTimeout", "KeepaliveTimeout", ""),
    ("MaxHandshakeAttempts", "MaxHandshakeAttempts", ""),
]
AWG_BOOL_FIELDS = [
    ("RandomTrailers", "RandomTrailers"),
    ("DisableCookies", "DisableCookies"),
]


def _csrf(request: Request) -> str:
    token = request.session.get("csrf")
    if not token:
        token = secrets.token_urlsafe(16)
        request.session["csrf"] = token
    return token


def _redirect(url: str, msg: str | None = None) -> RedirectResponse:
    if msg:
        sep = "&" if "?" in url else "?"
        url = f"{url}{sep}msg={urllib.parse.quote(msg)}"
    return RedirectResponse(url, status_code=303)


def _require_admin(request: Request) -> None:
    if not request.session.get("admin"):
        raise HTTPException(status_code=303, headers={"Location": "/admin/login"})


def _check_csrf(request: Request, form) -> None:
    got = str(form.get("csrf", ""))
    want = str(request.session.get("csrf", ""))
    if not want or not hmac.compare_digest(got, want):
        raise HTTPException(status_code=403, detail="csrf")


_LOGIN_WINDOW = 600.0
_LOGIN_MAX_FAILS = 10


def _login_state(request: Request) -> tuple[dict, threading.Lock]:
    state = request.app.state
    if not hasattr(state, "login_failures"):
        state.login_failures = {}
        state.login_lock = threading.Lock()
    return state.login_failures, state.login_lock


def _login_blocked(request: Request, ip: str) -> bool:
    failures, lock = _login_state(request)
    now = time.monotonic()
    with lock:
        stamps = [t for t in failures.get(ip, []) if now - t < _LOGIN_WINDOW]
        failures[ip] = stamps
        return len(stamps) >= _LOGIN_MAX_FAILS


def _login_record_failure(request: Request, ip: str) -> None:
    failures, lock = _login_state(request)
    now = time.monotonic()
    with lock:
        stamps = [t for t in failures.get(ip, []) if now - t < _LOGIN_WINDOW]
        stamps.append(now)
        failures[ip] = stamps
        if len(failures) > 1000:
            for key in list(failures)[:200]:
                failures.pop(key, None)


def _login_reset(request: Request, ip: str) -> None:
    failures, lock = _login_state(request)
    with lock:
        failures.pop(ip, None)


def _render(request: Request, name: str, context: dict, status_code: int = 200) -> HTMLResponse:
    context.setdefault("msg", request.query_params.get("msg"))
    context.setdefault("csrf", _csrf(request))
    return templates.TemplateResponse(
        request=request, name=name, context=context, status_code=status_code
    )


def _device_or_404(conn, device_id: int):
    device = db.get_device(conn, device_id)
    if device is None:
        raise HTTPException(status_code=404, detail="device not found")
    return device


@router.get("/login", response_class=HTMLResponse)
def login_page(request: Request):
    if request.session.get("admin"):
        return _redirect("/admin")
    return _render(request, "login.html", {"error": None})


@router.post("/login", response_class=HTMLResponse)
async def login_submit(request: Request):
    form = await request.form()
    password = str(form.get("password", ""))
    cfg = request.app.state.config
    client_ip = request.client.host if request.client else "unknown"
    if _login_blocked(request, client_ip):
        return _render(
            request,
            "login.html",
            {"error": "Слишком много попыток входа. Попробуйте через несколько минут."},
            status_code=429,
        )
    if cfg.admin_password and hmac.compare_digest(
        password.encode("utf-8"), cfg.admin_password.encode("utf-8")
    ):
        _login_reset(request, client_ip)
        request.session.clear()
        request.session["admin"] = True
        request.session["csrf"] = secrets.token_urlsafe(16)
        return _redirect("/admin")
    _login_record_failure(request, client_ip)
    return _render(request, "login.html", {"error": "Неверный пароль"}, status_code=401)


@router.post("/logout")
async def logout(request: Request):
    form = await request.form()
    _check_csrf(request, form)
    request.session.clear()
    return _redirect("/admin/login")


@router.get("", response_class=HTMLResponse)
def dashboard(request: Request, conn=Depends(get_conn)):
    _require_admin(request)
    cfg = request.app.state.config
    status = peers.read_status(cfg.shared_dir)
    status_peers = status.get("peers") or {}

    devices = []
    for row in db.list_devices(conn):
        item = dict(row)
        item["status"] = status_peers.get(row["pubkey"])
        devices.append(item)

    invites = []
    for row in db.list_invites(conn):
        item = dict(row)
        item["url"] = f"{cfg.public_url}/invite/{row['code']}"
        item["active"] = (
            row["revoked_at"] is None and row["used_count"] < row["max_uses"]
        )
        invites.append(item)

    return _render(
        request,
        "dashboard.html",
        {
            "devices": devices,
            "invites": invites,
            "events": db.list_events(conn),
            "status_updated": status.get("updated_at"),
            "public_url": cfg.public_url,
        },
    )


@router.post("/invites/create")
async def invite_create(request: Request, conn=Depends(get_conn)):
    _require_admin(request)
    form = await request.form()
    _check_csrf(request, form)
    label = str(form.get("label", "")).strip()[:64]
    try:
        max_uses = int(str(form.get("max_uses", "1")).strip() or "1")
    except ValueError:
        max_uses = 1
    max_uses = max(1, min(max_uses, 50))

    code = ""
    for _ in range(10):
        candidate = security.generate_invite_code()
        try:
            with conn:
                conn.execute(
                    "INSERT INTO invites (code, label, max_uses, created_at) VALUES (?, ?, ?, ?)",
                    (candidate, label, max_uses, db.utcnow()),
                )
                db.add_event(
                    conn,
                    "invite_create",
                    f"{candidate[:6]}… {label}".strip(),
                )
            code = candidate
            break
        except sqlite3.IntegrityError:
            continue
    if not code:
        return _redirect("/admin", "Не удалось создать ссылку-приглашение, попробуйте ещё раз")
    return _redirect(
        "/admin",
        "Ссылка-приглашение создана — скопируйте её из таблицы ниже и отправьте получателю",
    )


@router.post("/invites/{invite_id}/revoke")
async def invite_revoke(invite_id: int, request: Request, conn=Depends(get_conn)):
    _require_admin(request)
    form = await request.form()
    _check_csrf(request, form)
    invite = db.get_invite(conn, invite_id)
    if invite is None:
        raise HTTPException(status_code=404, detail="invite not found")
    with conn:
        conn.execute(
            "UPDATE invites SET revoked_at = COALESCE(revoked_at, ?) WHERE id = ?",
            (db.utcnow(), invite_id),
        )
        db.add_event(
            conn,
            "invite_revoke",
            f"{invite['code'][:6]}… {invite['label']}".strip(),
        )
    return _redirect("/admin", "Приглашение отозвано")


@router.post("/devices/{device_id}/rotate")
async def device_rotate(device_id: int, request: Request, conn=Depends(get_conn)):
    _require_admin(request)
    form = await request.form()
    _check_csrf(request, form)
    device = _device_or_404(conn, device_id)
    with conn:
        conn.execute(
            "UPDATE devices SET psk = ? WHERE id = ?", (security.generate_psk(), device_id)
        )
        db.bump_rev(conn)
        db.add_event(conn, "device_rotate", f"{device['name']} ({device['ip']})")
    peers.write_peers(conn, request.app.state.config.shared_dir)
    return _redirect(
        "/admin",
        f"Профиль «{device['name']}» перевыпущен — приложение подхватит новый PSK при обновлении",
    )


@router.post("/devices/{device_id}/revoke")
async def device_revoke(device_id: int, request: Request, conn=Depends(get_conn)):
    _require_admin(request)
    form = await request.form()
    _check_csrf(request, form)
    device = _device_or_404(conn, device_id)
    with conn:
        conn.execute(
            "UPDATE devices SET revoked_at = COALESCE(revoked_at, ?) WHERE id = ?",
            (db.utcnow(), device_id),
        )
        db.bump_rev(conn)
        db.add_event(conn, "device_revoke", f"{device['name']} ({device['ip']})")
    peers.write_peers(conn, request.app.state.config.shared_dir)
    await _chat._manager.kick(device_id)
    return _redirect("/admin", f"Устройство «{device['name']}» отозвано")


@router.post("/devices/{device_id}/restore")
async def device_restore(device_id: int, request: Request, conn=Depends(get_conn)):
    _require_admin(request)
    form = await request.form()
    _check_csrf(request, form)
    device = _device_or_404(conn, device_id)
    with conn:
        conn.execute("UPDATE devices SET revoked_at = NULL WHERE id = ?", (device_id,))
        db.bump_rev(conn)
        db.add_event(conn, "device_restore", f"{device['name']} ({device['ip']})")
    peers.write_peers(conn, request.app.state.config.shared_dir)
    return _redirect("/admin", f"Устройство «{device['name']}» восстановлено")


@router.post("/devices/{device_id}/delete")
async def device_delete(device_id: int, request: Request, conn=Depends(get_conn)):
    _require_admin(request)
    form = await request.form()
    _check_csrf(request, form)
    device = _device_or_404(conn, device_id)
    with conn:
        db.delete_device(conn, device_id)
        db.bump_rev(conn)
        db.add_event(conn, "device_delete", f"{device['name']} ({device['ip']})")
    peers.write_peers(conn, request.app.state.config.shared_dir)
    await _chat._manager.kick(device_id)
    return _redirect("/admin", f"Устройство «{device['name']}» удалено")


def _network_values(row) -> dict:
    values = {
        "endpoint_host": row["endpoint_host"],
        "endpoint_port": row["endpoint_port"],
        "dns1": row["dns1"],
        "dns2": row["dns2"],
        "mtu": row["mtu"],
        "persistent_keepalive": (
            row["persistent_keepalive"] if "persistent_keepalive" in row.keys() else 15
        ),
        "server_pubkey": row["server_pubkey"],
        "subnet": row["subnet"],
        "allowed_ips": "\n".join(json.loads(row["allowed_ips_json"])),
        "awg": json.loads(row["awg_json"]),
    }
    return values


@router.get("/network", response_class=HTMLResponse)
def network_page(request: Request, conn=Depends(get_conn)):
    _require_admin(request)
    row = db.get_settings(conn)
    return _render(
        request,
        "network.html",
        {
            "values": _network_values(row),
            "awg_fields": AWG_FIELDS,
            "awg_bool_fields": AWG_BOOL_FIELDS,
            "error": None,
            "rev": row["rev"],
        },
    )


@router.post("/network", response_class=HTMLResponse)
async def network_save(request: Request, conn=Depends(get_conn)):
    _require_admin(request)
    form = await request.form()
    _check_csrf(request, form)

    raw = {
        key: str(form.get(key, "")).strip()
        for key in (
            "endpoint_host",
            "endpoint_port",
            "dns1",
            "dns2",
            "mtu",
            "persistent_keepalive",
            "server_pubkey",
            "subnet",
        )
    }
    raw["allowed_ips"] = str(form.get("allowed_ips", ""))
    awg_in: dict = {}
    for key in security.AWG_KEYS:
        if key in ("RandomTrailers", "DisableCookies"):
            awg_in[key] = form.get(key) == "on"
        else:
            awg_in[key] = str(form.get(key, ""))
    values = {**raw, "awg": awg_in}

    try:
        host = security.validate_endpoint_host(raw["endpoint_host"])
        try:
            port = int(raw["endpoint_port"])
        except ValueError:
            raise ValueError("порт должен быть числом")
        if not 1 <= port <= 65535:
            raise ValueError("порт вне диапазона 1..65535")
        try:
            mtu = int(raw["mtu"])
        except ValueError:
            raise ValueError("MTU должен быть числом")
        if not 576 <= mtu <= 1500:
            raise ValueError("MTU вне диапазона 576..1500")

        if raw["persistent_keepalive"] == "":
            persistent_keepalive = None  # пустое поле формы — оставить текущее значение ниже
        else:
            try:
                persistent_keepalive = int(raw["persistent_keepalive"])
            except ValueError:
                raise ValueError("PersistentKeepalive должен быть числом")
            if not 0 <= persistent_keepalive <= 300:
                raise ValueError("PersistentKeepalive вне диапазона 0..300")

        for key in ("dns1", "dns2"):
            if raw[key]:
                try:
                    ipaddress.ip_address(raw[key])
                except ValueError:
                    raise ValueError(f"{key}: некорректный IP-адрес")

        if not raw["server_pubkey"]:
            raise ValueError("нужен публичный ключ сервера (server_pubkey)")
        try:
            server_pubkey = security.validate_pubkey(raw["server_pubkey"])
        except ValueError:
            raise ValueError("server_pubkey: ожидается base64 (32 байта)")

        subnet = security.validate_subnet(raw["subnet"])
        current = db.get_settings(conn)
        if persistent_keepalive is None:
            persistent_keepalive = (
                current["persistent_keepalive"]
                if "persistent_keepalive" in current.keys()
                else 15
            )
        if subnet != current["subnet"]:
            devices_total = conn.execute("SELECT COUNT(*) AS n FROM devices").fetchone()["n"]
            if devices_total:
                raise ValueError(
                    "нельзя менять подсеть, пока в базе есть устройства — сначала удалите их"
                )
        allowed = security.parse_allowed_ips(raw["allowed_ips"])
        awg = security.clean_awg(awg_in)
        for required in ("Jc", "Jmin", "Jmax", "S1", "S2", "H1", "H2", "H3", "H4"):
            if required not in awg:
                raise ValueError(f"не заполнен обязательный параметр AWG: {required}")

        with conn:
            conn.execute(
                "UPDATE settings SET endpoint_host=?, endpoint_port=?, dns1=?, dns2=?, mtu=?, "
                "persistent_keepalive=?, server_pubkey=?, awg_json=?, allowed_ips_json=?, subnet=?, "
                "rev=rev+1, updated_at=? WHERE id=1",
                (
                    host,
                    port,
                    raw["dns1"],
                    raw["dns2"],
                    mtu,
                    persistent_keepalive,
                    server_pubkey,
                    json.dumps(awg, ensure_ascii=False),
                    json.dumps(allowed),
                    subnet,
                    db.utcnow(),
                ),
            )
            rev = db.get_settings(conn)["rev"]
            db.add_event(conn, "network_update", f"rev={rev}")
        peers.write_peers(conn, request.app.state.config.shared_dir)
        return _redirect(
            "/admin/network",
            "Настройки сети опубликованы — приложения получат изменения при обновлении профиля",
        )
    except ValueError as exc:
        row = db.get_settings(conn)
        return _render(
            request,
            "network.html",
            {
                "values": values,
                "awg_fields": AWG_FIELDS,
                "awg_bool_fields": AWG_BOOL_FIELDS,
                "error": str(exc),
                "rev": row["rev"],
            },
            status_code=400,
        )

from __future__ import annotations

import dataclasses

import pytest
from fastapi.testclient import TestClient

from app import db, security
from app.config import Config
from app.main import create_app

from conftest import (
    PUBKEY_1,
    admin_login,
    enroll_device,
    insert_invite,
)
from test_admin import network_form


def test_security_headers_and_no_store(client):
    r = client.get("/api/v1/health")
    assert r.headers["x-content-type-options"] == "nosniff"
    assert r.headers["x-frame-options"] == "DENY"
    assert r.headers["referrer-policy"] == "no-referrer"
    assert r.headers["cache-control"] == "no-store"

    r = client.get("/admin/login")
    assert r.headers["x-frame-options"] == "DENY"
    assert r.headers["cache-control"] == "no-store"


def test_login_rate_limit(client, app_cfg):
    for _ in range(10):
        r = client.post("/admin/login", data={"password": "nope"}, follow_redirects=False)
        assert r.status_code == 401
    r = client.post(
        "/admin/login", data={"password": app_cfg.admin_password}, follow_redirects=False
    )
    assert r.status_code == 429
    assert "Слишком много попыток" in r.text


def test_logout_requires_csrf(client, app_cfg):
    csrf = admin_login(client, app_cfg.admin_password)
    r = client.post("/admin/logout", data={}, follow_redirects=False)
    assert r.status_code == 403

    r = client.post("/admin/logout", data={"csrf": csrf}, follow_redirects=False)
    assert r.status_code == 303
    assert r.headers["location"] == "/admin/login"

    r = client.get("/admin", follow_redirects=False)
    assert r.status_code == 303


def test_clean_awg_rejects_control_chars():
    for key in ("H1", "I1", "ContentPaddingAddition", "RekeyTimeout"):
        with pytest.raises(ValueError):
            security.clean_awg({key: "1\nPostUp = echo pwned"})
    with pytest.raises(ValueError):
        security.clean_awg({"H2": "a\tb"})
    assert security.clean_awg({"I1": "<r 2><b 0x8580>"})["I1"] == "<r 2><b 0x8580>"


def test_network_rejects_subnet_change_with_devices(client, app_cfg, conn):
    insert_invite(conn, "ABCD2345LONGCODE99")
    enroll_device(client, "ABCD2345LONGCODE99", PUBKEY_1)
    csrf = admin_login(client, app_cfg.admin_password)
    r = client.post(
        "/admin/network",
        data=network_form(csrf, subnet="10.10.10.0/24"),
        follow_redirects=False,
    )
    assert r.status_code == 400
    assert "подсеть" in r.text
    assert db.get_settings(conn)["rev"] == 1


def test_https_only_cookie_header(app_cfg):
    cfg = dataclasses.replace(app_cfg, cookie_https_only=True)
    with TestClient(create_app(cfg)) as c:
        r = c.get("/admin/login")
    cookie = r.headers.get("set-cookie", "").lower()
    assert "secure" in cookie
    assert "httponly" in cookie
    assert "samesite=lax" in cookie
    assert "max-age=28800" in cookie


def test_from_env_secure_defaults(monkeypatch):
    monkeypatch.delenv("FAMILYVPN_COOKIE_HTTPS_ONLY", raising=False)
    monkeypatch.delenv("FAMILYVPN_SESSION_MAX_AGE", raising=False)
    cfg = Config.from_env()
    assert cfg.cookie_https_only is True
    assert cfg.session_max_age == 28800

    monkeypatch.setenv("FAMILYVPN_COOKIE_HTTPS_ONLY", "0")
    assert Config.from_env().cookie_https_only is False

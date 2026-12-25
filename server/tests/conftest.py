from __future__ import annotations

import base64
import json
import re
import secrets
import sys
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app import api_v1, db  # noqa: E402
from app.config import Config  # noqa: E402
from app.main import create_app  # noqa: E402


def make_pubkey(seed: int) -> str:
    return base64.b64encode(bytes([seed % 256]) * 32).decode("ascii")


PUBKEY_1 = make_pubkey(1)
PUBKEY_2 = make_pubkey(2)
PUBKEY_3 = make_pubkey(3)
SERVER_PUBKEY = make_pubkey(9)


@pytest.fixture()
def app_cfg(tmp_path) -> Config:
    return Config(
        db_path=str(tmp_path / "db" / "familyvpn.db"),
        shared_dir=str(tmp_path / "shared"),
        admin_password=secrets.token_urlsafe(12),
        secret_key=secrets.token_hex(32),
        public_url="https://vpn.example.test",
        server_pubkey=SERVER_PUBKEY,
        endpoint_host="31.76.78.218",
        endpoint_port=27400,
        subnet="10.10.9.0/24",
    )


@pytest.fixture()
def app(app_cfg: Config):
    api_v1._attempts.clear()
    return create_app(app_cfg)


@pytest.fixture()
def client(app, app_cfg: Config) -> TestClient:
    with TestClient(app) as c:
        yield c


@pytest.fixture()
def conn(app_cfg: Config):
    db.init_db(app_cfg)
    Path(app_cfg.shared_dir).mkdir(parents=True, exist_ok=True)
    c = db.connect(app_cfg.db_path)
    try:
        yield c
    finally:
        c.close()


def insert_invite(
    conn, code: str = "TESTCODELONG123456", *, label: str = "Тест", max_uses: int = 1, revoked: bool = False
) -> int:
    now = db.utcnow()
    with conn:
        cur = conn.execute(
            "INSERT INTO invites (code, label, max_uses, revoked_at, created_at) VALUES (?, ?, ?, ?, ?)",
            (code, label, max_uses, now if revoked else None, now),
        )
    return int(cur.lastrowid)


# Пароль приложения для enroll (дефолт сервера). Поле code в запросе несёт именно его —
# сервер принимает пароль в code и в password одинаково.
ENROLL_PASSWORD = "454545"


def enroll_device(client: TestClient, code: str = ENROLL_PASSWORD, pubkey: str = PUBKEY_1, name: str = "Телефон"):
    return client.post("/api/v1/enroll", json={"code": code, "name": name, "pubkey": pubkey})


def csrf_from(html: str) -> str:
    m = re.search(r'name="csrf" value="([^"]+)"', html)
    assert m, "csrf token not found in page"
    return m.group(1)


def admin_login(client: TestClient, password: str) -> str:
    r = client.post("/admin/login", data={"password": password}, follow_redirects=False)
    assert r.status_code == 303
    page = client.get("/admin")
    assert page.status_code == 200
    return csrf_from(page.text)


def auth(token: str) -> dict:
    return {"Authorization": f"Bearer {token}"}


def read_peers(app_cfg: Config) -> dict:
    return json.loads((Path(app_cfg.shared_dir) / "peers.json").read_text(encoding="utf-8"))

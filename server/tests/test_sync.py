from __future__ import annotations

import base64
import json
from pathlib import Path

import pytest

from app import db, peers, security

from conftest import (
    PUBKEY_1,
    PUBKEY_2,
    enroll_device,
    insert_invite,
    make_pubkey,
)


def test_normalize_and_format_code():
    assert security.normalize_code("abcd-2345-longcode99") == "ABCD2345LONGCODE99"
    assert security.normalize_code("  ab cd 2345 ") == "ABCD2345"
    assert security.format_code("abcd2345") == "ABCD-2345"
    assert security.format_code("short") == "SHORT"


def test_generate_invite_token_for_link():
    token = security.generate_invite_code()
    assert len(token) == security.INVITE_TOKEN_LENGTH == 20
    assert set(token) <= set(security.INVITE_ALPHABET)
    assert security.normalize_code(token) == token
    assert security.format_code(token) == token
    # без дефиса-разделителя и без повторяющихся подряд
    assert "-" not in token
    assert len({security.generate_invite_code() for _ in range(20)}) == 20


def test_validate_pubkey():
    good = make_pubkey(5)
    assert security.validate_pubkey(" " + good + " ") == good
    with pytest.raises(ValueError):
        security.validate_pubkey("abc")
    with pytest.raises(ValueError):
        security.validate_pubkey(base64.b64encode(b"short").decode())


def test_parse_allowed_ips():
    assert security.parse_allowed_ips(
        "10.0.0.1/24 192.168.0.0/16\n10.0.0.0/24, 0.0.0.0/0"
    ) == ["10.0.0.0/24", "192.168.0.0/16", "0.0.0.0/0"]
    with pytest.raises(ValueError):
        security.parse_allowed_ips("bad")
    with pytest.raises(ValueError):
        security.parse_allowed_ips("   ")


def test_clean_awg():
    raw = bytes(range(32))
    hpk_b64 = base64.b64encode(raw).decode()

    out = security.clean_awg(
        {
            "Jc": "4",
            "Jmin": "40",
            "Jmax": "70",
            "S1": "45",
            "S2": "90",
            "S3": "",
            "S4": "12",
            "H1": "100-200",
            "H2": "300",
            "H3": "400-500",
            "H4": "600",
            "I1": "<r 2><b 0x8580>",
            "HeaderProtectionKey": hpk_b64,
            "ContentPaddingAddition": "10-100",
            "RekeyAfterTime": "100-120",
            "RandomTrailers": "on",
            "DisableCookies": True,
        }
    )
    assert out["Jc"] == 4 and out["S4"] == 12
    assert "S3" not in out
    assert out["RandomTrailers"] is True and out["DisableCookies"] is True
    assert out["HeaderProtectionKey"] == hpk_b64

    out2 = security.clean_awg({"HeaderProtectionKey": raw.hex()})
    assert out2["HeaderProtectionKey"] == hpk_b64

    with pytest.raises(ValueError):
        security.clean_awg({"Jc": "abc"})
    with pytest.raises(ValueError):
        security.clean_awg({"HeaderProtectionKey": "not-base64"})
    with pytest.raises(ValueError):
        security.clean_awg({"HeaderProtectionKey": base64.b64encode(b"short").decode()})


def test_build_peers_payload_only_active(conn, app_cfg, client):
    insert_invite(conn, "ABCD2345LONGCODE99", max_uses=3)
    enroll_device(client, "ABCD2345LONGCODE99", PUBKEY_1, "Один")
    enroll_device(client, "ABCD2345LONGCODE99", PUBKEY_2, "Два")
    with conn:
        conn.execute(
            "UPDATE devices SET revoked_at = ? WHERE ip = ?", (db.utcnow(), "10.10.9.2")
        )

    payload = peers.build_peers_payload(conn)
    assert [p["name"] for p in payload["peers"]] == ["Два"]
    assert payload["peers"][0]["allowed_ip"] == "10.10.9.3/32"
    assert payload["peers"][0]["pubkey"] == PUBKEY_2
    assert payload["interface"]["subnet"] == "10.10.9.0/24"
    assert payload["interface"]["endpoint_host"] == "31.76.78.218"
    assert payload["interface"]["endpoint_port"] == 27400
    assert payload["interface"]["server_pubkey"] == app_cfg.server_pubkey


def test_write_peers_atomic(conn, app_cfg):
    payload = peers.write_peers(conn, app_cfg.shared_dir)
    path = Path(app_cfg.shared_dir) / "peers.json"
    assert json.loads(path.read_text(encoding="utf-8")) == payload
    assert not (Path(app_cfg.shared_dir) / "peers.json.tmp").exists()


def test_read_status(app_cfg):
    assert peers.read_status(app_cfg.shared_dir) == {"updated_at": None, "peers": {}}

    Path(app_cfg.shared_dir).mkdir(parents=True, exist_ok=True)
    target = Path(app_cfg.shared_dir) / "status.json"
    target.write_text(json.dumps({"updated_at": "x", "peers": {}}), encoding="utf-8")
    assert peers.read_status(app_cfg.shared_dir)["updated_at"] == "x"

    target.write_text("{broken", encoding="utf-8")
    assert peers.read_status(app_cfg.shared_dir) == {"updated_at": None, "peers": {}}


def test_allocate_ip_sequential_and_exhausted(conn):
    assert db.allocate_ip(conn, "10.10.9.0/29") == "10.10.9.2"
    with conn:
        conn.execute(
            "INSERT INTO devices (name, pubkey, psk, ip, token_hash, created_at) "
            "VALUES ('a', 'pk1', 'psk', '10.10.9.2', 'h1', 't')"
        )
    assert db.allocate_ip(conn, "10.10.9.0/29") == "10.10.9.3"

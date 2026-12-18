from __future__ import annotations

from app import api_v1

from conftest import (
    PUBKEY_1,
    PUBKEY_2,
    PUBKEY_3,
    auth,
    enroll_device,
    insert_invite,
    read_peers,
)


def test_health(client):
    r = client.get("/api/v1/health")
    assert r.status_code == 200
    assert r.json() == {"ok": True}


def test_enroll_profile_and_etag(client, conn, app_cfg):
    insert_invite(conn, "ABCD2345")

    r = enroll_device(client, "abcd-2345", PUBKEY_1, "Телефон мамы")
    assert r.status_code == 200, r.text
    body = r.json()
    token = body["token"]
    assert body["device_id"] == 1

    profile = body["profile"]
    assert profile["rev"] == 1
    assert profile["device"]["name"] == "Телефон мамы"
    assert profile["device"]["address"] == "10.10.9.2/32"
    assert profile["device"]["pubkey"] == PUBKEY_1
    assert profile["device"]["psk"]

    network = profile["network"]
    assert network["endpoint_host"] == "31.76.78.218"
    assert network["endpoint_port"] == 27400
    assert network["server_pubkey"] == app_cfg.server_pubkey
    assert network["dns"] == ["1.1.1.1", "1.0.0.1"]
    assert network["mtu"] == 1280
    assert network["allowed_ips"] == ["0.0.0.0/0"]
    assert network["awg"] == {}

    # peers.json для sync-скрипта
    payload = read_peers(app_cfg)
    assert payload["interface"]["endpoint_port"] == 27400
    assert payload["peers"] == [
        {
            "id": 1,
            "name": "Телефон мамы",
            "pubkey": PUBKEY_1,
            "psk": profile["device"]["psk"],
            "allowed_ip": "10.10.9.2/32",
        }
    ]

    # профиль по токену + ETag
    r1 = client.get("/api/v1/profile", headers=auth(token))
    assert r1.status_code == 200
    etag = r1.headers["etag"]
    assert etag == '"rev-1"'
    assert r1.json() == profile

    r2 = client.get("/api/v1/profile", headers={**auth(token), "If-None-Match": etag})
    assert r2.status_code == 304
    assert r2.content == b""

    # last_seen_at проставляется
    row = conn.execute("SELECT last_seen_at FROM devices WHERE id = 1").fetchone()
    assert row["last_seen_at"]


def test_profile_auth_errors(client, conn):
    insert_invite(conn, "ABCD2345")
    token = enroll_device(client, "ABCD2345", PUBKEY_1).json()["token"]

    assert client.get("/api/v1/profile").status_code == 401
    assert client.get("/api/v1/profile", headers=auth("wrong-token")).status_code == 401
    assert client.get("/api/v1/profile", headers=auth(token)).status_code == 200


def test_invite_single_use_and_errors(client, conn):
    invite_id = insert_invite(conn, "SINGLE22")
    r = enroll_device(client, "SINGLE-22", PUBKEY_1)
    assert r.status_code == 200
    r2 = enroll_device(client, "SINGLE22", PUBKEY_2)
    assert r2.status_code == 410
    assert r2.json()["detail"] == "invite_exhausted"
    row = conn.execute("SELECT used_count FROM invites WHERE id = ?", (invite_id,)).fetchone()
    assert row["used_count"] == 1


def test_invite_revoked_and_unknown(client, conn):
    insert_invite(conn, "REVOKED1", revoked=True)
    assert enroll_device(client, "REVOKED1", PUBKEY_1).status_code == 403
    assert enroll_device(client, "UNKNOWN1", PUBKEY_1).status_code == 403
    assert enroll_device(client, "   ", PUBKEY_1).status_code == 422


def test_invite_multi_use(client, conn):
    insert_invite(conn, "FAMILY22", max_uses=3)
    assert enroll_device(client, "FAMILY22", PUBKEY_1, "Телефон 1").status_code == 200
    assert enroll_device(client, "FAMILY22", PUBKEY_2, "Телефон 2").status_code == 200
    assert enroll_device(client, "FAMILY22", PUBKEY_3, "Телефон 3").status_code == 200
    assert enroll_device(client, "FAMILY22", "not-used-key", "Телефон 4").status_code == 422


def test_bad_pubkey(client, conn):
    insert_invite(conn, "ABCD2345")
    r = enroll_device(client, "ABCD2345", "not-base64!!!")
    assert r.status_code == 422
    assert r.json()["detail"] == "bad_pubkey"
    # base64, но не 32 байта
    r = enroll_device(client, "ABCD2345", "AAAA")
    assert r.status_code == 422


def test_pubkey_in_use(client, conn):
    insert_invite(conn, "FIRST111")
    insert_invite(conn, "SECOND22")
    assert enroll_device(client, "FIRST111", PUBKEY_1).status_code == 200
    r = enroll_device(client, "SECOND22", PUBKEY_1)
    assert r.status_code == 409
    assert r.json()["detail"] == "pubkey_in_use"


def test_ip_allocation_and_re_enroll_revoked_pubkey(client, conn):
    insert_invite(conn, "FIRST111", max_uses=5)
    r1 = enroll_device(client, "FIRST111", PUBKEY_1, "A")
    r2 = enroll_device(client, "FIRST111", PUBKEY_2, "B")
    assert r1.json()["profile"]["device"]["address"] == "10.10.9.2/32"
    assert r2.json()["profile"]["device"]["address"] == "10.10.9.3/32"

    # отзываем первое устройство и заново регистрируем тот же pubkey с новым приглашением
    with conn:
        conn.execute("UPDATE devices SET revoked_at = ? WHERE id = 1", ("2026-01-01T00:00:00+00:00",))
    insert_invite(conn, "THIRD333")
    r3 = enroll_device(client, "THIRD333", PUBKEY_1, "A2")
    assert r3.status_code == 200
    # старый IP ещё занят строкой? после удаления отозванной строки — освободился
    assert r3.json()["profile"]["device"]["address"] == "10.10.9.2/32"


def test_rate_limit(client, conn):
    insert_invite(conn, "ABCD2345")
    api_v1._attempts.clear()
    for _ in range(api_v1._RATE_LIMIT):
        r = enroll_device(client, "WRONG", PUBKEY_1)
        assert r.status_code == 403
    r = enroll_device(client, "ABCD2345", PUBKEY_1)
    assert r.status_code == 429
    api_v1._attempts.clear()


def test_revoked_device_profile_401_and_peers_removed(client, conn, app_cfg):
    insert_invite(conn, "ABCD2345")
    token = enroll_device(client, "ABCD2345", PUBKEY_1).json()["token"]

    with conn:
        conn.execute("UPDATE devices SET revoked_at = ? WHERE id = 1", ("2026-01-01T00:00:00+00:00",))
        from app import peers  # локальный импорт для чистоты

        peers.write_peers(conn, app_cfg.shared_dir)

    r = client.get("/api/v1/profile", headers=auth(token))
    assert r.status_code == 401
    assert r.json()["detail"] == "revoked"
    assert read_peers(app_cfg)["peers"] == []

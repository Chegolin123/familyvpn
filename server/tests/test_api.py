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
    assert r.json() == {"ok": True, "db": True}


def test_enroll_profile_and_etag(client, conn, app_cfg):
    insert_invite(conn, "ABCD2345LONGCODE99")

    r = enroll_device(client, "abcd-2345-longcode99", PUBKEY_1, "Телефон мамы")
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
    insert_invite(conn, "ABCD2345LONGCODE99")
    token = enroll_device(client, "ABCD2345LONGCODE99", PUBKEY_1).json()["token"]

    assert client.get("/api/v1/profile").status_code == 401
    assert client.get("/api/v1/profile", headers=auth("wrong-token")).status_code == 401
    assert client.get("/api/v1/profile", headers=auth(token)).status_code == 200


def test_invite_single_use_and_errors(client, conn):
    invite_id = insert_invite(conn, "SINGLE22LONGCODE99")
    r = enroll_device(client, "SINGLE22LONGCODE99", PUBKEY_1)
    assert r.status_code == 200
    r2 = enroll_device(client, "SINGLE22LONGCODE99", PUBKEY_2)
    assert r2.status_code == 410
    assert r2.json()["detail"] == "invite_exhausted"
    row = conn.execute("SELECT used_count FROM invites WHERE id = ?", (invite_id,)).fetchone()
    assert row["used_count"] == 1


def test_invite_revoked_and_unknown(client, conn):
    insert_invite(conn, "REVOKED1LONGCODE99", revoked=True)
    assert enroll_device(client, "REVOKED1LONGCODE99", PUBKEY_1).status_code == 403
    assert enroll_device(client, "UNKNOWN1LONGCODE99", PUBKEY_1).status_code == 403
    assert enroll_device(client, "   ", PUBKEY_1).status_code == 422


def test_invite_multi_use(client, conn):
    insert_invite(conn, "FAMILY22LONGCODE99", max_uses=3)
    assert enroll_device(client, "FAMILY22LONGCODE99", PUBKEY_1, "Телефон 1").status_code == 200
    assert enroll_device(client, "FAMILY22LONGCODE99", PUBKEY_2, "Телефон 2").status_code == 200
    assert enroll_device(client, "FAMILY22LONGCODE99", PUBKEY_3, "Телефон 3").status_code == 200
    assert enroll_device(client, "FAMILY22LONGCODE99", "not-used-key", "Телефон 4").status_code == 422


def test_bad_pubkey(client, conn):
    insert_invite(conn, "ABCD2345LONGCODE99")
    r = enroll_device(client, "ABCD2345LONGCODE99", "not-base64!!!")
    assert r.status_code == 422
    assert r.json()["detail"] == "bad_pubkey"
    # base64, но не 32 байта
    r = enroll_device(client, "ABCD2345LONGCODE99", "AAAA")
    assert r.status_code == 422


def test_pubkey_in_use(client, conn):
    insert_invite(conn, "FIRST111LONGCODE99")
    insert_invite(conn, "SECOND22LONGCODE99")
    assert enroll_device(client, "FIRST111LONGCODE99", PUBKEY_1).status_code == 200
    r = enroll_device(client, "SECOND22LONGCODE99", PUBKEY_1)
    assert r.status_code == 409
    assert r.json()["detail"] == "pubkey_in_use"


def test_ip_allocation_and_re_enroll_revoked_pubkey(client, conn):
    insert_invite(conn, "FIRST111LONGCODE99", max_uses=5)
    r1 = enroll_device(client, "FIRST111LONGCODE99", PUBKEY_1, "A")
    r2 = enroll_device(client, "FIRST111LONGCODE99", PUBKEY_2, "B")
    assert r1.json()["profile"]["device"]["address"] == "10.10.9.2/32"
    assert r2.json()["profile"]["device"]["address"] == "10.10.9.3/32"

    # отзываем первое устройство и заново регистрируем тот же pubkey с новым приглашением
    with conn:
        conn.execute("UPDATE devices SET revoked_at = ? WHERE id = 1", ("2026-01-01T00:00:00+00:00",))
    insert_invite(conn, "THIRD333LONGCODE99")
    r3 = enroll_device(client, "THIRD333LONGCODE99", PUBKEY_1, "A2")
    assert r3.status_code == 200
    # старый IP ещё занят строкой? после удаления отозванной строки — освободился
    assert r3.json()["profile"]["device"]["address"] == "10.10.9.2/32"


def test_rate_limit(client, conn):
    insert_invite(conn, "ABCD2345LONGCODE99")
    api_v1._attempts.clear()
    for _ in range(api_v1._RATE_LIMIT):
        r = enroll_device(client, "WRONGLONGCODE999", PUBKEY_1)
        assert r.status_code == 403
    r = enroll_device(client, "ABCD2345LONGCODE99", PUBKEY_1)
    assert r.status_code == 429
    api_v1._attempts.clear()


def test_revoked_device_profile_401_and_peers_removed(client, conn, app_cfg):
    insert_invite(conn, "ABCD2345LONGCODE99")
    token = enroll_device(client, "ABCD2345LONGCODE99", PUBKEY_1).json()["token"]

    with conn:
        conn.execute("UPDATE devices SET revoked_at = ? WHERE id = 1", ("2026-01-01T00:00:00+00:00",))
        from app import peers  # локальный импорт для чистоты

        peers.write_peers(conn, app_cfg.shared_dir)

    r = client.get("/api/v1/profile", headers=auth(token))
    assert r.status_code == 401
    assert r.json()["detail"] == "revoked"
    assert read_peers(app_cfg)["peers"] == []


def test_rotate_token_grace(client, conn):
    insert_invite(conn, "ABCD2345LONGCODE99")
    token = enroll_device(client, "ABCD2345LONGCODE99", PUBKEY_1).json()["token"]

    r = client.post("/api/v1/auth/rotate-token", headers=auth(token))
    assert r.status_code == 200
    new_token = r.json()["token"]
    assert new_token != token
    # новый токен работает сразу
    assert client.get("/api/v1/profile", headers=auth(new_token)).status_code == 200
    # старый — в пределах grace-окна (24 часа)
    assert client.get("/api/v1/profile", headers=auth(token)).status_code == 200
    # после истечения grace старый токен больше не принимается
    with conn:
        conn.execute(
            "UPDATE devices SET prev_token_until = '2000-01-01T00:00:00+00:00'"
        )
    assert client.get("/api/v1/profile", headers=auth(token)).status_code == 401
    assert client.get("/api/v1/profile", headers=auth(new_token)).status_code == 200
    # без токена ротация запрещена
    assert client.post("/api/v1/auth/rotate-token").status_code == 401


def test_short_invite_code_rejected(client, conn):
    insert_invite(conn, "SHORT12345")
    assert enroll_device(client, "SHORT12345", PUBKEY_1).status_code == 404
    assert client.get("/invite/SHORT12345").status_code == 404


def test_invite_conditional_update_captures_once(conn):
    invite_id = insert_invite(conn, "RACECODELONG123456", max_uses=1)
    sql = (
        "UPDATE invites SET used_count = used_count + 1 "
        "WHERE id = ? AND revoked_at IS NULL AND used_count < max_uses"
    )
    with conn:
        first = conn.execute(sql, (invite_id,))
        assert first.rowcount == 1
    with conn:
        second = conn.execute(sql, (invite_id,))
        assert second.rowcount == 0


def test_profile_304_touches_last_seen(client, conn):
    insert_invite(conn, "ABCD2345LONGCODE99")
    token = enroll_device(client, "ABCD2345LONGCODE99", PUBKEY_1).json()["token"]
    r1 = client.get("/api/v1/profile", headers=auth(token))
    assert r1.status_code == 200
    etag = r1.headers["etag"]
    with conn:
        conn.execute(
            "UPDATE devices SET last_seen_at = '2000-01-01T00:00:00+00:00'"
        )
    r2 = client.get(
        "/api/v1/profile", headers={**auth(token), "If-None-Match": etag}
    )
    assert r2.status_code == 304
    seen = conn.execute("SELECT last_seen_at FROM devices").fetchone()["last_seen_at"]
    assert seen != "2000-01-01T00:00:00+00:00"


def test_health_broken_db(client, app_cfg):
    with open(app_cfg.db_path, "wb") as fh:
        fh.write(b"not a database at all" * 16)
    r = client.get("/api/v1/health")
    assert r.status_code == 503
    assert r.json() == {"ok": False, "db": False}

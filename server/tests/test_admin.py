from __future__ import annotations

import base64
import secrets

from app import db, security

from conftest import (
    PUBKEY_1,
    PUBKEY_2,
    SERVER_PUBKEY,
    admin_login,
    auth,
    enroll_device,
    insert_invite,
    read_peers,
)

HPK_B64 = base64.b64encode(bytes(range(32))).decode("ascii")


def network_form(csrf: str, **overrides) -> dict:
    data = {
        "csrf": csrf,
        "endpoint_host": "31.76.78.218",
        "endpoint_port": "27400",
        "dns1": "1.1.1.1",
        "dns2": "1.0.0.1",
        "mtu": "1280",
        "server_pubkey": SERVER_PUBKEY,
        "subnet": "10.10.9.0/24",
        "allowed_ips": "0.0.0.0/0\n10.0.0.0/8\n10.0.0.0/8",
        "Jc": "4",
        "Jmin": "40",
        "Jmax": "70",
        "S1": "45",
        "S2": "90",
        "S3": "30",
        "S4": "12",
        "H1": "100-200",
        "H2": "300",
        "H3": "400-500",
        "H4": "600",
        "I1": "<r 2><b 0x8580>",
        "HeaderProtectionKey": HPK_B64,
        "ContentPaddingAddition": "10-100",
        "RekeyAfterTime": "100-120",
        "RandomTrailers": "on",
        "DisableCookies": "on",
    }
    data.update(overrides)
    return data


def test_admin_requires_login(client):
    r = client.get("/admin", follow_redirects=False)
    assert r.status_code == 303
    assert r.headers["location"] == "/admin/login"
    r = client.get("/admin/login")
    assert r.status_code == 200
    assert "Вход в админку" in r.text


def test_admin_login_wrong_and_ok(client, app_cfg):
    wrong_password = "wrong_" + secrets.token_hex(4)
    r = client.post(
        "/admin/login", data={"password": wrong_password}, follow_redirects=False
    )
    assert r.status_code == 401
    assert "Неверный пароль" in r.text

    r = client.post(
        "/admin/login", data={"password": app_cfg.admin_password}, follow_redirects=False
    )
    assert r.status_code == 303
    page = client.get("/admin")
    assert page.status_code == 200
    assert "Устройства" in page.text
    assert "Приглашения" in page.text

    # повторный заход на логин уже авторизован → редирект
    r = client.get("/admin/login", follow_redirects=False)
    assert r.status_code == 303


def test_admin_create_invite_and_enroll_flow(client, app_cfg, conn):
    csrf = admin_login(client, app_cfg.admin_password)
    r = client.post(
        "/admin/invites/create",
        data={"csrf": csrf, "label": "Мама — телефон", "max_uses": "1"},
        follow_redirects=False,
    )
    assert r.status_code == 303
    inv = conn.execute("SELECT * FROM invites").fetchone()
    assert inv["label"] == "Мама — телефон"
    assert inv["max_uses"] == 1
    code = inv["code"]
    assert len(code) == security.INVITE_TOKEN_LENGTH
    assert code == security.normalize_code(code)
    assert set(code) <= set(security.INVITE_ALPHABET)

    invite_url = f"{app_cfg.public_url}/invite/{code}"
    page = client.get(f"/invite/{code}")
    assert page.status_code == 200
    assert "Вас пригласили в Family VPN" in page.text
    assert f"vpnapp://enroll?code={code}" in page.text
    assert invite_url in page.text
    assert app_cfg.apk_url in page.text
    assert "Открыть в приложении" in page.text
    assert "Скачать Family VPN (APK)" in page.text
    assert "Мама — телефон" in page.text

    r = enroll_device(client, code, PUBKEY_1)
    assert r.status_code == 200

    assert enroll_device(client, code, PUBKEY_2).status_code == 410
    assert client.get(f"/invite/{code}").status_code == 404
    assert client.get("/invite/NOSUCHCD").status_code == 404

    dash = client.get("/admin")
    assert invite_url in dash.text
    assert "Копировать" in dash.text


def test_admin_invite_revoke(client, app_cfg, conn):
    csrf = admin_login(client, app_cfg.admin_password)
    client.post(
        "/admin/invites/create",
        data={"csrf": csrf, "label": "Гость", "max_uses": "5"},
        follow_redirects=False,
    )
    inv = conn.execute("SELECT * FROM invites").fetchone()
    r = client.post(
        f"/admin/invites/{inv['id']}/revoke", data={"csrf": csrf}, follow_redirects=False
    )
    assert r.status_code == 303
    assert enroll_device(client, inv["code"], PUBKEY_1).status_code == 403
    assert client.get(f"/invite/{inv['code']}").status_code == 404


def test_admin_device_lifecycle(client, app_cfg, conn):
    insert_invite(conn, "ABCD2345LONGCODE99")
    token = enroll_device(client, "ABCD2345LONGCODE99", PUBKEY_1, "Телефон").json()["token"]
    p1 = client.get("/api/v1/profile", headers=auth(token)).json()
    csrf = admin_login(client, app_cfg.admin_password)

    # перевыпуск PSK
    r = client.post("/admin/devices/1/rotate", data={"csrf": csrf}, follow_redirects=False)
    assert r.status_code == 303
    p2 = client.get("/api/v1/profile", headers=auth(token)).json()
    assert p2["device"]["psk"] != p1["device"]["psk"]
    assert p2["rev"] == p1["rev"] + 1
    assert read_peers(app_cfg)["peers"][0]["psk"] == p2["device"]["psk"]

    # отзыв
    r = client.post("/admin/devices/1/revoke", data={"csrf": csrf}, follow_redirects=False)
    assert r.status_code == 303
    r = client.get("/api/v1/profile", headers=auth(token))
    assert r.status_code == 401
    assert r.json()["detail"] == "revoked"
    assert read_peers(app_cfg)["peers"] == []
    assert "отозван" in client.get("/admin").text

    # возврат
    r = client.post("/admin/devices/1/restore", data={"csrf": csrf}, follow_redirects=False)
    assert r.status_code == 303
    assert client.get("/api/v1/profile", headers=auth(token)).status_code == 200
    assert len(read_peers(app_cfg)["peers"]) == 1

    # удаление
    r = client.post("/admin/devices/1/delete", data={"csrf": csrf}, follow_redirects=False)
    assert r.status_code == 303
    assert client.get("/api/v1/profile", headers=auth(token)).status_code == 401
    assert read_peers(app_cfg)["peers"] == []
    assert db.get_device(conn, 1) is None


def test_admin_csrf_required(client, app_cfg):
    admin_login(client, app_cfg.admin_password)
    r = client.post(
        "/admin/invites/create",
        data={"label": "x", "max_uses": "1"},
        follow_redirects=False,
    )
    assert r.status_code == 403
    r = client.post("/admin/devices/1/rotate", data={}, follow_redirects=False)
    assert r.status_code == 403


def test_admin_network_save_and_profile_update(client, app_cfg, conn):
    insert_invite(conn, "ABCD2345LONGCODE99")
    token = enroll_device(client, "ABCD2345LONGCODE99", PUBKEY_1).json()["token"]
    csrf = admin_login(client, app_cfg.admin_password)

    page = client.get("/admin/network")
    assert page.status_code == 200
    assert "AmneziaWG 3.1" in page.text

    r = client.post("/admin/network", data=network_form(csrf), follow_redirects=False)
    assert r.status_code == 303, r.text

    p = client.get("/api/v1/profile", headers=auth(token)).json()
    assert p["rev"] == 2
    net = p["network"]
    assert net["allowed_ips"] == ["0.0.0.0/0", "10.0.0.0/8"]
    awg = net["awg"]
    assert awg["Jc"] == 4 and awg["Jmin"] == 40 and awg["S4"] == 12
    assert awg["HeaderProtectionKey"] == HPK_B64
    assert awg["RandomTrailers"] is True and awg["DisableCookies"] is True
    assert awg["ContentPaddingAddition"] == "10-100"
    assert awg["RekeyAfterTime"] == "100-120"
    assert awg["I1"] == "<r 2><b 0x8580>"

    payload = read_peers(app_cfg)
    assert payload["interface"]["awg"]["Jc"] == 4
    assert payload["interface"]["awg"]["HeaderProtectionKey"] == HPK_B64

    # hex-ключ тоже принимается и приводится к base64
    r = client.post(
        "/admin/network",
        data=network_form(csrf, HeaderProtectionKey=bytes(range(32)).hex()),
        follow_redirects=False,
    )
    assert r.status_code == 303
    p2 = client.get("/api/v1/profile", headers=auth(token)).json()
    assert p2["network"]["awg"]["HeaderProtectionKey"] == HPK_B64
    assert p2["rev"] == 3


def test_admin_network_validation(client, app_cfg, conn):
    csrf = admin_login(client, app_cfg.admin_password)

    r = client.post(
        "/admin/network", data=network_form(csrf, allowed_ips="not-a-cidr"), follow_redirects=False
    )
    assert r.status_code == 400
    assert "некорректная сеть" in r.text
    assert db.get_settings(conn)["rev"] == 1

    r = client.post("/admin/network", data=network_form(csrf, Jc=""), follow_redirects=False)
    assert r.status_code == 400
    assert "Jc" in r.text

    r = client.post("/admin/network", data=network_form(csrf, mtu="50"), follow_redirects=False)
    assert r.status_code == 400
    assert "MTU" in r.text

    r = client.post(
        "/admin/network", data=network_form(csrf, endpoint_port="99999"), follow_redirects=False
    )
    assert r.status_code == 400
    assert "порт" in r.text

    r = client.post(
        "/admin/network", data=network_form(csrf, server_pubkey="abc"), follow_redirects=False
    )
    assert r.status_code == 400
    assert "server_pubkey" in r.text

    assert db.get_settings(conn)["rev"] == 1
    from pathlib import Path

    assert not (Path(app_cfg.shared_dir) / "peers.json").exists()


def test_root_redirect(client):
    r = client.get("/", follow_redirects=False)
    assert r.status_code == 307
    assert r.headers["location"] == "/admin"


def test_network_save_persistent_keepalive(client, app_cfg, conn):
    csrf = admin_login(client, app_cfg.admin_password)
    r = client.post(
        "/admin/network",
        data=network_form(csrf, persistent_keepalive="25"),
        follow_redirects=False,
    )
    assert r.status_code == 303
    row = conn.execute("SELECT persistent_keepalive, mtu FROM settings WHERE id = 1").fetchone()
    assert row["persistent_keepalive"] == 25
    payload = read_peers(app_cfg)
    assert payload["interface"]["persistent_keepalive"] == 25
    assert payload["interface"]["mtu"] == 1280

from __future__ import annotations

import pytest
from starlette.websockets import WebSocketDisconnect

from conftest import PUBKEY_1, PUBKEY_2, auth, enroll_device, insert_invite


@pytest.fixture()
def two_devices(client, conn):
    insert_invite(conn, "FAMCODE1")
    insert_invite(conn, "FAMCODE2")
    token_a = enroll_device(client, "FAMCODE1", PUBKEY_1, "Телефон мамы").json()["token"]
    token_b = enroll_device(client, "FAMCODE2", PUBKEY_2, "Galaxy A55").json()["token"]
    return token_a, token_b


def send(client, token, text, reply_to_id=None):
    body = {"text": text}
    if reply_to_id is not None:
        body["reply_to_id"] = reply_to_id
    return client.post("/api/v1/chat", json=body, headers=auth(token))


def test_chat_requires_auth(client):
    assert client.get("/api/v1/chat").status_code == 401
    assert client.post("/api/v1/chat", json={"text": "Привет"}).status_code == 401
    assert client.post("/api/v1/chat/read", json={"last_read_id": 1}).status_code == 401


def test_send_list_unread_and_read_receipts(client, two_devices):
    token_a, token_b = two_devices

    r = send(client, token_a, "  Привет всем!  ")
    assert r.status_code == 200, r.text
    msg = r.json()
    assert msg["text"] == "Привет всем!"
    assert msg["author_name"] == "Телефон мамы"
    assert msg["device_id"] == 1
    assert msg["reactions"] == []

    page_b = client.get("/api/v1/chat", headers=auth(token_b)).json()
    assert [m["id"] for m in page_b["messages"]] == [msg["id"]]
    assert page_b["unread_count"] == 1
    assert page_b["my_last_read_id"] == 0
    assert [m["name"] for m in page_b["members"]] == ["Телефон мамы", "Galaxy A55"]

    page_a = client.get("/api/v1/chat", headers=auth(token_a)).json()
    assert page_a["unread_count"] == 0

    r = client.post("/api/v1/chat/read", json={"last_read_id": msg["id"]}, headers=auth(token_b))
    assert r.status_code == 200, r.text
    assert r.json()["last_read_id"] == msg["id"]

    page_b = client.get("/api/v1/chat", headers=auth(token_b)).json()
    assert page_b["unread_count"] == 0
    page_a = client.get("/api/v1/chat", headers=auth(token_a)).json()
    member_b = next(m for m in page_a["members"] if m["id"] == 2)
    assert member_b["last_read_id"] == msg["id"]


def test_empty_and_reply(client, two_devices):
    token_a, token_b = two_devices
    assert send(client, token_a, "   ").status_code == 400
    first = send(client, token_a, "Смотрите фото").json()

    reply = send(client, token_b, "Уже смотрю", reply_to_id=first["id"])
    assert reply.status_code == 200, reply.text
    assert reply.json()["reply_to"] == {
        "id": first["id"],
        "author_name": "Телефон мамы",
        "text": "Смотрите фото",
        "deleted": False,
    }
    assert send(client, token_b, "?", reply_to_id=9999).status_code == 404


def test_edit_delete_only_author_and_sync(client, two_devices):
    token_a, token_b = two_devices
    msg = send(client, token_a, "Первая версия").json()

    assert client.patch(f"/api/v1/chat/{msg['id']}", json={"text": "Чужая"}, headers=auth(token_b)).status_code == 403
    assert client.delete(f"/api/v1/chat/{msg['id']}", headers=auth(token_b)).status_code == 403

    edited = client.patch(
        f"/api/v1/chat/{msg['id']}", json={"text": "Исправлено"}, headers=auth(token_a)
    ).json()
    assert edited["text"] == "Исправлено"
    assert edited["edited_at"]

    synced = client.get(
        "/api/v1/chat?after_id=0&updated_after=2000-01-01T00:00:00.000+00:00",
        headers=auth(token_b),
    ).json()
    assert [m["text"] for m in synced["messages"]] == ["Исправлено"]

    deleted = client.delete(f"/api/v1/chat/{msg['id']}", headers=auth(token_a)).json()
    assert deleted["text"] == ""
    assert deleted["deleted_at"]
    assert client.patch(
        f"/api/v1/chat/{msg['id']}", json={"text": "x"}, headers=auth(token_a)
    ).status_code == 400


def test_reactions_toggle(client, two_devices):
    token_a, token_b = two_devices
    msg = send(client, token_a, "Новость").json()

    r = client.post(f"/api/v1/chat/{msg['id']}/reactions", json={"emoji": "❤️"}, headers=auth(token_b))
    assert r.status_code == 200, r.text
    assert r.json()["reactions"] == [{"emoji": "❤️", "count": 1, "mine": True}]

    page_a = client.get("/api/v1/chat", headers=auth(token_a)).json()
    assert page_a["messages"][0]["reactions"] == [{"emoji": "❤️", "count": 1, "mine": False}]

    r = client.post(f"/api/v1/chat/{msg['id']}/reactions", json={"emoji": "❤️"}, headers=auth(token_b))
    assert r.json()["reactions"] == []

    bad = client.post(f"/api/v1/chat/{msg['id']}/reactions", json={"emoji": "a b"}, headers=auth(token_b))
    assert bad.status_code == 400


def test_typing_visible_to_others(client, two_devices):
    token_a, token_b = two_devices
    assert client.post("/api/v1/chat/typing", headers=auth(token_a)).status_code == 200

    page_b = client.get("/api/v1/chat", headers=auth(token_b)).json()
    assert page_b["typing"] == [{"device_id": 1, "name": "Телефон мамы"}]
    page_a = client.get("/api/v1/chat", headers=auth(token_a)).json()
    assert page_a["typing"] == []


def test_poll_after_id_and_pagination(client, two_devices):
    token_a, token_b = two_devices
    ids = [send(client, token_a, f"Сообщение {i}").json()["id"] for i in range(3)]

    fresh = client.get(f"/api/v1/chat?after_id={ids[0]}", headers=auth(token_b)).json()
    assert [m["id"] for m in fresh["messages"]] == ids[1:]

    older = client.get(f"/api/v1/chat?before_id={ids[2]}&limit=2", headers=auth(token_b)).json()
    assert [m["id"] for m in older["messages"]] == ids[:2]


def test_revoked_device_loses_chat_access(client, two_devices, conn):
    token_a, _ = two_devices
    with conn:
        conn.execute("UPDATE devices SET revoked_at = ? WHERE id = 1", ("2026-12-19T00:00:00+00:00",))
    assert client.get("/api/v1/chat", headers=auth(token_a)).status_code == 401


def test_ws_push_new_message_edit_and_ping(client, two_devices):
    token_a, token_b = two_devices
    with client.websocket_connect(f"/api/v1/chat/ws?token={token_b}") as ws:
        msg = send(client, token_a, "Push работает").json()
        payload = ws.receive_json()
        assert payload == {"type": "new_message", "id": msg["id"], "latest_id": msg["id"]}

        ws.send_text("ping")
        assert ws.receive_json() == {"type": "pong"}

        edited = client.patch(
            f"/api/v1/chat/{msg['id']}", json={"text": "Отредактировано"}, headers=auth(token_a)
        )
        assert edited.status_code == 200
        changed = ws.receive_json()
        assert changed["type"] == "chat_changed"
        assert changed["id"] == msg["id"]


def test_ws_rejected_without_valid_token(client, two_devices):
    with pytest.raises(WebSocketDisconnect) as exc_info:
        with client.websocket_connect("/api/v1/chat/ws?token=not-a-token") as ws:
            ws.receive_json()
    assert exc_info.value.code == 4401

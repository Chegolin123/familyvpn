from __future__ import annotations

import asyncio
import threading
import time
from datetime import datetime, timedelta, timezone
from typing import Optional

from fastapi import APIRouter, Depends, HTTPException, Request, WebSocket, WebSocketDisconnect
from pydantic import BaseModel

from . import db, security
from .deps import get_conn

router = APIRouter(prefix="/api/v1/chat")

_MAX_TEXT = 4000
_POST_WINDOW = 60.0
_POST_LIMIT = 30
_post_stamps: dict[int, list[float]] = {}
_post_lock = threading.Lock()


def _now() -> str:
    """ISO-8601 с миллисекундами: клиент сравнивает updated_at лексикографически."""
    return datetime.now(timezone.utc).isoformat(timespec="milliseconds")


def _bearer(request: Request) -> str:
    header = request.headers.get("authorization", "")
    if header.lower().startswith("bearer "):
        return header[7:].strip()
    return ""


def _device(conn, request: Request):
    token = _bearer(request)
    if not token:
        raise HTTPException(status_code=401, detail="unauthorized")
    device = db.find_device_by_token(conn, security.hash_token(token))
    if device is None:
        raise HTTPException(status_code=401, detail="unauthorized")
    if device["revoked_at"]:
        raise HTTPException(status_code=401, detail="revoked")
    return device


def _find_device(conn, token: str):
    """Строка устройства по токену без исключений — для WebSocket-аутентификации.
    Принимает текущий токен и предыдущий в пределах grace-периода ротации."""
    if not token:
        return None
    return db.find_device_by_token(conn, security.hash_token(token))


class _ConnectionManager:
    """Живые WebSocket-подключения чата по устройствам.

    Один процесс uvicorn (без воркеров) — in-memory реестра достаточно:
    мгновенные push-события о новых/изменённых сообщениях тем, кто онлайн.
    Оффлайн-устройства подхватывает фоновый опрос приложения (WorkManager).
    """

    # Не больше трёх живых сокетов на устройство: четвёртое подключение
    # вытесняет самое старое (зависший/дублирующийся клиент не копит коннекты).
    MAX_CONNS_PER_DEVICE = 3

    def __init__(self) -> None:
        self._by_device: dict[int, list[WebSocket]] = {}
        self._lock = asyncio.Lock()

    async def connect(self, device_id: int, ws: WebSocket) -> None:
        await ws.accept()
        oldest: WebSocket | None = None
        async with self._lock:
            conns = self._by_device.setdefault(device_id, [])
            conns.append(ws)
            if len(conns) > self.MAX_CONNS_PER_DEVICE:
                oldest = conns.pop(0)
        if oldest is not None:
            try:
                await oldest.close(code=4402)
            except Exception:
                pass

    async def disconnect(self, device_id: int, ws: WebSocket) -> None:
        async with self._lock:
            conns = self._by_device.get(device_id)
            if conns is not None:
                if ws in conns:
                    conns.remove(ws)
                if not conns:
                    del self._by_device[device_id]

    async def kick(self, device_id: int) -> None:
        """Закрыть все живые WS устройства (вызывать после revoke/delete)."""
        async with self._lock:
            targets = list(self._by_device.pop(device_id, []))
        for ws in targets:
            try:
                await ws.close(code=4401)
            except Exception:
                pass

    async def broadcast(self, payload: dict, exclude_device_id: int | None = None) -> None:
        async with self._lock:
            targets = [
                (device_id, ws)
                for device_id, conns in self._by_device.items()
                if device_id != exclude_device_id
                for ws in conns
            ]
        if not targets:
            return

        async def _send(ws: WebSocket) -> None:
            await asyncio.wait_for(ws.send_json(payload), timeout=5.0)

        results = await asyncio.gather(
            *(_send(ws) for _, ws in targets), return_exceptions=True
        )
        for (device_id, ws), result in zip(targets, results):
            if isinstance(result, Exception):
                await self.disconnect(device_id, ws)


_manager = _ConnectionManager()


@router.websocket("/ws")
async def chat_ws(websocket: WebSocket, token: str = ""):
    """Push-канал чата: после рукопожатия сервер шлёт {"type":"new_message"|"chat_changed"|"typing", ...}.

    Авторизация: заголовок Authorization: Bearer — основной путь (токен не
    попадает в URL и логи). Query-параметр token — fallback на один релиз
    для уже выпущенных клиентов.
    """
    # HTTP-зависимость get_conn здесь неприменима (FastAPI инжектит туда HTTP Request),
    # поэтому соединение БД открываем вручную только на момент аутентификации。
    auth_header = websocket.headers.get("authorization", "")
    header_token = (
        auth_header[7:].strip() if auth_header.lower().startswith("bearer ") else ""
    )
    conn = db.connect(websocket.app.state.config.db_path)
    try:
        device = _find_device(conn, header_token or token)
        device_id = device["id"] if device is not None else None
        revoked = bool(device["revoked_at"]) if device is not None else False
    finally:
        conn.close()
    if device_id is None or revoked:
        await websocket.close(code=4401)
        return
    await _manager.connect(device_id, websocket)
    try:
        while True:
            incoming = await websocket.receive_text()
            if incoming.strip() == "ping":
                await websocket.send_json({"type": "pong"})
    except WebSocketDisconnect:
        pass
    finally:
        await _manager.disconnect(device_id, websocket)


def _touch(conn, device) -> None:
    """Обновляем last_seen не чаще раза в минуту, чтобы опрос чата не писал в БД каждые 2-3 c."""
    now = _now()
    if (device["last_seen_at"] or "")[:16] != now[:16]:
        with conn:
            conn.execute(
                "UPDATE devices SET last_seen_at = ? WHERE id = ?", (now, device["id"])
            )


def _post_limited(device_id: int) -> bool:
    now = time.monotonic()
    with _post_lock:
        stamps = [t for t in _post_stamps.get(device_id, []) if now - t < _POST_WINDOW]
        if len(stamps) >= _POST_LIMIT:
            _post_stamps[device_id] = stamps
            return True
        stamps.append(now)
        _post_stamps[device_id] = stamps
        return False


# Общий лимит на мутации чата (edit/delete/reactions/read): 30 в минуту на устройство.
_mutation_stamps: dict[int, list[float]] = {}
_typing_last: dict[int, float] = {}
_mutation_lock = threading.Lock()


def _mutation_limited(device_id: int) -> bool:
    now = time.monotonic()
    with _mutation_lock:
        stamps = [t for t in _mutation_stamps.get(device_id, []) if now - t < 60.0]
        if len(stamps) >= 30:
            _mutation_stamps[device_id] = stamps
            return True
        stamps.append(now)
        _mutation_stamps[device_id] = stamps
        return False


def _typing_throttled(device_id: int) -> bool:
    """Typing-heartbeat от клиента летит каждые ~4 c; серверно режем до 1 раза в 2 c на устройство."""
    now = time.monotonic()
    with _mutation_lock:
        if now - _typing_last.get(device_id, 0.0) < 2.0:
            return True
        _typing_last[device_id] = now
        return False


class SendIn(BaseModel):
    text: str
    reply_to_id: Optional[int] = None


class EditIn(BaseModel):
    text: str


class ReactionIn(BaseModel):
    emoji: str


class ReadIn(BaseModel):
    last_read_id: int


def _clean_text(raw: str) -> str:
    text = raw.strip()
    if not text:
        raise HTTPException(status_code=400, detail="empty_message")
    if len(text) > _MAX_TEXT:
        raise HTTPException(status_code=400, detail="message_too_long")
    return text


def _prefetch(conn, rows, me_id: int):
    """Пакетная подготовка ответов и реакций для страницы сообщений (2 запроса вместо N+1)."""
    reply_map: dict[int, dict] = {}
    reply_ids = sorted({r["reply_to_id"] for r in rows if r["reply_to_id"]})
    if reply_ids:
        marks = ",".join("?" * len(reply_ids))
        for o in conn.execute(
            f"SELECT id, author_name, text, deleted_at FROM chat_messages WHERE id IN ({marks})",
            reply_ids,
        ).fetchall():
            reply_map[o["id"]] = {
                "id": o["id"],
                "author_name": o["author_name"],
                "text": "" if o["deleted_at"] else o["text"],
                "deleted": bool(o["deleted_at"]),
            }
    reactions_map: dict[int, list[dict]] = {}
    ids = [r["id"] for r in rows]
    if ids:
        marks = ",".join("?" * len(ids))
        for r in conn.execute(
            f"""
            SELECT message_id, emoji, COUNT(*) AS c,
                   SUM(CASE WHEN device_id = ? THEN 1 ELSE 0 END) AS mine
            FROM chat_reactions WHERE message_id IN ({marks})
            GROUP BY message_id, emoji ORDER BY emoji
            """,
            (me_id, *ids),
        ).fetchall():
            reactions_map.setdefault(r["message_id"], []).append(
                {"emoji": r["emoji"], "count": r["c"], "mine": bool(r["mine"])}
            )
    return reply_map, reactions_map


def _serialize(conn, row, me_id: int, prefetched=None) -> dict:
    reply = None
    if row["reply_to_id"]:
        if prefetched is not None:
            reply = prefetched[0].get(row["reply_to_id"])
        else:
            orig = conn.execute(
                "SELECT id, author_name, text, deleted_at FROM chat_messages WHERE id = ?",
                (row["reply_to_id"],),
            ).fetchone()
            if orig is not None:
                reply = {
                    "id": orig["id"],
                    "author_name": orig["author_name"],
                    "text": "" if orig["deleted_at"] else orig["text"],
                    "deleted": bool(orig["deleted_at"]),
                }
    if prefetched is not None:
        reactions = prefetched[1].get(row["id"], [])
    else:
        reactions = [
            {"emoji": r["emoji"], "count": r["c"], "mine": bool(r["mine"])}
            for r in conn.execute(
                """
                SELECT emoji, COUNT(*) AS c,
                       SUM(CASE WHEN device_id = ? THEN 1 ELSE 0 END) AS mine
                FROM chat_reactions WHERE message_id = ?
                GROUP BY emoji ORDER BY emoji
                """,
                (me_id, row["id"]),
            ).fetchall()
        ]
    return {
        "id": row["id"],
        "device_id": row["device_id"],
        "author_name": row["author_name"],
        "text": "" if row["deleted_at"] else row["text"],
        "reply_to": reply,
        "edited_at": row["edited_at"],
        "deleted_at": row["deleted_at"],
        "created_at": row["created_at"],
        "updated_at": row["updated_at"],
        "reactions": reactions,
    }


def _members(conn) -> list[dict]:
    return [
        {
            "id": r["id"],
            "name": r["name"],
            "last_seen_at": r["last_seen_at"],
            "last_read_id": r["last_read_id"] or 0,
        }
        for r in conn.execute(
            """
            SELECT d.id, d.name, d.last_seen_at, cr.last_read_id
            FROM devices d LEFT JOIN chat_reads cr ON cr.device_id = d.id
            WHERE d.revoked_at IS NULL ORDER BY d.id
            """
        ).fetchall()
    ]


def _message_row(conn, message_id: int):
    row = conn.execute(
        "SELECT * FROM chat_messages WHERE id = ?", (message_id,)
    ).fetchone()
    if row is None:
        raise HTTPException(status_code=404, detail="message_not_found")
    return row


@router.get("")
def list_chat(
    request: Request,
    after_id: int = 0,
    before_id: int = 0,
    updated_after: str = "",
    since: str = "",
    limit: int = 50,
    conn=Depends(get_conn),
):
    device = _device(conn, request)
    _touch(conn, device)
    me = device["id"]
    limit = max(1, min(limit, 100))
    now = _now()

    fetch_limit = limit + 1  # +1 строка, чтобы вычислить has_more
    if before_id:
        raw = conn.execute(
            "SELECT * FROM chat_messages WHERE id < ? ORDER BY id DESC LIMIT ?",
            (before_id, fetch_limit),
        ).fetchall()
        has_more = len(raw) > limit
        rows = raw[:limit][::-1]
    elif since:
        # Кортежный курсор (updated_at, id): не теряет правки в ту же миллисекунду,
        # что и предыдущий курсор (старая схема с одной updated_at их пропускала).
        ts_raw, sep, id_raw = since.rpartition("|")
        cursor_ts = ts_raw if sep else ""
        cursor_id = int(id_raw) if sep and id_raw.isdigit() else 0
        raw = conn.execute(
            """
            SELECT * FROM chat_messages
            WHERE updated_at > ? OR (updated_at = ? AND id >= ?)
            ORDER BY updated_at ASC, id ASC LIMIT ?
            """,
            (cursor_ts, cursor_ts, cursor_id, fetch_limit),
        ).fetchall()
        has_more = len(raw) > limit
        rows = raw[:limit]
    elif after_id or updated_after:
        raw = conn.execute(
            """
            SELECT * FROM chat_messages
            WHERE id > ? OR (? != '' AND updated_at > ?)
            ORDER BY id ASC LIMIT ?
            """,
            (after_id, updated_after, updated_after, fetch_limit),
        ).fetchall()
        has_more = len(raw) > limit
        rows = raw[:limit]
    else:
        raw = conn.execute(
            "SELECT * FROM chat_messages ORDER BY id DESC LIMIT ?", (fetch_limit,)
        ).fetchall()
        has_more = len(raw) > limit
        rows = raw[:limit][::-1]

    read_row = conn.execute(
        "SELECT last_read_id FROM chat_reads WHERE device_id = ?", (me,)
    ).fetchone()
    my_last_read = read_row["last_read_id"] if read_row else 0
    latest_row = conn.execute("SELECT MAX(id) AS m FROM chat_messages").fetchone()
    latest_id = latest_row["m"] or 0
    unread = conn.execute(
        """
        SELECT COUNT(*) AS c FROM chat_messages
        WHERE deleted_at IS NULL AND device_id != ? AND id > ?
        """,
        (me, my_last_read),
    ).fetchone()["c"]

    typing = [
        {"device_id": r["device_id"], "name": r["name"]}
        for r in conn.execute(
            """
            SELECT ct.device_id, d.name FROM chat_typing ct
            JOIN devices d ON d.id = ct.device_id
            WHERE ct.typing_until > ? AND ct.device_id != ? AND d.revoked_at IS NULL
            ORDER BY d.name
            """,
            (now, me),
        ).fetchall()
    ]

    prefetched = _prefetch(conn, rows, me)
    if rows:
        nxt = max(rows, key=lambda r: (r["updated_at"], r["id"]))
        next_cursor = f"{nxt['updated_at']}|{nxt['id']}"
    else:
        next_cursor = since
    return {
        "messages": [_serialize(conn, r, me, prefetched) for r in rows],
        "members": _members(conn),
        "typing": typing,
        "my_last_read_id": my_last_read,
        "latest_id": latest_id,
        "unread_count": unread,
        "server_now": now,
        "next_cursor": next_cursor,
        "has_more": has_more,
    }


@router.post("")
async def send_message(payload: SendIn, request: Request, conn=Depends(get_conn)):
    device = _device(conn, request)
    text = _clean_text(payload.text)
    if payload.reply_to_id:
        _message_row(conn, payload.reply_to_id)
    if _post_limited(device["id"]):
        raise HTTPException(status_code=429, detail="too_many_requests")
    now = _now()
    with conn:
        cur = conn.execute(
            """
            INSERT INTO chat_messages (device_id, author_name, text, reply_to_id, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?)
            """,
            (device["id"], device["name"], text, payload.reply_to_id, now, now),
        )
        conn.execute("DELETE FROM chat_typing WHERE device_id = ?", (device["id"],))
    created = _serialize(conn, _message_row(conn, int(cur.lastrowid)), device["id"])
    await _manager.broadcast(
        {"type": "new_message", "id": created["id"], "latest_id": created["id"]},
        exclude_device_id=device["id"],
    )
    return created


@router.patch("/{message_id}")
async def edit_message(message_id: int, payload: EditIn, request: Request, conn=Depends(get_conn)):
    device = _device(conn, request)
    if _mutation_limited(device["id"]):
        raise HTTPException(status_code=429, detail="too_many_requests")
    row = _message_row(conn, message_id)
    if row["device_id"] != device["id"]:
        raise HTTPException(status_code=403, detail="forbidden")
    if row["deleted_at"]:
        raise HTTPException(status_code=400, detail="already_deleted")
    text = _clean_text(payload.text)
    now = _now()
    with conn:
        conn.execute(
            "UPDATE chat_messages SET text = ?, edited_at = ?, updated_at = ? WHERE id = ?",
            (text, now, now, message_id),
        )
    updated = _serialize(conn, _message_row(conn, message_id), device["id"])
    await _manager.broadcast(
        {"type": "chat_changed", "id": message_id}, exclude_device_id=device["id"]
    )
    return updated


@router.delete("/{message_id}")
async def delete_message(message_id: int, request: Request, conn=Depends(get_conn)):
    device = _device(conn, request)
    if _mutation_limited(device["id"]):
        raise HTTPException(status_code=429, detail="too_many_requests")
    row = _message_row(conn, message_id)
    if row["device_id"] != device["id"]:
        raise HTTPException(status_code=403, detail="forbidden")
    now = _now()
    with conn:
        conn.execute(
            "UPDATE chat_messages SET text = '', deleted_at = ?, updated_at = ? WHERE id = ?",
            (now, now, message_id),
        )
    deleted = _serialize(conn, _message_row(conn, message_id), device["id"])
    await _manager.broadcast(
        {"type": "chat_changed", "id": message_id}, exclude_device_id=device["id"]
    )
    return deleted


@router.post("/{message_id}/reactions")
async def toggle_reaction(
    message_id: int, payload: ReactionIn, request: Request, conn=Depends(get_conn)
):
    device = _device(conn, request)
    if _mutation_limited(device["id"]):
        raise HTTPException(status_code=429, detail="too_many_requests")
    row = _message_row(conn, message_id)
    if row["deleted_at"]:
        raise HTTPException(status_code=400, detail="already_deleted")
    emoji = payload.emoji.strip()
    if not emoji or len(emoji) > 8 or any(c.isspace() or ord(c) < 32 for c in emoji):
        raise HTTPException(status_code=400, detail="bad_emoji")
    now = _now()
    with conn:
        existing = conn.execute(
            "SELECT 1 FROM chat_reactions WHERE message_id = ? AND device_id = ? AND emoji = ?",
            (message_id, device["id"], emoji),
        ).fetchone()
        if existing:
            conn.execute(
                "DELETE FROM chat_reactions WHERE message_id = ? AND device_id = ? AND emoji = ?",
                (message_id, device["id"], emoji),
            )
        else:
            conn.execute(
                "INSERT INTO chat_reactions (message_id, device_id, emoji, created_at) VALUES (?, ?, ?, ?)",
                (message_id, device["id"], emoji, now),
            )
        conn.execute(
            "UPDATE chat_messages SET updated_at = ? WHERE id = ?", (now, message_id)
        )
    updated = _serialize(conn, _message_row(conn, message_id), device["id"])
    await _manager.broadcast(
        {"type": "chat_changed", "id": message_id}, exclude_device_id=device["id"]
    )
    return updated


@router.post("/read")
def mark_read(payload: ReadIn, request: Request, conn=Depends(get_conn)):
    device = _device(conn, request)
    if _mutation_limited(device["id"]):
        raise HTTPException(status_code=429, detail="too_many_requests")
    latest_row = conn.execute("SELECT MAX(id) AS m FROM chat_messages").fetchone()
    latest_id = latest_row["m"] or 0
    target = max(0, min(payload.last_read_id, latest_id))
    now = _now()
    with conn:
        conn.execute(
            """
            INSERT INTO chat_reads (device_id, last_read_id, updated_at) VALUES (?, ?, ?)
            ON CONFLICT(device_id) DO UPDATE SET
                last_read_id = MAX(last_read_id, excluded.last_read_id),
                updated_at = excluded.updated_at
            """,
            (device["id"], target, now),
        )
    row = conn.execute(
        "SELECT last_read_id FROM chat_reads WHERE device_id = ?", (device["id"],)
    ).fetchone()
    return {"last_read_id": row["last_read_id"]}


@router.post("/typing")
async def set_typing(request: Request, conn=Depends(get_conn)):
    device = _device(conn, request)
    if _typing_throttled(device["id"]):
        return {"ok": True}
    now_dt = datetime.now(timezone.utc)
    until = (now_dt + timedelta(seconds=6)).isoformat(timespec="milliseconds")
    now = now_dt.isoformat(timespec="milliseconds")
    with conn:
        conn.execute(
            """
            INSERT INTO chat_typing (device_id, typing_until, updated_at) VALUES (?, ?, ?)
            ON CONFLICT(device_id) DO UPDATE SET
                typing_until = excluded.typing_until,
                updated_at = excluded.updated_at
            """,
            (device["id"], until, now),
        )
    await _manager.broadcast(
        {"type": "typing", "device_id": device["id"], "name": device["name"]},
        exclude_device_id=device["id"],
    )
    return {"ok": True}

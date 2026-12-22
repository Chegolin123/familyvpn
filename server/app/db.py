from __future__ import annotations

import ipaddress
import json
import sqlite3
from datetime import datetime, timezone
from pathlib import Path

from .config import Config

SCHEMA = """
CREATE TABLE IF NOT EXISTS settings (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    endpoint_host TEXT NOT NULL,
    endpoint_port INTEGER NOT NULL,
    dns1 TEXT NOT NULL DEFAULT '1.1.1.1',
    dns2 TEXT NOT NULL DEFAULT '1.0.0.1',
    mtu INTEGER NOT NULL DEFAULT 1280,
    persistent_keepalive INTEGER NOT NULL DEFAULT 15,
    server_pubkey TEXT NOT NULL DEFAULT '',
    awg_json TEXT NOT NULL DEFAULT '{}',
    allowed_ips_json TEXT NOT NULL DEFAULT '["0.0.0.0/0"]',
    subnet TEXT NOT NULL DEFAULT '10.10.9.0/24',
    rev INTEGER NOT NULL DEFAULT 1,
    updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS invites (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    code TEXT NOT NULL UNIQUE,
    label TEXT NOT NULL DEFAULT '',
    max_uses INTEGER NOT NULL DEFAULT 1,
    used_count INTEGER NOT NULL DEFAULT 0,
    revoked_at TEXT,
    created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS devices (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL,
    invite_id INTEGER REFERENCES invites(id),
    pubkey TEXT NOT NULL UNIQUE,
    psk TEXT NOT NULL,
    ip TEXT NOT NULL UNIQUE,
    token_hash TEXT NOT NULL UNIQUE,
    prev_token_hash TEXT,
    prev_token_until TEXT,
    revoked_at TEXT,
    created_at TEXT NOT NULL,
    last_seen_at TEXT
);

CREATE TABLE IF NOT EXISTS events (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    ts TEXT NOT NULL,
    kind TEXT NOT NULL,
    detail TEXT NOT NULL DEFAULT ''
);

CREATE TABLE IF NOT EXISTS chat_messages (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    device_id INTEGER NOT NULL REFERENCES devices(id),
    author_name TEXT NOT NULL,
    text TEXT NOT NULL DEFAULT '',
    reply_to_id INTEGER REFERENCES chat_messages(id),
    edited_at TEXT,
    deleted_at TEXT,
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_chat_messages_updated ON chat_messages(updated_at);

CREATE TABLE IF NOT EXISTS chat_reactions (
    message_id INTEGER NOT NULL REFERENCES chat_messages(id) ON DELETE CASCADE,
    device_id INTEGER NOT NULL REFERENCES devices(id),
    emoji TEXT NOT NULL,
    created_at TEXT NOT NULL,
    PRIMARY KEY (message_id, device_id, emoji)
);

CREATE TABLE IF NOT EXISTS chat_reads (
    device_id INTEGER PRIMARY KEY REFERENCES devices(id),
    last_read_id INTEGER NOT NULL DEFAULT 0,
    updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS chat_typing (
    device_id INTEGER PRIMARY KEY REFERENCES devices(id),
    typing_until TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
"""


def utcnow() -> str:
    return datetime.now(timezone.utc).isoformat(timespec="seconds")


def connect(db_path: str) -> sqlite3.Connection:
    Path(db_path).parent.mkdir(parents=True, exist_ok=True)
    # check_same_thread=False: FastAPI выполняет sync-dependency и обработчик
    # в разных потоках пула; соединение своё на каждый запрос и живёт один запрос.
    conn = sqlite3.connect(db_path, timeout=10, check_same_thread=False)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA foreign_keys = ON")
    conn.execute("PRAGMA journal_mode = WAL")
    return conn


def init_db(cfg: Config) -> None:
    conn = connect(cfg.db_path)
    try:
        with conn:
            conn.executescript(SCHEMA)
            # Миграция существующих БД: CREATE TABLE IF NOT EXISTS не добавляет колонки.
            columns = {r[1] for r in conn.execute("PRAGMA table_info(settings)")}
            if "persistent_keepalive" not in columns:
                conn.execute(
                    "ALTER TABLE settings ADD COLUMN persistent_keepalive INTEGER NOT NULL DEFAULT 15"
                )
            dev_columns = {r[1] for r in conn.execute("PRAGMA table_info(devices)")}
            if "prev_token_hash" not in dev_columns:
                conn.execute("ALTER TABLE devices ADD COLUMN prev_token_hash TEXT")
            if "prev_token_until" not in dev_columns:
                conn.execute("ALTER TABLE devices ADD COLUMN prev_token_until TEXT")
            row = conn.execute("SELECT id FROM settings WHERE id = 1").fetchone()
            if row is None:
                conn.execute(
                    "INSERT INTO settings (id, endpoint_host, endpoint_port, dns1, dns2, mtu, "
                    "persistent_keepalive, server_pubkey, awg_json, allowed_ips_json, subnet, rev, updated_at) "
                    "VALUES (1, ?, ?, '1.1.1.1', '1.0.0.1', 1280, 15, ?, '{}', ?, ?, 1, ?)",
                    (
                        cfg.endpoint_host,
                        cfg.endpoint_port,
                        cfg.server_pubkey,
                        json.dumps(["0.0.0.0/0"]),
                        cfg.subnet,
                        utcnow(),
                    ),
                )
    finally:
        conn.close()


def get_settings(conn: sqlite3.Connection) -> sqlite3.Row:
    row = conn.execute("SELECT * FROM settings WHERE id = 1").fetchone()
    if row is None:  # pragma: no cover - init_db всегда создаёт строку
        raise RuntimeError("settings row is missing")
    return row


def settings_network(row: sqlite3.Row) -> dict:
    dns = [x for x in (row["dns1"], row["dns2"]) if x]
    return {
        "endpoint_host": row["endpoint_host"],
        "endpoint_port": row["endpoint_port"],
        "server_pubkey": row["server_pubkey"],
        "dns": dns,
        "mtu": row["mtu"],
        "persistent_keepalive": (
            row["persistent_keepalive"] if "persistent_keepalive" in row.keys() else 15
        ),
        "allowed_ips": json.loads(row["allowed_ips_json"]),
        "awg": json.loads(row["awg_json"]),
    }


def bump_rev(conn: sqlite3.Connection) -> int:
    conn.execute("UPDATE settings SET rev = rev + 1, updated_at = ? WHERE id = 1", (utcnow(),))
    row = conn.execute("SELECT rev FROM settings WHERE id = 1").fetchone()
    return int(row["rev"])


def add_event(conn: sqlite3.Connection, kind: str, detail: str = "") -> None:
    conn.execute("INSERT INTO events (ts, kind, detail) VALUES (?, ?, ?)", (utcnow(), kind, detail))


def list_devices(conn: sqlite3.Connection) -> list[sqlite3.Row]:
    return conn.execute("SELECT * FROM devices ORDER BY id").fetchall()


def get_device(conn: sqlite3.Connection, device_id: int) -> sqlite3.Row | None:
    return conn.execute("SELECT * FROM devices WHERE id = ?", (device_id,)).fetchone()


def find_device_by_token(conn: sqlite3.Connection, token_hash: str) -> sqlite3.Row | None:
    """Устройство по хэшу токена: сначала текущий, затем предыдущий в пределах grace-периода ротации."""
    if not token_hash:
        return None
    row = conn.execute(
        "SELECT * FROM devices WHERE token_hash = ?", (token_hash,)
    ).fetchone()
    if row is not None:
        return row
    row = conn.execute(
        "SELECT * FROM devices WHERE prev_token_hash = ? AND prev_token_until > ?",
        (token_hash, utcnow()),
    ).fetchone()
    return row


def delete_device(conn: sqlite3.Connection, device_id: int) -> None:
    """Полное удаление устройства вместе с его историей чата (вызывать внутри транзакции)."""
    conn.execute("DELETE FROM chat_reactions WHERE device_id = ?", (device_id,))
    conn.execute("DELETE FROM chat_reads WHERE device_id = ?", (device_id,))
    conn.execute("DELETE FROM chat_typing WHERE device_id = ?", (device_id,))
    conn.execute("DELETE FROM chat_messages WHERE device_id = ?", (device_id,))
    conn.execute("DELETE FROM devices WHERE id = ?", (device_id,))


def list_invites(conn: sqlite3.Connection) -> list[sqlite3.Row]:
    return conn.execute("SELECT * FROM invites ORDER BY id DESC").fetchall()


def get_invite(conn: sqlite3.Connection, invite_id: int) -> sqlite3.Row | None:
    return conn.execute("SELECT * FROM invites WHERE id = ?", (invite_id,)).fetchone()


def list_events(conn: sqlite3.Connection, limit: int = 40) -> list[sqlite3.Row]:
    return conn.execute("SELECT * FROM events ORDER BY id DESC LIMIT ?", (limit,)).fetchall()


def allocate_ip(conn: sqlite3.Connection, subnet: str, exclude_id: int | None = None) -> str:
    """Выдаёт первый свободный адрес из подсети, начиная с .2 (сервер — .1)."""
    net = ipaddress.ip_network(subnet, strict=False)
    if not isinstance(net, ipaddress.IPv4Network):
        raise ValueError("subnet must be IPv4")
    hosts = list(net.hosts())
    if len(hosts) < 3:
        raise ValueError("subnet is too small")
    used = {
        row["ip"]
        for row in conn.execute("SELECT ip FROM devices WHERE id != ?", (exclude_id or -1,))
    }
    for host in hosts[1:]:
        if str(host) not in used:
            return str(host)
    raise RuntimeError("no free addresses in subnet")

from __future__ import annotations

import json
import os
import sqlite3
import uuid
from pathlib import Path

from . import db


def build_peers_payload(conn: sqlite3.Connection) -> dict:
    """Желаемое состояние пиров для familyvpn-awg-sync (host-скрипт на NL-VPS)."""
    settings = db.get_settings(conn)
    peers = []
    for row in conn.execute(
        "SELECT id, name, pubkey, psk, ip FROM devices WHERE revoked_at IS NULL ORDER BY id"
    ):
        peers.append(
            {
                "id": row["id"],
                "name": row["name"],
                "pubkey": row["pubkey"],
                "psk": row["psk"],
                "allowed_ip": f"{row['ip']}/32",
            }
        )
    return {
        "generated_at": db.utcnow(),
        "interface": {
            "endpoint_host": settings["endpoint_host"],
            "endpoint_port": settings["endpoint_port"],
            "subnet": settings["subnet"],
            "server_pubkey": settings["server_pubkey"],
            "mtu": settings["mtu"] if "mtu" in settings.keys() else 1280,
            "persistent_keepalive": (
                settings["persistent_keepalive"]
                if "persistent_keepalive" in settings.keys()
                else 15
            ),
            "awg": json.loads(settings["awg_json"]),
        },
        "peers": peers,
    }


def write_peers(conn: sqlite3.Connection, shared_dir: str) -> dict:
    """Записать peers.json атомарно. Вызывать ПОСЛЕ коммита транзакции БД:
    иначе файл может разойтись с базой при откате/падении между replace и commit."""
    payload = build_peers_payload(conn)
    directory = Path(shared_dir)
    directory.mkdir(parents=True, exist_ok=True)
    target = directory / "peers.json"
    tmp = directory / f"peers.json.tmp-{os.getpid()}-{uuid.uuid4().hex}"
    with open(tmp, "w", encoding="utf-8") as fh:
        fh.write(json.dumps(payload, ensure_ascii=False, indent=1))
        fh.flush()
        os.fsync(fh.fileno())
    try:
        os.chmod(tmp, 0o600)
    except OSError:  # pragma: no cover - Windows
        pass
    os.replace(tmp, target)
    try:  # fsync каталога — чтобы replace пережил сбой питания (на Windows недоступно)
        dir_fd = os.open(directory, os.O_DIRECTORY)
        try:
            os.fsync(dir_fd)
        finally:
            os.close(dir_fd)
    except (OSError, AttributeError):
        pass
    return payload


def read_status(shared_dir: str) -> dict:
    """Статус handshake/трафика, который пишет timer на хосте (может отсутствовать)."""
    path = Path(shared_dir) / "status.json"
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return {"updated_at": None, "peers": {}}

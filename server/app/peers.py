from __future__ import annotations

import json
import os
import sqlite3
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
            "awg": json.loads(settings["awg_json"]),
        },
        "peers": peers,
    }


def write_peers(conn: sqlite3.Connection, shared_dir: str) -> dict:
    payload = build_peers_payload(conn)
    directory = Path(shared_dir)
    directory.mkdir(parents=True, exist_ok=True)
    target = directory / "peers.json"
    tmp = directory / "peers.json.tmp"
    tmp.write_text(json.dumps(payload, ensure_ascii=False, indent=1), encoding="utf-8")
    try:
        os.chmod(tmp, 0o600)
    except OSError:  # pragma: no cover - Windows
        pass
    os.replace(tmp, target)
    return payload


def read_status(shared_dir: str) -> dict:
    """Статус handshake/трафика, который пишет timer на хосте (может отсутствовать)."""
    path = Path(shared_dir) / "status.json"
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return {"updated_at": None, "peers": {}}

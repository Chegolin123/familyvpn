from __future__ import annotations

import os
import secrets
from dataclasses import dataclass


@dataclass(frozen=True)
class Config:
    """Все настройки сервиса берутся из окружения.

    Значения по умолчанию рассчитаны на боевой NL-VPS (familyvpn-awg).
    """

    db_path: str
    shared_dir: str
    admin_password: str
    secret_key: str
    public_url: str
    server_pubkey: str = ""
    endpoint_host: str = "31.76.78.218"
    endpoint_port: int = 27400
    subnet: str = "10.10.9.0/24"
    base_path: str = ""

    @classmethod
    def from_env(cls) -> "Config":
        return cls(
            db_path=os.environ.get("FAMILYVPN_DB", "data/familyvpn.db"),
            shared_dir=os.environ.get("FAMILYVPN_SHARED_DIR", "data/shared"),
            admin_password=os.environ.get("FAMILYVPN_ADMIN_PASSWORD", ""),
            secret_key=os.environ.get("FAMILYVPN_SECRET_KEY") or secrets.token_hex(32),
            public_url=os.environ.get("FAMILYVPN_PUBLIC_URL", "https://nl.nexgate.ru").rstrip("/"),
            server_pubkey=os.environ.get("FAMILYVPN_SERVER_PUBKEY", ""),
            endpoint_host=os.environ.get("FAMILYVPN_ENDPOINT_HOST", "31.76.78.218"),
            endpoint_port=int(os.environ.get("FAMILYVPN_ENDPOINT_PORT", "27400")),
            subnet=os.environ.get("FAMILYVPN_SUBNET", "10.10.9.0/24"),
            base_path=os.environ.get("FAMILYVPN_BASE_PATH", "").rstrip("/"),
        )

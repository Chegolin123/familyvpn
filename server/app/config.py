from __future__ import annotations

import os
import secrets
from dataclasses import dataclass

DEFAULT_APK_URL = (
    "https://github.com/Chegolin123/familyvpn/releases/latest/download/familyvpn.apk"
)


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
    # В проде (Config.from_env) включено: cookie только по HTTPS и сессия на 8 часов.
    # В тестах Config(...) создаётся напрямую по http, поэтому значение по умолчанию False.
    cookie_https_only: bool = False
    session_max_age: int = 8 * 3600
    # Кнопка «Скачать приложение» на странице приглашения.
    apk_url: str = DEFAULT_APK_URL
    # Пароль приложения для enroll (первичная регистрация устройства).
    # Дефолт задан владельцем явно; в проде переопределяется env FAMILYVPN_ENROLL_PASSWORD.
    enroll_password: str = "454545"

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
            cookie_https_only=os.environ.get("FAMILYVPN_COOKIE_HTTPS_ONLY", "1")
            .strip()
            .lower()
            not in ("0", "false", "no", "off"),
            session_max_age=int(os.environ.get("FAMILYVPN_SESSION_MAX_AGE", str(8 * 3600))),
            apk_url=os.environ.get("FAMILYVPN_APK_URL", DEFAULT_APK_URL),
            enroll_password=os.environ.get("FAMILYVPN_ENROLL_PASSWORD") or "454545",
        )

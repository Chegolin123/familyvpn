from __future__ import annotations

import base64
import hashlib
import ipaddress
import re
import secrets

INVITE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
# Токен пригласительной ссылки: 20 символов (~100 бит). Старые 8-символьные коды
# по-прежнему принимаются (normalize_code), просто для новых приглашений не создаются.
INVITE_TOKEN_LENGTH = 20

AWG_NUMERIC = ("Jc", "Jmin", "Jmax", "S1", "S2", "S3", "S4")
AWG_STRING = (
    "H1",
    "H2",
    "H3",
    "H4",
    "I1",
    "I2",
    "I3",
    "I4",
    "I5",
    "HeaderProtectionKey",
    "ContentPaddingAddition",
    "RekeyAfterTime",
    "RekeyTimeout",
    "RejectAfterTime",
    "KeepaliveTimeout",
    "MaxHandshakeAttempts",
)
AWG_BOOL = ("RandomTrailers", "DisableCookies")
AWG_KEYS = AWG_NUMERIC + AWG_STRING + AWG_BOOL


def normalize_code(raw: str) -> str:
    return re.sub(r"[^A-Z0-9]", "", (raw or "").upper())


def format_code(code: str) -> str:
    code = normalize_code(code)
    if len(code) == 8:
        return f"{code[:4]}-{code[4:]}"
    return code


def generate_invite_code() -> str:
    """Токен для ссылки-приглашения: 20 символов A-Z/2-9 (без похожих I/O/0/1)."""
    return "".join(secrets.choice(INVITE_ALPHABET) for _ in range(INVITE_TOKEN_LENGTH))


def generate_token() -> str:
    return secrets.token_urlsafe(32)


def hash_token(token: str) -> str:
    return hashlib.sha256(token.encode("utf-8")).hexdigest()


def generate_psk() -> str:
    return base64.b64encode(secrets.token_bytes(32)).decode("ascii")


def validate_pubkey(value: str) -> str:
    if not isinstance(value, str):
        raise ValueError("pubkey must be a string")
    try:
        raw = base64.b64decode(value.strip(), validate=True)
    except Exception:
        raise ValueError("pubkey must be base64-encoded")
    if len(raw) != 32:
        raise ValueError("pubkey must be exactly 32 bytes")
    return base64.b64encode(raw).decode("ascii")


def parse_allowed_ips(text: str) -> list[str]:
    parts = [p for p in re.split(r"[\s,]+", (text or "").strip()) if p]
    if not parts:
        raise ValueError("список разрешённых сетей пуст")
    if len(parts) > 20000:
        raise ValueError("слишком много сетей (максимум 20000)")
    out: list[str] = []
    seen: set[str] = set()
    for part in parts:
        try:
            net = ipaddress.ip_network(part, strict=False)
        except ValueError:
            raise ValueError(f"некорректная сеть: {part}")
        s = str(net)
        if s not in seen:
            seen.add(s)
            out.append(s)
    return out


def validate_endpoint_host(value: str) -> str:
    host = (value or "").strip()
    if not host or len(host) > 253 or re.search(r"[\s;\"'<>]", host):
        raise ValueError("некорректный адрес сервера (endpoint host)")
    return host


def validate_subnet(value: str) -> str:
    try:
        net = ipaddress.ip_network((value or "").strip(), strict=False)
    except ValueError:
        raise ValueError("некорректная подсеть")
    if not isinstance(net, ipaddress.IPv4Network):
        raise ValueError("подсеть должна быть IPv4")
    if net.num_addresses < 8:
        raise ValueError("подсеть слишком маленькая")
    return str(net)


def clean_awg(data: dict) -> dict:
    out: dict = {}
    for key in AWG_NUMERIC:
        value = data.get(key)
        if value is None or str(value).strip() == "":
            continue
        try:
            num = int(str(value).strip())
        except ValueError:
            raise ValueError(f"{key}: ожидается целое число")
        if num < 0 or num > 2**31 - 1:
            raise ValueError(f"{key}: значение вне диапазона")
        out[key] = num
    for key in AWG_STRING:
        value = data.get(key)
        if value is None:
            continue
        text = str(value).strip()
        if not text:
            continue
        if any(ord(ch) < 32 or ord(ch) == 127 for ch in text):
            raise ValueError(f"{key}: недопустимые управляющие символы")
        if key in ("H1", "H2", "H3", "H4", "I1", "I2", "I3", "I4", "I5"):
            if len(text) > 4096:
                raise ValueError(f"{key}: слишком длинное значение")
        elif len(text) > 256:
            raise ValueError(f"{key}: слишком длинное значение")
        out[key] = text
    hpk = out.get("HeaderProtectionKey")
    if hpk:
        # В INI/JSON-конфиге AmneziaWG 3.1 ключ — Base64 (44 символа, 32 байта).
        # Для удобства принимаем и hex-запись (64 символа) и приводим к Base64.
        if re.fullmatch(r"[0-9a-fA-F]{64}", hpk):
            out["HeaderProtectionKey"] = base64.b64encode(bytes.fromhex(hpk)).decode("ascii")
        else:
            try:
                raw = base64.b64decode(hpk, validate=True)
            except Exception:
                raise ValueError("HeaderProtectionKey: ожидается Base64 (44 символа) или hex (64)")
            if len(raw) != 32:
                raise ValueError("HeaderProtectionKey: ключ должен быть 32 байта")
            out["HeaderProtectionKey"] = base64.b64encode(raw).decode("ascii")
    for key in AWG_BOOL:
        value = data.get(key)
        if value is None:
            continue
        if isinstance(value, bool):
            out[key] = value
        else:
            out[key] = str(value).strip().lower() in ("1", "true", "on", "yes", "t")
    return out

#!/bin/sh
# Запуск AmneziaWG 3.1 внутри контейнера familyvpn-awg.
# Образ: amneziavpn/amneziawg-go:3.1.20260828 (awg, awg-quick, iptables внутри).
# Конфиг монтируется в /opt/amnezia/awg/awg0.conf (его генерирует familyvpn-awg-sync).
set -u

CONF=/opt/amnezia/awg/awg0.conf
echo "[familyvpn-awg] start $(date -u +%FT%TZ 2>/dev/null || echo now)"

awg-quick down "$CONF" 2>/dev/null || true
if [ -f "$CONF" ]; then
    awg-quick up "$CONF" || echo "[familyvpn-awg] awg-quick up failed (проверьте awg0.conf)"
else
    echo "[familyvpn-awg] $CONF отсутствует — контейнер ждёт конфиг"
fi

# Базовые правила для туннельного интерфейса (NAT/forward описаны в PostUp awg0.conf).
iptables -A INPUT -i awg0 -j ACCEPT 2>/dev/null || true
iptables -A FORWARD -i awg0 -j ACCEPT 2>/dev/null || true
iptables -A OUTPUT -o awg0 -j ACCEPT 2>/dev/null || true
iptables -A FORWARD -m state --state ESTABLISHED,RELATED -j ACCEPT 2>/dev/null || true

exec tail -f /dev/null

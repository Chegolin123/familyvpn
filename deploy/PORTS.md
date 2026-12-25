# FamilyVPN / смежные сервисы NL-VPS — карта портов

Обновлено: 25.12.2026. Это единственный источник правды по портам хоста.
Новый сервис на хосте — сначала строка сюда.

| Порт | Протокол | Сервис | Кто владелец | Примечание |
|---|---|---|---|---|
| 443 (31.76.78.218) | TCP | nginx DNAT -> 127.0.0.1:8443 | NL firewall | правило #1 PREROUTING nat |
| 443 (144.31.207.192) | TCP | mtproto-proxy-443 (telemt) | FamilyVPN стек | бинд на конкретный IP, НЕ wildcard |
| 443 (100.84.218.66 TS-IP) | TCP | tailscaled | Tailscale | wildcard-бинды на 443 с ним конфликтуют |
| 80 | TCP | nginx redirect | NL nginx | |
| 8443 | TCP | nginx vhosts (familyvpn-nl и др.) | NL nginx | API: nl.nexgate.ru:8443 |
| 8093 | TCP | familyvpn-api (только 127.0.0.1) | FamilyVPN | за nginx, наружу не публикуется |
| 2053 | TCP | amnezia-xray (контейнер) | xray стек | docker-proxy |
| 2057-2058 | TCP | amnezia-xray (контейнер) | xray стек | docker-proxy; клиент Коренёво x2057 -> 2057 |
| 2059 | TCP | singbox-rl (хост, pid sing-box) | Reality main | handshake www.apple.com |
| 27378 | UDP | amnezia-awg4 (контейнер, AmneziaWG) | Dedinovo/FamilyVPN | публичный вход awg4; в него же сливается REDIRECT 20000-29999 |
| 20000-27399 | UDP | REDIRECT -> 27378 (dedinovo-port-redirect) | Dedinovo | маскировка порта |
| 27401-29999 | UDP | REDIRECT -> 27378 (dedinovo-port-redirect) | Dedinovo | |
| 27400 | UDP | familyvpn-awg старый (awg0) | FamilyVPN (legacy) | клиенты переехали на 27378; оставлен для отката, в REDIRECT не входит |

Правила:
- Новый UDP-порт в диапазоне 20000-29999 для любого сервиса = сначала исключить его из dedinovo REDIRECT (разбить диапазоны в /etc/systemd/system/dedinovo-port-redirect.service), иначе пакеты уйдут в awg4.
- TCP 443 на хосте занят трижды разными IP — новые бинды только на конкретные IP.
- Ревизия этого файла — git не нужен, правится вручную; копия лежит также в репозитории familyvpn (deploy/PORTS.md при следующем коммите).

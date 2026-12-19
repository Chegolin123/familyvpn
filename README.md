# FamilyVPN — семейный VPN (отдельный продукт)

Отдельный от Telegram-бота продукт: **Android-приложение** + собственный control-plane
(API + веб-админка) + отдельный серверный контейнер **AmneziaWG 3.1** на NL-VPS.

Владелец не рассылает `.conf`-файлы: приложение само получает профиль по
ссылке-приглашению, а владелец через веб-админку перевыпускает/отзывает устройства и
централизованно меняет профиль сети (например, список `AllowedIPs` — geo-split
обновляется у всех без переимпорта файлов). Приватные ключи устройств создаются
на телефоне и на сервер не уходят.

## Состав репозитория

```
android/                 Android-приложение (Kotlin, Jetpack Compose, minSdk 26)
  app/                   UI + Api/Store + VPN-менеджер + самообновление через GitHub Releases
  awgtunnel/             вендоренный :tunnel из amneziawg-android (Apache-2.0): GoBackend, Config, VpnService
  native/libwg-go/       JNI-обвязка и go.mod для сборки libwg-go.so (amneziawg-go v3.1.20260814, MIT)
  scripts/build-native.sh  сборка libwg-go.so (arm64-v8a, x86_64) через NDK clang + Go
  scripts/release.sh       выпуск версии: bump → git tag/push → assembleDebug → GitHub Release
  THIRD_PARTY_NOTICES.md   лицензии вендоренных компонентов
server/                  Control-plane: FastAPI + SQLite + Jinja2-админка
  app/                   api_v1 (enroll/profile), admin (веб-админка), pages (/invite/<токен>), peers (peers.json)
  tests/                 pytest: API, админка/CSRF, валидация AWG 3.1, синк пиров, ссылки-приглашения
  Dockerfile, requirements*.txt
deploy/                  Артефакты NL-VPS
  docker-compose.yml     API-контейнер (127.0.0.1:8093)
  familyvpn-awg-sync     host-скрипт: peers.json → awg0.conf + awg syncconf
  familyvpn-awg-status   host-скрипт: awg show dump → shared/status.json (для админки)
  start-awg.sh           entrypoint контейнера familyvpn-awg
  systemd/               .path/.service/.timer
  nginx/                 vhost nl.nexgate.ru (80 ACME + 8443 ssl → 127.0.0.1:8093)
  seed-allowed-ips.json  geo-split AllowedIPs (3125 сетей) для первичного заполнения
```

## Архитектура

```
Приложение (Android)
  │ HTTPS, Bearer token:  POST /api/v1/enroll · GET /api/v1/profile (ETag/rev)
  ▼
familyvpn-api  (FastAPI + SQLite + веб-админка, Docker, 127.0.0.1:8093 за nginx: семья)
  │ /opt/familyvpn/shared/peers.json
  ▼
familyvpn-awg-sync (systemd .path) → awg syncconf → контейнер familyvpn-awg (AWG 3.1, :27400/udp, 10.10.9.0/24)
```

- **Боевые адреса:** API — `https://nl.nexgate.ru:8443`, админка — `https://nl.nexgate.ru:8443/admin`;
  VPN — `31.76.78.218:27400/udp`, подсеть `10.10.9.0/24` (сервер `.1`, клиенты с `.2`).
- **Модель данных (SQLite):** `invites` (ссылки-приглашения: 20-символьный токен), `devices` (имя, pubkey, psk, ip,
  sha256 токена), `settings` (endpoint/port/dns/mtu/subnet, `awg_json` — параметры AWG 3.1,
  `allowed_ips_json`, `rev`), `events` (журнал).
- **Enroll:** приложение генерирует X25519-пару локально, отправляет `{code, name, pubkey}` (в `code` —
  токен из ссылки-приглашения) → получает `{token, profile}`. Сервер хранит только `pubkey`, `psk`, `ip` и хэш токена.
- **Профиль:** `GET /api/v1/profile` с `Authorization: Bearer <token>` и `If-None-Match`
  (`ETag: "rev-N"`). При изменении любых настроек сети или перевыпуске `rev` растёт,
  приложение подтягивает профиль и перезапускает туннель с новым PSK/AllowedIPs.
- **Отзыв:** `revoked_at` у устройства → профиль отвечает `401 {"detail":"revoked"}`,
  пир удаляется из `peers.json` → `awg syncconf` без перезапуска контейнера.
- **Приглашение:** админка создаёт ссылку `https://nl.nexgate.ru:8443/invite/<токен>` (20 символов
  `A-Z2-9`) и показывает её с кнопкой копирования. Страница-лендинг предлагает «Открыть в приложении»
  (`vpnapp://enroll?code=<токен>`), «Скопировать ссылку» и «Скачать Family VPN (APK)» (последний
  GitHub Release). Приложение принимает deep link, https-ссылку `/invite/…` и вставку ссылки в поле
  «Ссылка-приглашение». Токен одноразовый (или до `max_uses`).

## Бэкенд: локально

```bash
cd server
python -m venv .venv
.venv/Scripts/python -m pip install -r requirements-dev.txt
.venv/Scripts/python -m pytest -q          # зелёный прогон
# запуск для отладки:
FAMILYVPN_ADMIN_PASSWORD=... .venv/Scripts/python -m uvicorn app.main:create_app --factory --port 8093
```

## Android: сборка

Требования: JDK 17, Android SDK (compileSdk 35, build-tools 35), Go ≥ 1.25, Android NDK r26b.

```bash
cd android
# один раз: собрать libwg-go.so для arm64-v8a и x86_64 → awgtunnel/src/main/jniLibs/
bash scripts/build-native.sh            # ANDROID_NDK_ROOT=/путь/к/ndk-r26b при необходимости

export JAVA_HOME="/c/Program Files/Eclipse Adoptium/jdk-17.0.20.8-hotspot"
./gradlew :app:assembleDebug :app:testDebugUnitTest :awgtunnel:testDebugUnitTest
# APK: app/build/outputs/apk/debug/app-debug.apk
```

Адрес API зашит в `BuildConfig.API_BASE_URL` (`https://nl.nexgate.ru:8443`); для отладки
на эмуляторе можно собрать с `-PapiBaseUrl=http://10.0.2.2:8093` (в debug разрешён cleartext).

### Выпуск и обновления (как в «Системе Алекс» / «Приёмке»)

```bash
cd android
./scripts/release.sh 1.0.0
```

Скрипт бампит `versionName`/`versionCode`, коммитит, ставит тег `v1.0.0`, пушит `main` и тег,
собирает APK и создаёт GitHub Release с ассетом **`familyvpn.apk`** в репозитории
`Chegolin123/familyvpn`. Приложение в `Настройки → Проверить обновления` (GitHub API
`/releases/latest`) скачивает APK и открывает системный установщик.

## Деплой на NL-VPS (`31.76.78.218` / tailnet `100.84.218.66`)

Развёрнуто и работает:

- `/opt/familyvpn/` — `api/` (FastAPI + Dockerfile + `.env` 600), `data/familyvpn.db`,
  `shared/peers.json`, `shared/status.json`, `awg/awg0.conf`, `awg/awg0.sync.conf`,
  `awg/server.key` (600), `awg/start.sh`.
- Контейнеры: `familyvpn-api` (`127.0.0.1:8093`), `familyvpn-awg`
  (`amneziavpn/amneziawg-go:3.1.20260828`, `0.0.0.0:27400/udp`, `10.10.9.0/24`, NAT/PostUp из конфига).
  Существующие `amnezia-awg4`, `amnezia-awg3` и бот не затронуты.
- `/usr/local/sbin/familyvpn-awg-sync`, `/usr/local/sbin/familyvpn-awg-status`;
  systemd: `familyvpn-awg-sync.path` (реакция на изменение `peers.json`),
  `familyvpn-awg-status.timer` (раз в минуту снимает `awg show awg0 dump`).
- Фаервол: `dedinovo-firewall.service`, drop-in
  `/etc/systemd/system/dedinovo-firewall.service.d/10-familyvpn.conf` (`Environment=EXTRA_UDP=27400`).
- nginx: `/etc/nginx/sites-enabled/familyvpn-nl` — ACME на 80, TLS 8443 → `127.0.0.1:8093`,
  сертификат `/etc/letsencrypt/live/nl.nexgate.ru` (автопродление certbot).
- Секреты: `/opt/familyvpn/api/.env` (600) — `FAMILYVPN_ADMIN_PASSWORD`, `FAMILYVPN_SECRET_KEY`,
  `FAMILYVPN_SERVER_PUBKEY`.

### Эксплуатация (быстрые проверки)

```bash
ssh root@100.84.218.66
docker ps --filter name=familyvpn
docker exec familyvpn-awg awg show                      # пиры, handshake
cat /opt/familyvpn/shared/status.json                   # статус для админки
cat /opt/familyvpn/shared/peers.json                    # желаемое состояние пиров
systemctl status familyvpn-awg-sync.path familyvpn-awg-status.timer
/usr/local/sbin/familyvpn-awg-sync                      # применить peers.json вручную
curl -s https://nl.nexgate.ru:8443/api/v1/health
```

Логи API: `docker logs familyvpn-api -f`; пересборка после изменения `server/`:
скопировать `server/` в `/opt/familyvpn/api/` и `cd /opt/familyvpn && docker compose up -d --build`.

### Важно при смене параметров сети

- `AllowedIPs`/DNS/MTU/endpoint/обфускация меняются в админке (`/admin/network`):
  приложение подтянет профиль при следующем обновлении/подключении.
- Смена **интерфейсных** AWG-параметров (`Jc…DisableCookies`, `ListenPort`) применяется
  скриптом синка и `awg syncconf`; если демон не принимает изменение интерфейсных полей
  на лету, перезапустите `docker restart familyvpn-awg` (конфиг уже актуальный).
- `server.key` сервера хранится только на NL в `/opt/familyvpn/awg/server.key` (600) и
  в резервных копиях; клиентские приватные ключи на сервере отсутствуют.

## Безопасность

- Приватные ключи X25519 генерируются на устройстве; в SharedPreferences приложения
  хранятся только токен, ключ и профиль (app-private песочница).
- Токен устройства хранится на сервере как sha256; в ответе админки и БД PSK не показывается.
- Админка: пароль из env, подписанная сессия, CSRF-токен в каждой форме.
- API ограничивает перебор токенов приглашений (30 попыток / 5 мин на IP).
- В `release`-сборке приложения cleartext-трафик выключен, если `API_BASE_URL` — `https://`.
- Внешние порты: 27400/udp (VPN) и nginx 8443 (API/админка); API-порт 8093 слушает только localhost.

## Вне рамок текущего этапа

- iOS (SwiftUI + NetworkExtension + amneziawg-apple ≥ 3.1.4; нужен Apple Developer Program).
- Подписки/оплаты/сроки, несколько нод, RuStore/Google Play.
- Интеграция с Telegram-ботом — намеренно отсутствует.

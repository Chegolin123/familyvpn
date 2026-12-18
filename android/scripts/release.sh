#!/usr/bin/env bash
# release.sh — выпуск новой версии FamilyVPN (та же схема, что в alex-system-app / priemka-android).
#
# Использование:
#   ./scripts/release.sh 1.0.0
#
# Что делает:
#   1. Бампит versionName/versionCode в app/build.gradle.kts
#   2. Коммитит и тегает (v1.0.0), пушит main + тег
#   3. Собирает debug APK
#   4. Создаёт GitHub Release с ассетом "familyvpn.apk"
#      → приложение проверяет последний релиз и предлагает обновиться.
#
# Требования: JDK 17, Android SDK, git с доступом к origin, gh CLI.

set -euo pipefail

VERSION="${1:-}"
if [[ -z "$VERSION" ]]; then
    echo "Укажите версию: ./scripts/release.sh 1.0.0"
    exit 1
fi

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

echo "==> Релиз FamilyVPN v$VERSION"

MAJOR="$(echo "$VERSION" | cut -d. -f1)"
MINOR="$(echo "$VERSION" | cut -d. -f2)"
PATCH="$(echo "$VERSION" | cut -d. -f3)"
CODE=$(( MAJOR * 10000 + MINOR * 100 + PATCH ))

GRADLE="$ROOT/app/build.gradle.kts"
python - "$GRADLE" "$CODE" "$VERSION" <<'PY'
import re
import sys

path, code, version = sys.argv[1], sys.argv[2], sys.argv[3]
text = open(path, encoding="utf-8").read()
text = re.sub(r"versionCode = \d+", "versionCode = " + code, text)
text = re.sub(r'versionName = "[^"]+"', 'versionName = "' + version + '"', text)
open(path, "w", encoding="utf-8").write(text)
PY
echo "✓ versionName=$VERSION versionCode=$CODE"

git add -A
git commit -m "Release v$VERSION" || echo "(нечего коммитить)"
git tag "v$VERSION" 2>/dev/null || true
git push origin main
git push origin "v$VERSION"
echo "✓ Запушено v$VERSION"

export JAVA_HOME="${JAVA_HOME:-/c/Program Files/Eclipse Adoptium/jdk-17.0.20.8-hotspot}"
export ANDROID_HOME="${ANDROID_HOME:-$LOCALAPPDATA/Android/Sdk}"

echo "==> Сборка APK..."
if [[ -x "$ROOT/gradlew" ]]; then
    "$ROOT/gradlew" :app:assembleDebug --no-daemon -q
else
    ./gradlew.bat :app:assembleDebug --no-daemon -q
fi
APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
[[ -f "$APK" ]] || { echo "APK не собрался"; exit 1; }

# GitHub берёт имя ассета из имени файла, а приложение ждёт familyvpn.apk.
UPLOAD="$ROOT/build/familyvpn.apk"
mkdir -p "$ROOT/build"
cp "$APK" "$UPLOAD"
echo "✓ APK готов: $(du -h "$APK" | cut -f1)"

echo "==> Публикация GitHub Release..."
gh release create "v$VERSION" "$UPLOAD" \
    --title "FamilyVPN v$VERSION" \
    --notes "Релиз v$VERSION. Обновление доступно из приложения (Настройки → Проверить обновления)."

echo ""
echo "Готово! v$VERSION опубликован."

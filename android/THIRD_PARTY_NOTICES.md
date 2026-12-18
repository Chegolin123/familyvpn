# Сторонние компоненты FamilyVPN (Android)

В приложении используются следующие открытые компоненты:

## AmneziaWG Android (`amnezia-vpn/amneziawg-android`)

- Лицензия: **Apache License 2.0** (текст: `licenses/amneziawg-android-COPYING.txt`).
- Что взято: Java-исходники модуля `:tunnel` (`awgtunnel/src/main/java/org/amnezia/awg/**`),
  JNI-обвязка и Go-сборка (`native/libwg-go/jni.c`, `api-android.go`, `go.mod`, `go.sum`),
  декларация `GoBackend$VpnService` (`awgtunnel/src/main/AndroidManifest.xml`), а также
  тесты парсера конфигурации (`ConfigTest`, ресурсы `awgtunnel/src/test/resources`).
- Версия-источник: `amnezia-vpn/amneziawg-android` (master, коммит `ff15093`, 2026-09-21;
  Go-модуль `github.com/amnezia-vpn/amneziawg-go/v3 v3.1.20260814`).
- Изменения FamilyVPN в вендоренной копии:
  - убраны CMake-цели `libwg.so` и `libwg-quick.so` (GPL-2.0 компоненты `amneziawg-tools`
    в продукт не входят); `libwg-go.so` собирается скриптом `scripts/build-native.sh`;
  - удалён устаревший тест `BadConfigExceptionTest.java` (в текущей upstream-версии кода
    `PersistentKeepalive` не валидируется как число, а пустой `Endpoint` даёт другой
    `Reason`; тест падал и не относится к FamilyVPN);
  - namespace Gradle-модуля изменён на `org.amnezia.awg.tunnel`, build-скрипт адаптирован
    под AGP 8.7.3 / compileSdk 35 / minSdk 26.

## amneziawg-go (`amnezia-vpn/amneziawg-go`, v3)

- Лицензия: **MIT** (текст: `licenses/amneziawg-go-LICENSE.txt`).
- Используется как Go-модуль `github.com/amnezia-vpn/amneziawg-go/v3 v3.1.20260814`
  при сборке `libwg-go.so`; протокол AmneziaWG 3.1 (Jc/Jmin/Jmax, S1–S4, H1–H4,
  I1–I5, HeaderProtectionKey, ContentPaddingAddition, RekeyAfterTime,
  RandomTrailers, DisableCookies).

## AndroidX / Kotlin / OkHttp / Jetpack Compose

- Лицензия: **Apache License 2.0** (подключаются из Google Maven / Maven Central).

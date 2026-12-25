# Rift

Быстрый и минималистичный кроссплатформенный VPN-клиент на базе **sing-box 1.14.9** для **Windows** и **Android**.

> **[Скачать последнюю версию (GitHub Releases)](https://github.com/MatveyHD-29/Rift/releases/latest)**
> - **Windows:** скачайте один файл **`Rift.exe`** и запустите — ядро `sing-box` уже встроено внутри (без `.zip` архивов).
> - **Android:** скачайте и установите **`Rift-android.apk`**.

- **Умная маршрутизация в JSON** — визуальные группы правил с привязкой к `DIRECT`, `PROXY`, `REJECT` или конкретному серверу, расширенный RU-пресет по умолчанию и запись доменов по требованию.
- **Защищённый DNS (DoH / DoT)** из коробки с защитой от DNS- и IPv6-утечек и блокировкой QUIC.
- **Защита от DPI:** 4-уровневый uTLS fingerprint, TLS Fragment, проверка реальной доступности сервера перед подключением и автоматический переход на запасной сервер (failover).
- **Единый формат резервных копий (`schemaVersion: 2`)** — перенос серверов, подписок, правил и настроек между Windows и Android в один клик.
- **Современный интерфейс:** графитовая тёмная и светлая темы (иконка автоматически подстраивается под тему), плавающие капсулы, интерактивный 3D-глобус (Natural Earth 110m), адаптация Android под раскладушки (1-в-1 с ПК), виджеты 4×2 с глобусом и живая плитка в шторке (Android), нативное окно WebView2 с тёмной шапкой и автозапуском (Windows).

---

## Поддерживаемые протоколы

| Протокол | Windows | Android | Поддерживаемые параметры |
|---|:---:|:---:|---|
| **VLESS** | ✅ | ✅ | TLS, **Reality**, XTLS Vision (`xtls-rprx-vision`), TCP, WS, gRPC, HTTPUpgrade, XHTTP |
| **AnyTLS** | ✅ | ✅ | TLS, SNI, ALPN, uTLS, TLS Fragment |
| **Hysteria 2** | ✅ | ✅ | QUIC, obfs (`salamander`), SNI, insecure, bandwidth |
| **VMess** | ✅ | ✅ | AEAD/auto, TLS, TCP, WS, gRPC, HTTP, Base64 JSON |
| **Trojan** | ✅ | ✅ | TLS, TCP, WS, gRPC |
| **Shadowsocks** | ✅ | ✅ | AEAD / 2022 шифры, SIP002 / Base64, UDP over TCP |
| **WireGuard** | ✅ | ✅ | `wg://` и `.conf` (Windows), IPv4/IPv6 CIDR, PSK, MTU, reserved |
| **TUIC** | ✅ | ✅ | v5, congestion control, UDP relay mode |
| **SOCKS5** | ✅ | ✅ | Логин/пароль, UDP over TCP |
| **HTTP / HTTPS** | ✅ | ✅ | Базовая авторизация, TLS |
| **JSON конфиги** | ✅ | ✅ | Прямой импорт sing-box outbound / полного sing-box JSON и Xray JSON |

---

## Защищённый DNS (DoH / DoT) и защита от утечек

Rift шифрует DNS-запросы, чтобы провайдер и локальные сети не могли перехватывать, подменять или блокировать резолвинг доменов:

- **Встроенные пресеты:**
  - `auto` — автоматический выбор защищённого DoH;
  - **DNS-over-HTTPS (DoH):** Cloudflare, Google, Quad9, AdGuard;
  - **DNS-over-TLS (DoT):** Cloudflare, Google;
  - `udp` — классический DNS (при необходимости для локальных сетей).
- **Разделение direct и remote DNS:** домены из правил `DIRECT` резолвятся напрямую (с автоматическим fallback на системный DNS), а весь проксируемый трафик — строго через удалённый DNS внутри VPN-туннеля (`detour: "proxy"`).
- **Защита IPv6 и QUIC:** мгновенный ответ `NOERROR` на `AAAA`, захват и блокировка утечек IPv6 в TUN-режиме (Windows и Android), блокировка `udp/443` и `quic`, а также `strictRoute` с сохранением доступа к локальной сети и роутеру.

---

## Основные возможности

- **Маршрутизация:**
  - Режимы: *По правилам* и *Всё через VPN*.
  - Визуальные группы правил в JSON (`routing.defaultPolicy` + `routing.groups[]`), пресеты **RU** (госсектор, банки, маркетплейсы и сервисы напрямую без конфликтов с Google), **AI**, **Реклама**, поддержка `DOMAIN`, `DOMAIN-SUFFIX`, `DOMAIN-KEYWORD`, `IP-CIDR`, `GEOSITE`, `GEOIP`, `IP-ASN`, `PROCESS-NAME`.
  - **Запись доменов по требованию:** не тратит ресурсы в фоне и запускается только по кнопке «Старт».
  - **Split Tunneling (Android):** выбор приложений в обход VPN или только через VPN.
- **Серверы и подписки:**
  - Вставка ссылок, подписок и JSON-конфигов из буфера обмена в один клик на Windows и Android.
  - Запасной сервер (автопереключение при сбое основного), реальный URL-test пинг и проверка доступности до подключения.
  - Сохранение пользовательских имён серверов при обновлении подписки и автообновление по расписанию.
- **Перенос и бэкапы (`schemaVersion: 2`):**
  - Единый файл `rift-backup.json` переносит серверы, подписки, правила и настройки между Windows и Android.
- **Автообновление:** встроенная проверка новых релизов через [GitHub Releases](https://github.com/MatveyHD-29/Rift/releases) с проверкой SHA-256 (`SHA256SUMS.txt`).

---

## Версионирование

В проекте используется 4-компонентная схема **`A.B.C.D`** (актуальный релиз: **[`v1.0.0.0`](https://github.com/MatveyHD-29/Rift/releases/tag/v1.0.0.0)**):
- **`A`** — глобальная версия;
- **`B`** — большие функциональные обновления;
- **`C`** — средние и малые улучшения;
- **`D`** — мелкие исправления и багфиксы.

---

## Структура репозитория

```text
windows/    # Клиент для Windows: Go backend + WebView2 + embedded UI + sing-box
android/    # Клиент для Android: Kotlin + Jetpack Compose + VpnService + sing-box + hev-socks5-tunnel
```

## Сборка и тесты

### Windows
```powershell
cd windows
go test ./...

# Однофайловая сборка со встроенным sing-box.exe
New-Item -ItemType Directory -Force -Path bundledata,dist | Out-Null
Compress-Archive -Path sing-box.exe -DestinationPath bundledata\runtime.zip -Force
go build -tags standalone -ldflags="-s -w -H=windowsgui" -o dist\Rift.exe .
```

### Android
```powershell
cd android
.\gradlew.bat testDebugUnitTest assembleRelease
```
Параметры подписи релиза задаются через gitignored `android/local.properties` (`signing.storeFile`, `signing.storePassword`, `signing.keyAlias`, `signing.keyPassword`) или переменные окружения `RIFT_STORE_*` / `RIFT_KEY_*`.

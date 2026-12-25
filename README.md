# Rift

Быстрый и минималистичный кроссплатформенный VPN/прокси-клиент на базе **sing-box** для **Windows** и **Android**.

- **Умная маршрутизация в JSON** — визуальные группы правил с привязкой к `DIRECT`, `PROXY`, `REJECT` или конкретному серверу, выбор правила по умолчанию и запись доменов в реальном времени.
- **Защищённый DNS (DoH / DoT)** из коробки с защитой от DNS-утечек и подмены.
- **Единый формат резервных копий (`schemaVersion: 2`)** — перенос серверов, подписок, правил и настроек между Windows и Android в один клик.
- **Современный интерфейс**: светлая и тёмная темы, интерактивный 3D-глобус (Natural Earth 110m), 4 стиля иконки (Dark / Light / Blue / Metal), виджеты и плитка Quick Settings (Android), нативное окно WebView2 и трей (Windows).

---

## Поддерживаемые протоколы

| Протокол | Windows | Android | Поддерживаемые параметры |
|---|:---:|:---:|---|
| **VLESS** | ✅ | ✅ | TLS, **Reality**, XTLS Vision (`xtls-rprx-vision`), TCP, WS, gRPC, HTTPUpgrade, XHTTP |
| **VMess** | ✅ | ✅ | AEAD/auto, TLS, TCP, WS, gRPC, HTTP, Base64 JSON |
| **Trojan** | ✅ | ✅ | TLS, TCP, WS, gRPC |
| **Shadowsocks** | ✅ | ✅ | AEAD / 2022 шифры, SIP002 / Base64, UDP over TCP |
| **Hysteria 2** | ✅ | ✅ | QUIC, obfs (`salamander`), SNI, insecure, bandwidth |
| **WireGuard** | ✅ | ✅ | `wg://` и `.conf` (Windows), IPv4/IPv6 CIDR, PSK, MTU, reserved |
| **HTTP / HTTPS** | ✅ | ✅ | Базовая авторизация, TLS |
| **SOCKS5** | ✅ | ✅ | Логин/пароль, UDP over TCP |
| **NaiveProxy** | ✅ | ✅ | HTTPS / QUIC (`naive://`, `naive+https://`, `naive+quic://`) |
| **TUIC** | ✅ | ✅ | v5, congestion control, UDP relay mode |
| **AnyTLS** | ✅ | ✅ | TLS, SNI, ALPN, uTLS, TLS Fragment |
| **Xray JSON** | ✅ | ✅ | Автоконвертация массивов outbound-конфигов Xray в `sing-box` |

---

## Защищённый DNS (DoH / DoT)

Rift шифрует DNS-запросы, чтобы провайдер и локальные сети не могли перехватывать, подменять или блокировать резолвинг доменов:

- **Встроенные пресеты:**
  - `auto` — автоматический выбор защищённого DoH/DoT;
  - **DNS-over-HTTPS (DoH):** Cloudflare, Google, Quad9, AdGuard;
  - **DNS-over-TLS (DoT):** Cloudflare, Google;
  - `udp` — классический DNS (при необходимости для локальных сетей).
- **Разделение direct и remote DNS:** домены из правил `DIRECT` резолвятся напрямую через защищённый прямой DNS, а проксируемый трафик — через удалённый DNS внутри туннеля без утечек.
- **Защита в TUN-режиме:** корректная маршрутизация DNS и исключение петли к адресу самого прокси-сервера.

---

## Основные возможности

- **Маршрутизация:**
  - Режимы: *По правилам* и *Весь трафик через VPN*.
  - Визуальные группы правил в чистом JSON (`routing.defaultPolicy` + `routing.groups[]`), поддержка `DOMAIN`, `DOMAIN-SUFFIX`, `DOMAIN-KEYWORD`, `IP-CIDR`, `GEOSITE`, `GEOIP`, `IP-ASN`, `PROCESS-NAME` и привязка группы к любому серверу.
  - **Запись доменов:** отслеживание обращений приложений в реальном времени и добавление доменов в нужную группу в один клик.
  - **Split Tunneling (Android):** выбор конкретных приложений для работы через VPN или в обход него.
- **Подписки:**
  - Импорт списков (включая Base64), сворачиваемые группы, переименование.
  - Сохранение пользовательских имён серверов при обновлении подписки.
  - Автообновление по расписанию и быстрый пинг (TCP / unified-delay) без разрыва соединения.
- **Перенос и бэкапы (`schemaVersion: 2`):**
  - Единый файл `rift-backup.json` хранит серверы (`outbound`), подписки, конфигурации, общие настройки и платформенные секции (`windows` / `android`).
  - Полная обратная совместимость при импорте старых резервных копий v1.
- **Автообновление:** встроенная проверка новых релизов через GitHub Releases (`MatveyHD-29/Rift`).

---

## Версионирование

В проекте используется 4-компонентная схема **`A.B.C.D`** (текущая: `v0.0.0.1`):
- **`A`** — глобальная версия (крупная смена поколения/архитектуры);
- **`B`** — большие функциональные обновления;
- **`C`** — средние и малые улучшения;
- **`D`** — мелкие исправления и багфиксы.

---

## Структура репозитория

```text
windows/    # Клиент для Windows: Go backend + WebView2 + embedded web UI + sing-box
android/    # Клиент для Android: Kotlin + Jetpack Compose + VpnService + sing-box + hev-socks5-tunnel
```

## Сборка и тесты

### Windows
```powershell
cd windows
go test ./...
go build -ldflags="-s -w -H=windowsgui" -o Rift.exe .
```
Для однофайловой сборки с встроенным `sing-box`:
```powershell
python windows/scripts/build-standalone.py --help
```

### Android
```powershell
cd android
.\gradlew.bat :app:compileDebugKotlin
.\gradlew.bat :app:assembleRelease
```
Параметры подписи релиза задаются через gitignored `android/local.properties` (`signing.storeFile`, `signing.storePassword`, `signing.keyAlias`, `signing.keyPassword`) или переменные окружения `RIFT_STORE_*` / `RIFT_KEY_*`.

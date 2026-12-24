# Rift — Windows

Нативный Windows-клиент на Go + WebView2 с встроенным веб-интерфейсом и ядром **sing-box**.

## Архитектура

- **Backend (Go):** локальный HTTP API на loopback с токен-авторизацией и CSP, компилятор `.conf` → `sing-box`, менеджер процесса `sing-box`, запись доменов, GeoIP, подписки, бэкапы (`schemaVersion: 2`), системный прокси, TUN, Task Scheduler автозапуск, WebView2 и иконка в трее.
- **UI (`windows/ui/`):** модульный ванильный JS без сборщика (`app.js`, `ui.js`, `icons.js`, `globe.js`, `effects.js`, `pages/*.js`), встроенный в бинарник через `//go:embed ui/*`.
- **Данные пользователя:** профили, подписки, конфигурации и настройки хранятся в `%APPDATA%\Rift`.

## Режимы перехвата трафика

1. **Системный прокси Windows** — автоматически настраивает системный прокси в реестре и безопасно восстанавливает его при закрытии или перезагрузке.
2. **Системный VPN (TUN)** — перехватывает весь трафик через виртуальный сетевой адаптер (`wintun.dll`, требует прав администратора; Rift сам запрашивает UAC при включении).
3. **Локальный прокси** — открывает локальный порт `127.0.0.1` без изменения системных настроек.

## Защищённый DNS (DoH / DoT)

В разделе **Настройки → Сеть** доступен выбор защищённого DNS (`auto`, Cloudflare / Google / Quad9 / AdGuard DoH и Cloudflare / Google DoT), а также тонкая настройка `[General]` DNS и `[Host]` записей внутри `.conf`.

## Сборка и тестирование

Положите официальный `sing-box.exe` (и `libcronet.dll` для NaiveProxy) рядом с `Rift.exe`:

```powershell
# Юнит-тесты (включая валидацию компилируемых конфигов через sing-box check)
go test ./...

# Обычная сборка
$env:GOOS="windows"; $env:GOARCH="amd64"; $env:CGO_ENABLED="0"
go build -ldflags="-s -w -H=windowsgui" -o Rift.exe .
```

Интеграционные тесты с реальным `sing-box` включаются переменными окружения `RIFT_TEST_CORE` (путь к `sing-box.exe`) и `RIFT_TEST_TUN_CORE` (для TUN-теста с правами администратора).

Для упаковки однофайлового дистрибутива:
```powershell
python scripts/build-standalone.py --help
```

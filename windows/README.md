# Rift — Windows

Нативный Windows-клиент на Go + WebView2 со встроенным веб-интерфейсом и ядром **sing-box 1.14.9**.

**[Скачать последний релиз (`Rift.exe`)](https://github.com/MatveyHD-29/Rift/releases/latest)** — один файл, ядро `sing-box` уже встроено внутри.

## Архитектура

- **Backend (Go):** локальный HTTP API на loopback (`127.0.0.1`) с токен-авторизацией и CSP, компилятор JSON-правил → `sing-box`, менеджер процесса `sing-box`, ephemeral URL-test, запись доменов по требованию, HTTPS-only GeoIP, подписки, бэкапы (`schemaVersion: 2`), системный прокси с crash recovery, TUN, автозапуск (Task Scheduler по SID + fallback в `HKCU\...\Run`), WebView2 с тёмной шапкой и иконка в трее.
- **UI (`windows/ui/`):** модульный ванильный JS без сборщика (`app.js`, `ui.js`, `icons.js`, `globe.js`, `effects.js`, `pages/*.js`), встроенный в бинарник через `//go:embed ui/*`.
- **Данные пользователя:** профили, подписки, правила и настройки хранятся в `%APPDATA%\Rift`.

## Режимы перехвата трафика

1. **Системный прокси Windows** — автоматически настраивает системный прокси в реестре и безопасно восстанавливает исходные значения при закрытии или после сбоя.
2. **Системный VPN (TUN)** — перехватывает весь трафик (включая IPv6-защиту и `strictRoute`) через виртуальный сетевой адаптер, требуются права администратора.
3. **Локальный прокси** — открывает локальный порт `127.0.0.1` без изменения системных настроек.

## Сборка и тестирование

Положите официальный `sing-box.exe` рядом с исходниками в `windows/`:

```powershell
# Юнит-тесты (включая валидацию конфигов через sing-box check)
go test ./...

# Однофайловая сборка со встроенным sing-box.exe
New-Item -ItemType Directory -Force -Path bundledata,dist | Out-Null
Compress-Archive -Path sing-box.exe -DestinationPath bundledata\runtime.zip -Force
go build -tags standalone -ldflags="-s -w -H=windowsgui" -o dist\Rift.exe .
```

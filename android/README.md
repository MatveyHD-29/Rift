# Rift Android — Структура проекта

Весь исходный код находится в `app/src/main/java/com/rift/android/`:

## `data/` — Данные, парсинг, компиляция и фон
- `Models.kt` — модели состояния (`AppState`, `Profile`, `Subscription`, `RoutingState`, `RuntimeState`).
- `AppRepository.kt` — единый репозиторий состояния (`state.json`), подписок и пинга серверов.
- `BackupCodec.kt` — экспорт/импорт резервных копий `schemaVersion: 2` + миграция старых бэкапов (`v1` / `2.5.8` `.conf`).
- `GeoIpStore.kt` — дисковый кэш GeoIP с защитой от SSRF и ограничением памяти.
- `ProfileParser.kt` — парсер ссылок всех 12 протоколов (`vless`, `vmess`, `trojan`, `ss`, `hy2`, `tuic`, `anytls`, `wg`, `http/https`, `socks5`, `naive`, Xray JSON).
- `SingBoxCompiler.kt` — компилятор `AppState` → конфиг `sing-box 1.14.9` (uTLS, TLS Fragment, DNS AAAA/fallback, `RU`/`AI`/`Реклама` пресеты, `proxy-auto`).
- `SubscriptionRefreshWorker.kt` — фоновое автообновление подписок через `WorkManager`.
- `Updater.kt` — проверка релизов GitHub (`MatveyHD-29/Rift`).
- `VpnProbeBridge.kt` — мост замера задержки без циклической зависимости `data ↔ vpn`.

## `vpn/` — VPN-сервис и системные интеграции
- `RiftVpnService.kt` — жизненный цикл `VpnService`, TUN IPv4+IPv6, `libsingbox.so`, `hev-socks5-tunnel`, сетевые колбэки и телеметрия.
- `ClashApiClient.kt` — локальный HTTP-клиент Clash API и warm unified-delay пинг.
- `DomainRecorder.kt` — потокобезопасная запись доменов в реальном времени.
- `RiftTileService.kt` — плитка Quick Settings.
- `RiftWidgetProvider.kt` — виджеты рабочего стола.

## `ui/` — Jetpack Compose интерфейс
- `RiftApp.kt` — корневой экран и навигация.
- `screens/` — `HomeScreen.kt`, `ServersScreen.kt`, `RoutingScreen.kt`, `LogsScreen.kt`, `SettingsScreen.kt`.
- `components/RpComponents.kt` — переиспользуемые контролы.
- `Theme.kt`, `Icons.kt`, `WorldGlobe.kt`, `RiftGlobeConfig.kt`, `RiftAnimations.kt` — тема, иконки и 3D-глобус.

## Сборка
```powershell
cd android
.\gradlew.bat :app:compileDebugKotlin
.\gradlew.bat :app:assembleRelease
```

# МясКо Scan — история изменений

Журнал отражает изменения исходников, а не подтверждение публикации APK или приёмки. Текущий статус проверок — [STATE.md](STATE.md), оставшаяся работа — [TASKS.md](TASKS.md).

## 2026-12-11 — документация состояния (3.5)

- Добавлены STATE.md, CHANGELOG.md и TASKS.md для возобновления разработки без истории чата.
- Обновлены AGENTS.md, README и навигация в спецификациях; уточнены текущая версия, handshake и наличие Wrapper JAR в Git.
- Реализация Kotlin/JavaScript, тестовый код, зависимости, SQLite и номера версий не меняются. Тесты APK/ТСД этим изменением не подтверждены.

## 3.5 — 2026-12-08

Коммит реализации: [dbb4bce](https://github.com/dizumenkov/IDataWebSocket/commit/dbb4bce981d71d6d6ca79e1a2c0d0109a6b9cf3c).

### Добавлено

- `servicesQuery: true` в handshake `ready`.
- Запрос `services_get`, адресный ответ `services` с requestId, hardwareScan, cameraScan, cameraPermissionGranted, cameraAutoLaunch.
- `getServices()` в ES-модуле: Promise, корреляция, тайм-аут, проверка типов, обработка отключения и совместимость со старым сервером.
- Проверка доступных способов на scanner-test.html, автоматический запрос при подключении и ручное обновление.
- Сценарии Node/JVM smoke для нового контракта; примеры в README и спецификациях.

### Совместимость и ограничения

- versionName 3.5, versionCode 8; protocol 2, настройки, package и схема SQLite сохранены.
- Запрос не требует активной подписки и не влияет на delivery/ACK. Старым серверам команда не отправляется без признака поддержки.
- hardwareScan сообщает о готовности приёма Broadcast, не о подтверждённом наличии физического сканера.
- Сборка APK, повторный запуск тестов 3.5 и приёмка на устройстве ещё не подтверждены.

## 3.4 — базовая поставка, зафиксированная в Git 2026-12-08

Исходный коммит: [d2488a7](https://github.com/dizumenkov/IDataWebSocket/commit/d2488a71fab177b8dcd0d8a74d279418b9322850). Последующие коммиты: [a736135](https://github.com/dizumenkov/IDataWebSocket/commit/a736135a8c1e2f4d537e59f0ff1e34782f2a09a6) — AGENTS.md, [2bf83a2](https://github.com/dizumenkov/IDataWebSocket/commit/2bf83a206f11ab69b26873f605731ef968fe799f) — README-ru.md переименован в README.md.

- versionName 3.4, versionCode 7, protocol 2; Kotlin, loopback HTTP/WS, без WebView.
- Аппаратный Broadcast, SQLite FIFO/ACK и выбор единственной активной страницы.
- Автозапуск при открытии приложения с валидной конфигурацией и однократное сворачивание после успешного старта.
- Обычная камера, автоматическое открытие при подготовленных разрешениях, ручной fallback и получение результата по requestId.
- Документированные Node/JVM-проверки базовой версии; APK, настоящий Chrome Android, iData и камера в исходной среде не проверены.

Историю более ранних версий см. в [полном промпте](docs/myasko-scan-solution-prompt-ru.md) и [README](README.md). Отдельные релизы или даты не реконструируются без исходных коммитов/артефактов.


## План 3.6
Согласованные [требования 3.6](docs/requirements-3.6.md) опубликованы отдельно. Это план, не реализованная функциональность; текущий код остаётся 3.5 с SQLite.

# МясКо Scan — спецификация интеграции с веб-приложениями Chrome Android

**Версия приложения:** 3.5 (запрос доступных способов сканирования; аппаратный сканер и обычная камера, базовые клиенты совместимы с 3.2/3.3/3.4).
**Версия WebSocket-протокола:** 2, обратно совместимые расширения `cameraScan`, `cameraAutoLaunch`, `autoLaunching`, `servicesQuery`.
**Назначение:** обязательный контракт для разработчиков и AI-агентов, реализующих страницы WMS, учётные интерфейсы и другие веб-приложения для ТСД Android со сканером iData.
**Редакция контракта:** 3.5.
**Актуальное состояние и проверенные версии:** [STATE.md](../STATE.md); [TASKS.md](../TASKS.md); [CHANGELOG.md](../CHANGELOG.md).

**Полное задание по решению:** [промпт для разработчика или AI-агента](myasko-scan-solution-prompt-ru.md). Он объединяет требования к Android-приложению, странице Chrome, автоматическому открытию камеры, сборке и приёмке; этот документ остаётся подробным справочником веб-интеграции.

## 1. Задача и архитектура

Веб-приложение должно получать результаты аппаратного сканирования непосредственно в JavaScript обычной страницы Google Chrome на Android. На том же ТСД установлено нативное приложение «МясКо Scan», которое принимает Android Broadcast от службы сканера и работает как локальный WebSocket-сервер в Foreground Service. Начиная с 3.3, активная страница также может запросить единичное распознавание штрихкода обычной камерой устройства (ZXing), см. раздел 3.6. В версии 3.4 нативная камера может открываться автоматически одним запросом WebSocket после однократной настройки разрешений Android.

```text
ТСД Android
  iData / Scanner Service
      | Android Broadcast (Action + Extra)
  МясКо Scan / Foreground Service
      | SQLite: FIFO неподтверждённых сканов
      | WebSocket (IPv4 loopback)
  Chrome Android / активная страница WMS
      | JavaScript: обработка события
      | REST API учётной системы (при необходимости)
      + ACK -> МясКо Scan
```

Обязательные принципы:

- Обычный Chrome Android, **без WebView**, Android JS-bridge, браузерных расширений, клавиатурной эмуляции и зависимости от фокуса в поле ввода.
- Подключение выполняется непосредственно из JavaScript открытой страницы, не с сервера WMS и не из Service Worker/Shared Worker.
- Несколько страниц и вкладок могут поддерживать одновременные WebSocket-соединения. Сервер не ограничивает число клиентов одним подключением; получателем очереди в каждый момент является только одна активная страница.
- Страница самостоятельно сообщает серверу о своей активности. Скрытая, потерявшая фокус или замороженная страница не начинает обработку новых сканов и не подтверждает их.
- Скан передаётся как строка без преобразований. Для каждого события используется уникальный ID.
- Сервер хранит неподтверждённые аппаратные сканы в SQLite, повторяет доставку и удаляет их после ACK. Результат камеры хранится отдельно в оперативной памяти с привязкой к requestId; сроки и гарантии отличаются (раздел 3.6).
- Авторизация, токены, пароль, проверка Origin и согласование WebSocket subprotocol **не требуются и не реализованы**.

## 2. Адреса и подготовка ТСД

| Параметр | Значение |
|---|---|
| Android-приложение | МясКо Scan |
| Application ID | `com.example.idatawebview` (историческое имя пакета) |
| Android | 8.0 (API 26) и новее, по требованиям приложения |
| WebSocket URL по умолчанию | `ws://127.0.0.1:8765/scan` |
| Хост | Только IPv4 `127.0.0.1` |
| WebSocket-порт | 8765; настраиваемый диапазон 1024–65534 |
| Путь WebSocket | `/scan` (точное совпадение, без query string) |
| Протокол транспорта | `ws://`, текстовые сообщения JSON; TLS/WSS не реализован |
| Встроенная тестовая страница | `http://127.0.0.1:8766/scanner-test.html` |
| HTTP-порт тестовой страницы | WebSocket-порт + 1 |

В проектах веб-страниц хранить WebSocket URL или порт в конфигурации. Для внешней WMS не выводить порт или адрес из `location.host`: `127.0.0.1` — это сам ТСД, на котором выполняется Chrome, а не сервер, выдавший HTML. Не использовать `localhost`, `[::1]`, IP ТСД в Wi-Fi-сети или произвольный DNS-хост вместо `127.0.0.1`: текущий сервер проверяет точный заголовок Host и путь. Оба локальных порта должны быть свободны.

На ТСД:

1. Установить «МясКо Scan». В службе iData (iScan и аналоги) выбрать режим передачи результата Broadcast/Intent.
2. Указать в «МясКо Scan» фактические Action и имя Extra службы сканера, при необходимости изменить порт. Значения Action/Extra зависят от модели и прошивки, не входят в конфигурацию веб-страницы. При наличии настройки целевого пакета указать `com.example.idatawebview`.
3. Нажать «Сохранить и запустить», разрешить уведомления Android при необходимости. При последующем явном открытии приложения с валидными сохранёнными настройками сервис запускается автоматически. После успешного запуска нового сервиса экран сворачивается; при ошибке остаётся открыт. Повторное открытие работающего приложения показывает настройки.
4. Для автоматического запуска камеры повторно открыть настройки «МясКо Scan», если сервис уже свернул экран. В разделе «Обычная камера» предоставить разрешение CAMERA и специальное разрешение отображения поверх других приложений (`SYSTEM_ALERT_WINDOW`), включить «Автоматически открывать камеру по запросу WebSocket» и нажать «Сохранить настройки камеры». На Android 11+ в системном списке выбрать «МясКо Scan» вручную. По умолчанию автооткрытие выключено; звук включён, тайм-аут 60 секунд (настраивается от 5 до 120). Настройки применяются к следующим запросам без перезапуска сервиса. Разрешения не нужны для аппаратного сканера.
5. Открыть тестовую страницу в Chrome и проверить статус активной подписки. Затем открыть рабочую веб-страницу WMS.

Chrome не запускает нативный сервис самостоятельно. Автозапуск после перезагрузки ОС в версии 3.4 не предусмотрен. Веб-приложение должно корректно показывать недоступность драйвера, даже если ранее он был запущен.

## 3. Контракт сообщений (protocol 2)

Все сообщения представляют собой отдельные текстовые WebSocket-сообщения, содержащие JSON-объект с полем `type`. Использовать `JSON.parse` и `JSON.stringify`. Дополнительный HTTP API для чтения очереди отсутствует. `GET /scanner-test.html` на HTTP-порту — только тестовая страница, не API сканирования.

| type | Направление | Назначение |
|---|---|---|
| `ready` | Сервер → клиент | Готовность и версия протокола |
| `services_get` | Клиент → сервер | Запрос доступных способов сканирования (3.5+) |
| `services` | Сервер → запрашивающий клиент | Текущий снимок доступности (3.5+) |
| `presence` | Клиент → сервер | Состояние активности страницы и heartbeat |
| `subscription` | Сервер → клиент | Назначение или отзыв активной подписки |
| `barcode` | Сервер → активный клиент | Один результат сканирования |
| `ack` | Клиент → сервер | Подтверждение успешной обработки указанного ID аппаратного скана |
| `camera_scan` | Активный клиент → сервер | Создать сеанс камеры |
| `camera_get` | Активный клиент → сервер | Узнать состояние/получить результат конкретного запроса |
| `camera_cancel` | Активный клиент → сервер | Отменить запрос до открытия камеры |
| `camera_ack` | Активный клиент → сервер | Подтвердить терминальный результат камеры |
| `camera_status` | Сервер → активный клиент | Камера ожидает открытия или выполняет сканирование |
| `camera_result` | Сервер → активный клиент | Результат, отмена или ошибка камеры |

### 3.1. ready

Сервер отправляет сообщение сразу после подключения каждого клиента:

```json
{"type":"ready","protocol":2,"heartbeatMs":2000,"leaseMs":8000,"cameraScan":true,"cameraAutoLaunch":true,"servicesQuery":true}
```

| Поле | Тип | Значение |
|---|---|---|
| `type` | string | `ready` |
| `protocol` | number | 2 (целое число) |
| `heartbeatMs` | number | 2000 мс |
| `leaseMs` | number | 8000 мс |
| `cameraScan` | boolean (необязательное) | `true`, если устройство сообщает наличие обычной камеры; отсутствует у 3.2, `false` на устройстве без камеры. Не гарантирует разрешение или доступность камеры. |
| `cameraAutoLaunch` | boolean (необязательное, 3.4+) | Состояние на момент handshake: камера есть, автооткрытие включено и оба разрешения выданы. Не гарантия запуска; может измениться без переподключения. Не блокировать `camera_scan`, если значение false/отсутствует — возможен ручной запуск. |
| `servicesQuery` | boolean (необязательное, 3.5+) | `true`: поддерживается запрос `services_get`; при отсутствии поля/false команду не отправлять. |

Событие `WebSocket.onopen` означает только наличие транспорта. Страница **должна дождаться `ready`**, проверить `protocol === 2`, затем сообщить о своей активности. При несовместимом протоколе показать ошибку и прекратить автоматические попытки до явного повторного подключения после обновления приложения. Версия 2.0 старого Android-проекта (protocol 1) с этим контрактом несовместима.

### 3.2. presence

Активная страница:

```json
{"type":"presence","active":true}
```

Неактивная страница:

```json
{"type":"presence","active":false}
```

Поле `active` — строго JSON boolean, не строка и не число. После `ready` отправить фактическое состояние; затем отправлять при каждом изменении. Пока страница активна, повторять `presence:true` каждые 2000 мс (heartbeat). Скрытая страница не должна продолжать heartbeat с `active:true`.

Сервер выбирает последнюю активировавшуюся страницу. Повторный heartbeat действующей подписки продлевает её, не перехватывая приоритет у более позднего получателя. Если heartbeat не поступает 8000 мс, состояние клиента считается неактивным (серверная проверка примерно раз в секунду). При закрытии сокета подписка снимается.

### 3.3. subscription

Сервер подтверждает назначение получателя:

```json
{"type":"subscription","active":true}
```

При отзыве подписки ранее активному получателю приходит:

```json
{"type":"subscription","active":false}
```

`presence:true` — заявка на получение сканов, а не гарантия назначения. Начальное состояние подписки на клиенте — `false`. При уходе страницы в фон, смене соединения или повторной активации сбрасывать локальное подтверждение подписки. Сервер не обязан отвечать на каждый heartbeat и не обязан присылать `subscription:false` клиенту, который никогда не был получателем.

### 3.4. barcode

Пример полного сообщения, формируемого Android-приложением:

```json
{
  "type": "barcode",
  "id": "c159bdf2-0675-4b1d-9c11-98bcf71ec816",
  "text": "4601234567890",
  "receivedAt": 1796636700000,
  "action": "com.example.idatawebview.SCAN",
  "extra": "data",
  "source": "broadcast"
}
```

| Поле | Тип | Описание |
|---|---|---|
| `type` | string | Всегда `barcode` |
| `id` | string | UUID одного события; идентификатор для дедупликации и ACK |
| `text` | string | Исходные данные сканера, непустая строка |
| `receivedAt` | number | Unix timestamp в миллисекундах, момент получения Broadcast на ТСД |
| `action` | string | Broadcast Action, диагностическое поле |
| `extra` | string | Имя Extra, диагностическое поле |
| `source` | string | `broadcast` |

Текущий Android-сервис принимает Extra типа `String` либо `ByteArray` (строгое декодирование UTF-8). Максимальный размер исходного текста скана — 64 КиБ в UTF-8. Пустые строки и неподдерживаемый Extra отклоняются на стороне Android. Клиент не должен предполагать, что код состоит только из цифр, имеет фиксированную длину или является EAN-13.

**Сохранение исходного текста:**

- Не применять `trim()`, `Number()`, `parseInt()`, автоматическую нормализацию Unicode, удаление пробелов или управляющих символов к полю `text` до передачи прикладной логике.
- Сохранять ведущие нули, GS (`U+001D`, разделитель GS1), CR, LF, TAB, кавычки, обратные слеши и другие символы.
- Например, JSON `"text":"010460123456789021ABC\u001d91XYZ"` после `JSON.parse` содержит реальный символ GS. Не заменять его буквальной строкой `\\u001d` при дальнейшей передаче.
- Для отображения можно преобразовать управляющие символы в визуальные обозначения, например `<GS>`, но только в отдельной строке отображения. Выводить данные через `textContent`, не `innerHTML`.
- Не определять дубли по `text`: два физических сканирования одного штрихкода дают разные ID и являются разными событиями.

### 3.5. ack

После успешной обработки или надёжного принятия события в собственную постоянную очередь клиент отправляет:

```json
{"type":"ack","id":"c159bdf2-0675-4b1d-9c11-98bcf71ec816"}
```

`id` должен точно совпадать с `barcode.id`. Подтверждение отправляется только по актуальному WebSocket активной подписки, после успешного завершения прикладной операции. Нельзя подтверждать скан только потому, что сообщение получено или отображено в интерфейсе, если целевая операция требует записи данных.

Сервер принимает ACK только от текущего активного получателя и только для текущего ожидающего подтверждения ID. Устаревший, повторный или неверный ACK игнорируется. Отдельного сообщения об успешном приёме ACK нет. Следующий скан поступает после удаления подтверждённой записи. При ошибке обработки ACK не отправляется. Типы `nack`, `ping`, `subscribe`, `scan`, `getStatus` и другие пользовательские команды в protocol 2 **не поддерживаются**.

### 3.6. Расширение протокола: камера устройства (3.3+)

Распознавание выполняет видимая нативная Activity приложения «МясКо Scan» с библиотекой ZXing Android Embedded 4.3.0. В браузере нет `getUserMedia`, WebView или загрузки изображений. Отправлять `camera_scan` только по явному действию пользователя (кнопка WMS). В 3.4 при включённой настройке и выданных CAMERA и SYSTEM_ALERT_WINDOW уже работающий сервис пытается открыть Activity сам, не требуя второго действия пользователя. После распознавания нативная Activity закрывается; отдельная задача камеры удаляется, Android обычно возвращается в предыдущее приложение (Chrome). Не запускать камеру при скрытии страницы, загрузке страницы, heartbeat или переподключении. Камера не используется в фоне. Android/прошивка/MDM могут заблокировать запуск; остаётся ручной путь по ссылке или уведомлению. Не пытайтесь открыть Intent автоматически из `onmessage`: Chrome может блокировать запуск без пользовательского жеста.

1. Дождаться `ready` с `cameraScan === true` и `subscription.active === true`. В момент отправки страница должна быть видимой и иметь фокус.
2. Сгенерировать новый `requestId` (например, 16 случайных байт в hex; сервер принимает ASCII `[A-Za-z0-9_-]{16,80}`). Сохранить его в `sessionStorage` конкретной вкладки вместе с бизнес-контекстом операции. Не использовать общий `localStorage` для активного запроса. Не переиспользовать ID для другой операции. Отправить:

```json
{"type":"camera_scan","requestId":"73ae29555fec435a83839ded3d2601cb"}
```

3. Получить состояние. Если `autoLaunching === true`, показать «Камера открывается…», не показывать ссылку и не отправлять повторный `camera_scan`. Поле добавлено в 3.4:

```json
{"type":"camera_status","requestId":"73ae29555fec435a83839ded3d2601cb","status":"awaiting_launch","autoLaunching":true,"launchUrl":"intent://camera/73ae29555fec435a83839ded3d2601cb#Intent;scheme=myaskoscan;package=com.example.idatawebview;end"}
```

Если автоматический запуск отключён или разрешений нет, `autoLaunching` будет false. Если Android отклонит запуск, экран заблокирован или Activity не захватит запрос за 4 секунды, сервер оставит его в `awaiting_launch`, установит `autoLaunching: false`, при необходимости `code` (`auto_permission_required`, `device_locked`, `auto_launch_failed`, `auto_launch_timeout`) и создаст уведомление для ручного открытия. Следующий `camera_get` увидит это состояние; отсутствие `autoLaunching` (3.3) трактовать как false. Поле `launchUrl` оставлено даже при автооткрытии для обратной совместимости; в 3.4 не показывать его, пока `autoLaunching === true`.

Рекомендуется формировать ссылку самостоятельно из проверенного собственного `requestId` (точно как в примере), а не подставлять произвольный URL из сообщения. В ручном режиме ссылка показывается только активной странице. Пользователь нажимает её (обычный `<a href="intent://…">`) или уведомление. Android проверяет наличие ожидающего запроса, захватывает его один раз, запрашивает разрешение CAMERA при необходимости и открывает нативный экран сканирования. Запоздавший автоматический запуск после перехода в ручной режим или отмены не может захватить запрос. Изображения не сохраняются. Поддерживаются распознаваемые ZXing форматы, в том числе EAN-13/EAN-8, UPC, Code 128, QR, Data Matrix, PDF417. Для GS1/FNC1 и маркировки проверить реальные этикетки: передаётся декодированный ZXing текст без `trim`, но это не гарантия побайтового совпадения с аппаратным сканером.

4. При открытии камеры вкладка Chrome теряет видимость/фокус и отзывает `presence`. Камерный запрос не отменяется из-за скрытия вкладки или разрыва сокета. После закрытия камеры Android возвращает предыдущую задачу (обычно Chrome); если ОС вернула другой экран, пользователь открывает исходную вкладку вручную. Если активен другой документ, он не должен запрашивать или обрабатывать этот результат. После восстановления **той же страницы** и её активной подписки, а затем каждые 2 секунды вместе с heartbeat, пока есть незавершённый запрос, отправлять:

```json
{"type":"camera_get","requestId":"73ae29555fec435a83839ded3d2601cb"}
```

Сервер отвечает текущим состоянием `camera_status` (`awaiting_launch` или `scanning`) либо терминальным `camera_result`. `camera_get` не открывает новую камеру и не требует того же TCP/WebSocket-соединения. Получение ответа — запрос/ответ, не рассылка. `camera_scan` с ещё существующим ID идемпотентен; после ACK/истечения срока никогда не повторять его с прежним ID. При неизвестном запросе `camera_get` вернёт `not_found`; пользователь создаёт новый ID при необходимости.

Успешный результат:

```json
{
  "type": "camera_result",
  "requestId": "73ae29555fec435a83839ded3d2601cb",
  "status": "ok",
  "id": "camera-73ae29555fec435a83839ded3d2601cb",
  "source": "camera",
  "text": "4601234567890",
  "format": "EAN_13",
  "receivedAt": 1796636700000
}
```

`id` — строка `camera-` + requestId, не UUID аппаратного сканера. `format` — имя формата ZXing (`UNKNOWN` при отсутствии), `receivedAt` — Unix ms, `text` — декодированная строка. При интеграции можно преобразовать событие в `{...m, type:'barcode'}` и передать той же функции `processScan`, но обязательно использовать отдельный ACK. Идемпотентность по `id` и проверка бизнес-контекста запроса обязательны. Если вкладка потеряла активность во время асинхронной обработки, не подтверждать результат до следующего получения в активной вкладке. После успешной записи:

```json
{"type":"camera_ack","requestId":"73ae29555fec435a83839ded3d2601cb"}
```

Это удаляет только терминальный камерный результат. Не отправлять `ack(id)` для камеры; не подтверждать состояния ожидания/сканирования. При ошибке обработки повторять `camera_get` с тем же ID. После успешной отправки ACK очистить сохранённый requestId, а не создавать новый автоматически.

| Состояние/результат | Семантика |
|---|---|
| `camera_status: awaiting_launch` | Ожидание автоматического или ручного открытия, до 120 с; при `autoLaunching: true` скрыть ручную ссылку и продолжать опрос. |
| `camera_status: scanning` | Запрос захвачен Activity; окно сканера, включая запрос разрешения, не должно длиться более 180 с с захвата |
| `camera_result: ok` | Данные успешно распознаны, формат выше |
| `camera_result: cancelled` | Отмена до открытия (`cancelled`), выход из окна (`capture_cancelled`, `activity_closed`); ошибки внутри стандартного окна ZXing тоже могут возвращать отмену |
| `camera_result: error` | Дополнительный `code`: `no_camera`, `permission_denied`, `camera_unavailable`, `invalid_scan` |
| `camera_result: timeout` | `launch_timeout` или `scan_timeout`; сканер ZXing сам имеет настраиваемый тайм-аут 5–120 с (60 с по умолчанию) от открытия (при пересоздании окна таймер может возобновиться), общий watchdog 180 с |
| `camera_result: busy` | Другой запрос ожидает/сканирует или исчерпан лимит; `code: camera_busy` |
| `camera_result: not_found` | Нет запроса, истёк срок хранения или сервис был перезапущен; `code: request_not_found` |

Терминальные ответы без `ok` не являются сканами, их показать пользователю, подтвердить `camera_ack` и очистить pending ID. `busy`, `no_camera` без созданного запроса и `not_found` не создают запись, ACK в таком случае безвреден. Для отмены до открытия:

```json
{"type":"camera_cancel","requestId":"73ae29555fec435a83839ded3d2601cb"}
```

Если камера уже открыта, отменять системной кнопкой «Назад», а не удалением состояния на странице.

**Гарантии и ограничения камеры.** Один незавершённый сеанс камеры на устройство; это не лимит количества WebSocket-клиентов. Результат хранится в RAM до ACK или 10 минут после завершения (максимум 64 записей, включая терминальные). Нет записи результата камеры в SQLite и нет гарантии его сохранения при остановке/перезапуске сервиса или Android-процесса. Очередь аппаратных сканов, её FIFO и ACK не изменены; аппаратные сканы могут накопиться, пока открыта камера, и быть доставлены другой активной странице. Между аппаратной FIFO и камерным запросом общего порядка нет. Необходимость блокировать обработку аппаратных сканов на форме во время камеры определяется бизнес-логикой WMS. Другая вкладка не получает камерный результат автоматически: она должна знать requestId и запросить его. requestId — корреляция, **не токен авторизации**; при отсутствии авторизации активный локальный клиент, узнавший ID, технически может запросить/подтвердить результат. Служба не проверяет, что клиент действительно Chrome. Раздельное хранение requestId предотвращает случайную передачу другой вкладке, но не является защитой от недоверенного локального ПО. При дублировании вкладки Chrome может копировать sessionStorage; не переносите pending ID в новый бизнес-контекст. Не храните изображения и не инициируйте камеру без явного действия пользователя. Автооткрытие разрешается только явной настройкой оператора на доверенном ТСД. Поскольку локальный транспорт без авторизации, любой активный локальный клиент может имитировать запрос пользователя; при необходимости отключите автооткрытие или ограничьте приложения/сайты средствами MDM.

Источники: [Ограничения фонового запуска Activity Android](https://developer.android.com/guide/components/activities/secure-bal), [Выдача специального разрешения](https://developer.android.com/reference/android/provider/Settings#ACTION_MANAGE_OVERLAY_PERMISSION), [Android Intents в Chrome](https://developer.chrome.com/docs/android/intents), [ZXing Android Embedded 4.3.0](https://github.com/journeyapps/zxing-android-embedded/releases/tag/v4.3.0).

### 3.7. Запрос доступных способов сканирования (3.5+)

Сервер версии 3.5 объявляет `servicesQuery: true` в `ready`. После `ready` с protocol 2 клиент может отправить запрос, не ожидая активной подписки:

```json
{"type":"services_get","requestId":"services_query_01"}
```

Ответ только запрашивающему соединению (пример):

```json
{"type":"services","requestId":"services_query_01","hardwareScan":true,"cameraScan":true,"cameraPermissionGranted":true,"cameraAutoLaunch":false}
```

- `hardwareScan` — готовность локального приёма Android Broadcast (сервер запущен с валидной конфигурацией и зарегистрированным receiver). **Не означает обнаружение физического iData-сканера, корректность Action/Extra на ТСД или проверку оптики**. Драйвер не использует vendor SDK для определения аппаратного сканера.
- `cameraScan` — Android сообщает наличие обычной камеры (`FEATURE_CAMERA_ANY`); ручной сценарий возможен и без заранее выданного CAMERA.
- `cameraPermissionGranted` — текущее состояние CAMERA; при ручном запуске Android может запросить разрешение.
- `cameraAutoLaunch` — текущая готовность настройки и разрешений автооткрытия; не гарантирует запуск ОС.
- `requestId` — строка по шаблону `^[A-Za-z0-9_-]{16,80}$`, отражается в ответе. Неверный ID закрывает WS кодом 1008.

Запрос только читает состояние: не открывает камеру, не активирует подписку, не продлевает lease, не читает и не подтверждает очередь. Ответ — снимок состояния, а не резервирование камеры; при реальном запросе возможны busy, отказ разрешения или ограничения ОС. После изменения настроек повторите запрос. При отсутствии `servicesQuery: true` не отправляйте новую команду: старые серверы protocol 2 её не знают. При закрытом WS доступность неизвестна, а не обязательно false.

В референсном ES-модуле после получения `ready`:

```javascript
const services = await scanner.getServices();
console.log(services.hardwareScan, services.cameraScan);
```

`getServices()` возвращает Promise с четырьмя boolean-полями без `type` и `requestId`. Параллельные вызовы разделяют текущий запрос, следующий вызов после его окончания получает свежий снимок. Ошибки: `services_not_connected`, `services_query_unsupported`, `services_timeout` (5 секунд), `services_disconnected`, `invalid_services_response`. Прикладной код должен обрабатывать отказ; не интерпретировать ошибку как отсутствие обоих способов. Камера и аппаратные сканы по-прежнему требуют активной подписки.

## 4. Очередь, повторная доставка и идемпотентность

Сервер сохраняет события в SQLite перед отправкой. Очередь общая для всех страниц; порядок FIFO по записи в БД, одновременно ожидает ACK не более одного события. Отдельных очередей на страницу, origin, пользователя или складской документ нет.

1. Когда активной страницы нет, результаты накапливаются в SQLite, пока нативный сервис и хранилище работают.
2. После назначения получателя сервер отправляет первое неподтверждённое событие.
3. Если ACK не получен, повторяет то же событие с тем же ID через 5 секунд при действующей подписке.
4. При переходе к другой странице, истечении lease или разрыве связи неподтверждённая запись остаётся в SQLite и передаётся следующему активному получателю.
5. После корректного ACK запись удаляется. Повторная обработка события на сервере МясКо Scan не предусмотрена после успешного удаления.

**Модель доставки: at-least-once (не менее одного раза при работоспособном сервисе и успешном сохранении). Exactly-once и отсутствие потерь аппаратных событий не гарантируются.** Повтор возможен, например, когда WMS сохранила операцию, но вкладка закрылась до отправки ACK.

Для производственной WMS необходимо:

- Передавать `scan.id` вместе с исходным `scan.text` в учётную систему как идентификатор события/ключ идемпотентности. Конкретный REST/SOAP endpoint определяет принимающий проект.
- Проверку уникальности ID и изменение бизнес-данных выполнять атомарно на стороне учётной системы (уникальный ключ, транзакция или эквивалент). Повтор уже успешно обработанного ID должен возвращать успешный результат без повторного изменения данных, включая повторы между вкладками, после перезагрузки страницы и между разными origin.
- Не запускать две одновременные операции с тем же ID в одном экземпляре страницы. Между вкладками и origin полагаться на идемпотентность общего хранилища/бэкенда, не только на JS-флаг.
- Вызывать ACK после подтверждённой записи, либо после надёжного принятия события в постоянную очередь WMS, если именно это согласовано как граница ответственности. При сетевой ошибке, ошибке записи или неопределённом результате не отправлять ACK.
- Если операция началась на активной странице, а до её окончания пользователь переключил вкладку, операция может завершиться. Не отправлять ACK по утратившей активность подписке; повтор в другой вкладке должен быть безопасен.
- Учитывать блокировку FIFO: непринимаемый первый скан препятствует доставке следующих. Для бизнес-отказов определить прикладной сценарий (например, зарегистрировать отказ как обработанный, явно показать его оператору и только после надёжного сохранения отправить ACK). Нельзя бесшумно отбрасывать ошибочные данные.

Встроенная тестовая страница использует `localStorage`, хранит последние 500 событий и подтверждает их только после записи. Это тестовый журнал, а не достаточная гарантия идемпотентности складских операций: хранилище ограничено одним origin, может очищаться и не обеспечивает атомарную запись в учётную систему. В производственном клиенте долговечную дедупликацию обеспечивает WMS или согласованное постоянное хранилище.

**Важно для маршрутизации WMS:** если оператор сканирует в отсутствие активной страницы, накопленные события могут попасть в другую активную страницу/бизнес-операцию. Прикладной контекст (документ, склад, пользователь, операция) протоколом не передаётся. Проект должен определить, на каких маршрутах приложения приём разрешён и как обработать накопленную очередь, не относя её автоматически к неверному документу. Не предполагать, что очередь обнулится при смене формы или пользователя.

## 5. Жизненный цикл страницы Chrome Android

Активной считается страница, которая одновременно видима, имеет фокус документа, не заморожена и для которой прикладной приём включён:

```js
function isActivePage() {
  return document.visibilityState === 'visible' && document.hasFocus();
}
```

Дополнительный прикладной флаг (например, форма сканирования открыта) проверяется вместе с этим условием. Фокус на конкретном `<input>` не требуется. Страница при открытой адресной строке, системном диалоге или другом окне может временно не иметь фокуса.

| Событие / состояние | Требуемое поведение |
|---|---|
| `ready` | Отправить актуальный `presence`, ожидать `subscription:true` |
| `visibilitychange`, `focus`, `blur` | Пересчитать активность, сразу отправить изменение; сбросить подписку при потере активности |
| Активная страница | Продлевать `presence:true` каждые 2 с |
| Скрытая вкладка | Отправить `presence:false`, остановить heartbeat, не начинать обработку сканов; соединение может оставаться открытым |
| `freeze`, `pagehide` | По возможности отправить `presence:false`, закрыть сокет и таймеры |
| `resume`, `pageshow` | Восстановить соединение и подписку при возвращении на страницу, если приём включён |
| Смена SPA-маршрута, закрытие формы | Отключить приём на нецелевом экране; на целевом восстановить. Не создавать второй экземпляр клиента |
| `barcode` | Проверить актуальность соединения, `ready`, `subscription:true`, локальный `presence:true` и активность документа **перед началом обработки** |
| Завершение асинхронной операции | Повторить проверки перед ACK; при потере активности не отправлять ACK |
| `close` / сетевой сбой | Сбросить `ready` и подписку, переподключиться с задержкой, когда страница снова видима |

Рекомендуемый интервал переподключения: 1, 2, 4, 8, 15 секунд, затем не чаще раза в 15 секунд. Таймеры подключения и heartbeat должны останавливаться при явном отключении клиента. После успешного `ready` сбрасывать счётчик попыток. На возврате видимости можно подключиться сразу. Использовать один WebSocket-клиент на документ, а не отдельный сокет на каждую форму, компонент или строку таблицы.

Android не умеет напрямую проверить, какая вкладка Chrome находится на экране. `presence` — добровольный статус клиента. При переключении вкладок или аварийной заморозке сообщения в полёте могут быть получены старой вкладкой; до истечения lease сервер может считать её активной. Поэтому обязательна проверка активности в JavaScript перед обработкой и ACK. Нельзя гарантировать мгновенное прекращение физической доставки сетевых пакетов; гарантировать следует отказ от начала новой прикладной обработки в неактивной странице.

### Последовательность обмена

```mermaid
sequenceDiagram
    participant A as МясКо Scan
    participant B as Активная страница Chrome
    participant W as WMS / учётная система
    B->>A: WebSocket connect /scan
    A->>B: ready (protocol 2)
    B->>A: presence active:true
    A->>B: subscription active:true
    loop Пока страница активна
        B->>A: presence active:true (каждые 2 с)
    end
    A->>B: barcode (id, text, receivedAt, ...)
    B->>W: Идемпотентная обработка по id
    W-->>B: Успешная запись / уже обработан
    B->>A: ack (id), если подписка ещё активна
    A->>A: Удаление записи из SQLite
    B->>A: presence active:false (при скрытии)
    A->>B: subscription active:false
```

## 6. Референсный клиент JavaScript

Ниже — самостоятельный ES-модуль `myasko-scan.js` для интеграции в произвольный веб-проект. Это пример реализации контракта, а не уже встроенный в WMS модуль. Не требует библиотек, React, Vue или Android JS-bridge. `processScan(scan)` предоставляется принимающим проектом: функция должна завершаться успешно только после надёжной обработки ID, иначе отклонять Promise. Её нельзя использовать для небезопасного HTML-вывода. `onState(status, detail)` сообщает состояние интерфейсу; `onCameraState(state)` обновляет доступность камеры, состояние и ссылку `launchUrl`. Callback-функции не должны выбрасывать исключения. `requestCamera()` следует вызывать по нажатию кнопки, ссылку `launchUrl` показывать как отдельную кликабельную ссылку только при ручном режиме (`autoLaunching !== true`). При успешном автооткрытии дополнительных нажатий не требуется. `cancelCamera()` отменяет ожидающий открытия запрос. Модуль автоматически получает результаты камеры, нормализует их в `type: barcode` и использует `camera_ack` после `processScan`. `cameraStorageKey` можно задать для изоляции контекстов интеграции. Отдельный файл модуля: `examples/myasko-scan.js`.

```js
export function createMyaskoScanClient({
  url = 'ws://127.0.0.1:8765/scan',
  processScan,
  onState = () => {},
  onCameraState = () => {},
  onButtons = () => {},
  cameraStorageKey = 'myasko.camera.pending.v1'
} = {}) {
  if (typeof processScan !== 'function') {
    throw new TypeError('processScan is required');
  }

  let socket = null;
  let enabled = false, suspended = false, disposed = false;
  let ready = false, subscribed = false, sentPresence = null;
  let heartbeatMs = 2000, attempts = 0;
  let heartbeat = null, reconnect = null, handshake = null;
  let servicesQuerySupported = false, pendingServices = null;
  const buttonGroups = ['function','programmable','navigation','confirmation','scan','volume'];
  const buttonModes = ['off','pass','block'];
  const offButtons = () => Object.fromEntries(buttonGroups.map(group => [group, 'off']));
  let buttonsSupported = false, requestedButtons, effectiveButtons = offButtons();
  function getButtons() { return socket && mayReceive(socket) ? {...effectiveButtons} : offButtons(); }
  function setButtons(profile) {
    if (profile !== undefined && typeof profile !== 'boolean') {
      if (!profile || typeof profile !== 'object' || Array.isArray(profile) ||
          Object.entries(profile).some(([g, m]) => !buttonGroups.includes(g) || !buttonModes.includes(m))) {
        throw new TypeError('Invalid buttons profile');
      }
      profile = Object.fromEntries(buttonGroups.filter(g => Object.hasOwn(profile, g)).map(g => [g, profile[g]]));
    }
    profile = profile === undefined ? true : profile;
    if (JSON.stringify(profile) === JSON.stringify(requestedButtons)) return;
    requestedButtons = profile;
    effectiveButtons = offButtons();
    if (buttonsSupported) syncPresence(true);
  }
  function resetButtons() { buttonsSupported = false; effectiveButtons = offButtons(); }
  function handleButtons(ws, m) {
    if (!buttonsSupported || !mayReceive(ws) || !buttonGroups.includes(m.group) ||
        effectiveButtons[m.group] === 'off' || !['down','up'].includes(m.action) ||
        !Number.isInteger(m.keyCode) || !Number.isInteger(m.scanCode) ||
        !Number.isInteger(m.repeatCount) || m.repeatCount < 0 ||
        typeof m.keyName !== 'string' || typeof m.blocked !== 'boolean' ||
        m.source !== 'accessibility' || !Number.isFinite(m.receivedAt)) return;
    try { onButtons(m); } catch (e) { onState('processing-error', e); }
  }
  let cameraSupported = false, cameraId = null, cameraPhase = 'idle', cameraCode = null, cameraAutoLaunching = false;
  const validCameraId = id => typeof id === 'string' && /^[A-Za-z0-9_-]{16,80}$/.test(id);
  try { const id = sessionStorage.getItem(cameraStorageKey); if (validCameraId(id)) cameraId = id; } catch (_) {}
  if (cameraId) cameraPhase = 'recovering';
  const processing = new Set(); // защита от параллельного повтора ID в этой странице

  const active = () => enabled && !suspended &&
    document.visibilityState === 'visible' && document.hasFocus();
  const current = ws => enabled && socket === ws && !suspended;
  const mayReceive = ws => current(ws) && ready && subscribed &&
    sentPresence === true && active() && ws.readyState === WebSocket.OPEN;

  function send(ws, message) {
    if (socket !== ws || ws.readyState !== WebSocket.OPEN) return false;
    try { ws.send(JSON.stringify(message)); return true; }
    catch (e) { ws.close(); return false; }
  }

  // Read-only, correlated capability query. No active scan subscription is required.
  function rejectServices(code) {
    const pending = pendingServices;
    if (!pending) return;
    pendingServices = null;
    clearTimeout(pending.timer);
    pending.reject(new Error(code));
  }
  function getServices() {
    const ws = socket;
    if (!ws || !current(ws) || !ready || ws.readyState !== WebSocket.OPEN) {
      return Promise.reject(new Error('services_not_connected'));
    }
    // An older protocol-2 server would close on an unknown command.
    if (!servicesQuerySupported) return Promise.reject(new Error('services_query_unsupported'));
    if (pendingServices) return pendingServices.promise;
    const bytes = new Uint8Array(16);
    crypto.getRandomValues(bytes);
    const requestId = Array.from(bytes, x => x.toString(16).padStart(2, '0')).join('');
    let resolve, reject;
    const promise = new Promise((yes, no) => { resolve = yes; reject = no; });
    const pending = { requestId, promise, resolve, reject, timer: null };
    pendingServices = pending;
    pending.timer = setTimeout(() => {
      if (pendingServices === pending) rejectServices('services_timeout');
    }, 5000);
    if (!send(ws, {type:'services_get', requestId})) rejectServices('services_disconnected');
    return promise;
  }
  function handleServices(m) {
    const pending = pendingServices;
    if (!pending || m.requestId !== pending.requestId) return;
    const { hardwareScan, cameraScan, cameraPermissionGranted, cameraAutoLaunch } = m;
    if (![hardwareScan, cameraScan, cameraPermissionGranted, cameraAutoLaunch]
        .every(value => typeof value === 'boolean')) {
      rejectServices('invalid_services_response'); return;
    }
    pendingServices = null;
    clearTimeout(pending.timer);
    const values = { hardwareScan, cameraScan, cameraPermissionGranted, cameraAutoLaunch };
    if (buttonsSupported) {
      const { buttons, buttonsPermissionGranted, buttonsSource, hardwareKeyboard } = m;
      if (![buttons, buttonsPermissionGranted, hardwareKeyboard].every(v => typeof v === 'boolean') ||
          !['accessibility','none'].includes(buttonsSource)) {
        pending.reject(new Error('invalid_services_response')); return;
      }
      Object.assign(values, { buttons, buttonsPermissionGranted, buttonsSource, hardwareKeyboard });
      if (typeof m.buttonsAccessibilityEnabled === 'boolean') values.buttonsAccessibilityEnabled = m.buttonsAccessibilityEnabled;
    }
    pending.resolve(values);
  }

  function rememberCamera(id) {
    cameraId = id;
    try { if (id) sessionStorage.setItem(cameraStorageKey, id); else sessionStorage.removeItem(cameraStorageKey); } catch (_) {}
  }
  function getCameraState() {
    const allowed = !!socket && cameraSupported && mayReceive(socket);
    return { supported: cameraSupported, requestId: cameraId, status: cameraPhase, code: cameraCode, autoLaunching: cameraAutoLaunching,
      canRequest: allowed && !cameraId,
      canCancel: allowed && !!cameraId && cameraPhase === 'awaiting_launch',
      launchUrl: allowed && cameraId && cameraPhase === 'awaiting_launch' && !cameraAutoLaunching
        ? `intent://camera/${cameraId}#Intent;scheme=myaskoscan;package=com.example.idatawebview;end` : null };
  }
  function notifyCamera() { onCameraState(getCameraState()); }
  function sendCamera(type) {
    const ws = socket;
    return !!ws && !!cameraId && cameraSupported && mayReceive(ws) && send(ws, {type, requestId:cameraId});
  }
  function requestCamera() {
    if (!getCameraState().canRequest) return null;
    const bytes = new Uint8Array(16);
    crypto.getRandomValues(bytes);
    rememberCamera(Array.from(bytes, x => x.toString(16).padStart(2, '0')).join(''));
    cameraPhase = 'requesting'; cameraCode = null; cameraAutoLaunching = false;
    sendCamera('camera_scan'); notifyCamera();
    return cameraId;
  }
  function cancelCamera() {
    return getCameraState().canCancel && sendCamera('camera_cancel');
  }
  function pollCamera() { if (cameraId) sendCamera('camera_get'); }
  async function handleCamera(ws, m) {
    if (!cameraId || m.requestId !== cameraId || !mayReceive(ws)) return;
    if (m.type === 'camera_status') {
      if (!['awaiting_launch','scanning'].includes(m.status)) return;
      cameraPhase = m.status; cameraCode = m.code ?? null;
      cameraAutoLaunching = m.status === 'awaiting_launch' && m.autoLaunching === true;
      notifyCamera(); return;
    }
    if (!['ok','cancelled','error','timeout','busy','not_found'].includes(m.status)) return;
    const id = cameraId;
    if (m.status === 'ok') {
      const scan = {...m, type:'barcode'};
      if (!validScan(scan) || m.id !== 'camera-' + id || m.source !== 'camera' || typeof m.format !== 'string') {
        onState('processing-error', 'Invalid camera result'); return;
      }
      if (processing.has(scan.id)) return;
      processing.add(scan.id);
      try { await processScan(scan); }
      catch (e) { if (current(ws)) onState('processing-error', e); return; }
      finally { processing.delete(scan.id); }
    }
    if (!mayReceive(ws) || cameraId !== id) return;
    if (send(ws, {type:'camera_ack', requestId:id})) {
      rememberCamera(null); cameraPhase = m.status; cameraCode = m.code ?? null; cameraAutoLaunching = false; notifyCamera();
    }
  }

  function resetTimers() {
    clearTimeout(heartbeat); heartbeat = null;
    clearTimeout(reconnect); reconnect = null;
    clearTimeout(handshake); handshake = null;
  }

  function disconnect() {
    resetTimers();
    const ws = socket;
    if (ws && ready && sentPresence === true) {
      send(ws, { type: 'presence', active: false });
    }
    socket = null; ready = false; subscribed = false; sentPresence = null; cameraSupported = false;
    servicesQuerySupported = false; resetButtons(); rejectServices('services_disconnected');
    notifyCamera(); if (ws) ws.close();
  }

  function reportSubscription() {
    notifyCamera();
    if (!ready) return;
    onState(active() && subscribed ? 'active' :
      active() ? 'awaiting-subscription' : 'inactive');
  }

  function syncPresence(force = false) {
    clearTimeout(heartbeat); heartbeat = null;
    const ws = socket;
    if (!ws || !current(ws) || !ready || ws.readyState !== WebSocket.OPEN) return;
    const value = active();
    if (value !== sentPresence) { subscribed = false; effectiveButtons = offButtons(); }
    if (force || value !== sentPresence) {
      const message = { type: 'presence', active: value };
      if (buttonsSupported && requestedButtons !== undefined) message.buttons = requestedButtons;
      if (!send(ws, message)) return;
      sentPresence = value;
    }
    reportSubscription();
    if (value) { pollCamera(); heartbeat = setTimeout(() => syncPresence(true), heartbeatMs); }
  }

  function scheduleReconnect() {
    if (!enabled || suspended || disposed || reconnect !== null) return;
    if (document.visibilityState !== 'visible') {
      onState('offline');
      return;
    }
    const delay = Math.min(15000, 1000 * 2 ** Math.min(attempts++, 4));
    onState('reconnecting', delay);
    reconnect = setTimeout(() => { reconnect = null; connect(); }, delay);
  }

  function validScan(m) {
    return m && m.type === 'barcode' && typeof m.id === 'string' &&
      m.id.length > 0 && typeof m.text === 'string' && m.text.length > 0 &&
      Number.isFinite(m.receivedAt);
  }

  async function handleScan(ws, scan) {
    if (!mayReceive(ws)) return;
    if (!validScan(scan)) { onState('processing-error', 'Invalid barcode'); return; }
    if (processing.has(scan.id)) return;
    processing.add(scan.id);
    try {
      // processScan обязана быть идемпотентной по scan.id (в том числе между вкладками).
      await processScan(scan);
      if (mayReceive(ws)) send(ws, { type: 'ack', id: scan.id });
    } catch (e) {
      // ACK не отправляется. Android сохранит запись и повторит доставку.
      if (current(ws)) onState('processing-error', e);
    } finally {
      processing.delete(scan.id);
    }
  }

  function connect() {
    if (!enabled || suspended || disposed || socket ||
        document.visibilityState !== 'visible') return;
    let ws;
    onState('connecting');
    try { ws = new WebSocket(url); }
    catch (e) { onState('connection-error', e); scheduleReconnect(); return; }
    socket = ws; ready = false; subscribed = false; sentPresence = null;
    // Тайм-аут ожидания handshake/ready — параметр клиентского примера.
    handshake = setTimeout(() => {
      if (socket === ws && !ready) ws.close();
    }, 30000);
    ws.onopen = () => {
      if (!current(ws)) { ws.close(); return; }
      onState('awaiting-ready');
    };
    ws.onmessage = event => {
      if (!current(ws)) return;
      let m;
      try { m = JSON.parse(event.data); }
      catch (e) { ws.close(); return; }
      if (m?.type === 'ready') {
        if (m.protocol !== 2) {
          enabled = false; disconnect(); onState('incompatible-protocol', m.protocol); return;
        }
        // Текущий сервер объявляет 2000/8000; heartbeat должен быть короче lease.
        if (!Number.isFinite(m.heartbeatMs) || !Number.isFinite(m.leaseMs) ||
            m.heartbeatMs <= 0 || m.heartbeatMs >= m.leaseMs) {
          enabled = false; disconnect(); onState('incompatible-protocol', 'Invalid timing'); return;
        }
        heartbeatMs = m.heartbeatMs;
        ready = true; cameraSupported = m.cameraScan === true; attempts = 0;
        servicesQuerySupported = m.servicesQuery === true;
        buttonsSupported = m.buttonsSubscription === true;
        clearTimeout(handshake); handshake = null;
        syncPresence(true);
      } else if (ready && m?.type === 'services') {
        handleServices(m);
      } else if (ready && m?.type === 'subscription') {
        subscribed = m.active === true && sentPresence === true && active();
        effectiveButtons = subscribed && buttonsSupported && m.buttons
          ? Object.fromEntries(buttonGroups.map(g => [g, buttonModes.includes(m.buttons[g]) ? m.buttons[g] : 'off']))
          : offButtons();
        reportSubscription(); if (subscribed) pollCamera();
      } else if (ready && ['camera_status','camera_result'].includes(m?.type)) {
        void handleCamera(ws, m);
      } else if (ready && m?.type === 'buttons') {
        handleButtons(ws, m);
      } else if (ready && m?.type === 'barcode') {
        if (mayReceive(ws)) void handleScan(ws, m);
        else if (!active() && sentPresence !== false) syncPresence();
      }
    };
    ws.onerror = () => {
      if (current(ws)) onState('connection-error', 'Проверьте сервис и разрешение Chrome');
    };
    ws.onclose = event => {
      if (socket !== ws) return;
      socket = null; ready = false; subscribed = false; sentPresence = null; cameraSupported = false;
      servicesQuerySupported = false; resetButtons(); rejectServices('services_disconnected');
      resetTimers(); notifyCamera();
      if ([1003, 1008, 1009].includes(event.code)) {
        enabled = false; onState('protocol-error', event.code); return;
      }
      scheduleReconnect();
    };
  }

  function updatePresence() {
    if (!enabled || suspended || disposed) return;
    if (document.visibilityState !== 'visible') {
      clearTimeout(reconnect); reconnect = null;
    } else if (!socket) {
      clearTimeout(reconnect); reconnect = null;
      connect();
    }
    syncPresence();
  }
  function suspendPage() { suspended = true; disconnect(); if (enabled) onState('inactive'); }
  function resumePage() { suspended = false; updatePresence(); }

  const listeners = [
    [document, 'visibilitychange', updatePresence],
    [window, 'focus', updatePresence], [window, 'blur', updatePresence],
    [document, 'freeze', suspendPage], [document, 'resume', resumePage],
    [window, 'pagehide', suspendPage], [window, 'pageshow', resumePage]
  ];
  for (const [target, event, fn] of listeners) target.addEventListener(event, fn);

  function start() {
    if (disposed || enabled) return;
    enabled = true; attempts = 0;
    updatePresence();
  }
  function stop() { enabled = false; disconnect(); onState('stopped'); }
  function dispose() {
    disposed = true;
    stop();
    for (const [target, event, fn] of listeners) target.removeEventListener(event, fn);
  }
  notifyCamera();
  return { start, stop, dispose, requestCamera, cancelCamera, getCameraState, getServices, setButtons, getButtons };
}
```

### 6.1. Использование в рабочем проекте

Подключить модуль один раз на документ. Например, на странице формы WMS:

```html
<button id="scanner-connect" type="button">Подключить сканер</button>
<button id="scanner-disconnect" type="button">Отключить сканер</button>
<p id="scanner-status" role="status"></p>
<p id="scanner-last"></p>
<button id="camera-request" type="button" disabled>Сканировать камерой</button>
<a id="camera-launch" hidden>Открыть камеру</a>
<button id="camera-cancel" type="button" disabled>Отменить запрос</button>
<p id="camera-status" role="status"></p>
<script type="module" src="./wms-scanner.js"></script>
```

Файл `wms-scanner.js` (пример; URL и контракт бизнес-API заменить на реальные):

```js
import { createMyaskoScanClient } from './myasko-scan.js';

const status = document.getElementById('scanner-status');
const last = document.getElementById('scanner-last');
const labels = {
  connecting: 'Подключение к МясКо Scan…',
  'awaiting-ready': 'Ожидание готовности сервиса…',
  'awaiting-subscription': 'Ожидание активной подписки…',
  active: 'Сканер подключён, ожидаем сканирование',
  inactive: 'Страница неактивна, приём приостановлен',
  offline: 'Нет связи со сканером',
  reconnecting: 'Восстановление связи…',
  'connection-error': 'Проверьте сервис и разрешение Chrome',
  'processing-error': 'Ошибка обработки, скан не подтверждён',
  'protocol-error': 'Ошибка протокола',
  'incompatible-protocol': 'Обновите МясКо Scan',
  stopped: 'Сканер отключён'
};
const scanner = createMyaskoScanClient({
  url: 'ws://127.0.0.1:8765/scan',
  onState(state) { status.textContent = labels[state] ?? state; },
  onCameraState(state) {
    document.getElementById('camera-request').disabled = !state.canRequest;
    document.getElementById('camera-cancel').disabled = !state.canCancel;
    const link = document.getElementById('camera-launch');
    link.hidden = !state.launchUrl;
    if (state.launchUrl) link.href = state.launchUrl;
    else link.removeAttribute('href');
    document.getElementById('camera-status').textContent =
      (state.autoLaunching ? 'Камера открывается автоматически…' : state.status) + (state.code ? ' · ' + state.code : '');
  },
  async processScan(scan) {
    // Это условный API проекта, НЕ endpoint приложения МясКо Scan.
    const response = await fetch('/api/scans', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        id: scan.id,
        barcode: scan.text,
        receivedAt: scan.receivedAt,
        source: scan.source,
        format: scan.format
        // При необходимости передать согласованный контекст документа/операции.
      })
    });
    // Контракт условного API: 2xx означает, что обработка/приём устойчиво сохранены,
    // включая уже обработанный id. Если API возвращает бизнес-ошибку в 2xx,
    // необходимо отдельно проверить результат из тела ответа.
    if (!response.ok) throw new Error(`WMS HTTP ${response.status}`);
    last.textContent = scan.text;
  }
});

// Явное действие пользователя подходит и для первого разрешения loopback в Chrome.
document.getElementById('scanner-connect').onclick = () => scanner.start();
document.getElementById('scanner-disconnect').onclick = () => scanner.stop();
document.getElementById('camera-request').onclick = () => scanner.requestCamera();
document.getElementById('camera-cancel').onclick = () => scanner.cancelCamera();
// В SPA: scanner.stop() при выходе с формы; scanner.dispose() при удалении модуля.
```

После предоставления разрешения Chrome можно запускать `scanner.start()` автоматически при открытии нужного экрана (см. раздел 7). Если используются React/Vue и другие фреймворки, адаптировать управление жизненным циклом, но сохранить единственный экземпляр клиента, handshake, presence, subscription, heartbeat, ACK, reconnect и очистку обработчиков.

## 7. Внешний WMS-сайт и ограничения Chrome

Встроенная диагностическая страница работает в loopback-origin. Для внешнего сайта (в том числе внутренней корпоративной WMS) нужен отдельный контроль разрешений браузера:

- Размещать внешний веб-интерфейс в защищённом контексте HTTPS. В современных Chrome доступ из внешнего origin к loopback может запрашивать отдельное разрешение Local Network Access / Loopback network; это политика браузера, а не авторизация сервера МясКо Scan. На старых версиях Chrome возможны иные ограничения Mixed Content. Проверить на целевой версии Chrome Android и прошивке.
- Использовать точный URL `ws://127.0.0.1:8765/scan`. В актуальных версиях Chrome для буквального loopback IP возможен `ws://` с HTTPS-страницы при разрешённом доступе; не подменять на `wss://` без изменения нативного сервера.
- Если страница использует Content-Security-Policy, добавить нужный WebSocket URL (origin) в её `connect-src`, сохранив существующие разрешённые источники. Пример части заголовка: `connect-src 'self' ws://127.0.0.1:8765`. При ином порте согласовать конфигурацию CSP. Обычные CORS/PNA-заголовки не заменяют LNA-разрешение WebSocket.
- Предпочтительна верхнеуровневая страница. Если WMS использует cross-origin iframe, отдельно учесть разрешения `loopback-network` через Permissions-Policy/`allow` и фактическую видимость/фокус дочернего документа. Не устанавливать несколько конкурирующих клиентов в родительской и дочерней страницах.
- Для внешней страницы при первом подключении показать кнопку и пояснить, что Chrome требуется доступ к локальному драйверу. При отказе в разрешении остановить попытки кнопкой отключения/прикладным контролем и предложить изменить разрешение сайта в Chrome. Не требовать отключения защиты браузера или запуска с небезопасными флагами.

Пример предварительной проверки разрешения для внешнего HTTPS-сайта (при неизвестном API использовать явную кнопку подключения):

```js
async function getLoopbackPermission() {
  try {
    const permission = await navigator.permissions.query({ name: 'loopback-network' });
    return permission.state; // granted | prompt | denied
  } catch {
    return 'prompt'; // браузер не поддерживает проверку — подключение по клику
  }
}

// scanner — экземпляр из раздела 6.1; кнопка подключения остаётся доступной.
const permission = await getLoopbackPermission();
if (permission === 'granted') scanner.start();
if (permission === 'denied') {
  status.textContent = 'Разрешите сайту доступ к loopback в настройках Chrome';
}
```

Внешний сайт не получает доступ к Android Broadcast напрямую. В данном проекте использовать `new WebSocket(url)` с буквальным адресом `127.0.0.1`: протокол МясКо Scan не требует subprotocol или дополнительных сетевых опций. Возможности новых перегрузок WebSocket зависят от версии Chrome; их поддержка описана, например, в [Chrome 154 release notes](https://developer.chrome.com/release-notes/154). Для первичной диагностики всегда проверять встроенный loopback HTTP-адрес: он исключает различия конфигурации внешнего сайта.

### Модель доверия и границы ответственности

Оба сервера МясКо Scan слушают только `127.0.0.1`. Проверяются Host и путь, но не Origin, токен, пароль или подлинность клиента. Любая локальная программа или страница, которой Chrome разрешил доступ к этому адресу, потенциально может объявить себя активным получателем, прочитать очередь и подтвердить события. Это осознанная модель для выделенного доверенного ТСД; `presence` не является механизмом безопасности. Не открывать сервер в LAN. Веб-приложение должно иметь собственную штатную авторизацию WMS независимо от локального протокола. Не передавать данные сканирования сторонним сервисам и не сохранять чувствительные коды в общедоступные логи.

## 8. Ошибки и диагностика

| Признак | Действие |
|---|---|
| WebSocket не подключается | Открыть МясКо Scan, проверить статус сервиса, порты, точный URL и разрешение Chrome; открыть встроенную тестовую страницу |
| `onopen`, но нет `ready` | Проверить, что подключение к нужному серверу и версии; по тайм-ауту закрыть соединение и повторить |
| `protocol !== 2` | Обновить Android-приложение и клиент до совместимых версий; не продолжать обработку |
| `ready` есть, но нет `subscription:true` | Проверить `presence:true`, фокус/видимость документа, другой активный клиент и heartbeat |
| `subscription:true`, но нет сканов | Проверить Broadcast Action, Extra, режим iScan и тестовый ADB Broadcast |
| Один и тот же ID повторяется каждые ~5 с | Проверить ошибки прикладной записи, активность подписки и отправку ACK с точным ID |
| Последующие сканы не поступают | Проверить обработку головы FIFO и наличие принятого сервером ACK |
| Встроенная страница работает, WMS — нет | Проверить CSP, HTTPS, loopback-разрешение, политики Chrome, адрес/порт в конфигурации WMS |
| После сворачивания или перезапуска сервиса нет связи | Проверить ограничения Android, запустить МясКо Scan, дождаться переподключения Chrome |

Клиент отправляет короткие текстовые JSON-сообщения: `presence`, `ack` и, при наличии cameraScan, `camera_scan`, `camera_get`, `camera_cancel`, `camera_ack`. В текущей реализации сервер ограничивает входящий текст 4096 символами; дополнительно настроен предел WebSocket frame для входящих данных 16384 байта. Некорректный JSON, неподдерживаемый тип сообщения или неверный тип `active` могут привести к закрытию с кодом 1008; бинарные сообщения отклоняются кодом 1003, слишком большие входящие сообщения — 1009 или ошибкой протокола библиотеки. При таких ошибках следует прекратить автоматический цикл повторов и показать диагностику. Браузер может сообщить только общий код 1006/`error` при сетевом или permission-сбое; не утверждать в интерфейсе точную причину, если она неизвестна.

## 9. Приёмочные испытания интеграции

### 9.1. Подготовка и контрольный скан

Временно установить в МясКо Scan тестовые значения (не заводские значения iData):

```text
Action = com.example.idatawebview.SCAN
Extra  = data
Port   = 8765
```

Запустить сервис, открыть на ТСД `http://127.0.0.1:8766/scanner-test.html`. На ПК с ADB и USB-отладкой выполнить:

```sh
adb shell am broadcast -a com.example.idatawebview.SCAN -p com.example.idatawebview --es data "4601234567890"
```

После успешной проверки встроенной страницы выполнить те же испытания в целевом веб-приложении. Затем вернуть фактические параметры iData и проверить аппаратный сканер.

### 9.2. Обязательный чек-лист

- [ ] При открытии страницы соединение устанавливается, получены `ready` с protocol 2 и активная `subscription`.
- [ ] Штрихкод появляется без фокуса в поле ввода; фокус документа сохраняется.
- [ ] Один скан успешно обрабатывается и подтверждается; очередь Android уменьшается.
- [ ] Два физических скана одного текста с разными ID создают две самостоятельные операции.
- [ ] Ведущие нули, пробелы, GS, CR/LF, кириллица, кавычки и обратные слеши передаются без изменения.
- [ ] При открытых двух или более вкладках новый скан обрабатывается только активной страницей; после переключения — новым получателем. Проверять операции или отдельные счётчики вкладок, а не общий журнал localStorage.
- [ ] При уходе в другую программу Chrome не обрабатывает новые события; Android сохраняет их. При возвращении активная страница получает FIFO.
- [ ] При прекращении heartbeat сервер снимает подписку примерно после 8–9 секунд, если страница не восстановила её. При возвращении клиента подписка восстанавливается.
- [ ] При закрытии сокета/перезапуске сервиса клиент переподключается; не создаются параллельные сокеты и таймеры на одном документе.
- [ ] При ошибке WMS или хранилища ACK не отправляется, тот же ID приходит повторно примерно через 5 секунд.
- [ ] При повторе уже сохранённого ID складская операция не дублируется, но отправляется ACK.
- [ ] При переключении вкладки во время незавершённой записи устаревшая вкладка не отправляет ACK; повтор обрабатывается идемпотентно.
- [ ] При смене формы, маршрута, складского документа или пользователя накопленный скан не применяется к неверному бизнес-контексту.
- [ ] При несовместимом протоколе показана ошибка, сканы не обрабатываются.
- [ ] Проверены разрешение и отказ в разрешении loopback для внешнего HTTPS-сайта, а также реальная CSP проекта; встроенный тест остаётся рабочим.
- [ ] После перезапуска Chrome и восстановления страницы нет повторного списания/прихода по ранее обработанным ID.
- [ ] Проверена работа реального ТСД iData на используемой версии Android/Chrome, в том числе переходы Home, смена вкладок и возврат из системного диалога.

### 9.3. Дополнительные проверки обычной камеры

- [ ] `ready.cameraScan` истинно, если камера заявлена системой; старый драйвер не получает команд расширения.
- [ ] В настройках МясКо Scan предоставить CAMERA и отображение поверх других приложений, включить автооткрытие, сохранить. В активной вкладке нажать «Сканировать камерой» один раз; проверить, что без дополнительного нажатия открылась камера. Проверить закрытие и возврат Chrome после считывания EAN-13, QR и Data Matrix.
- [ ] Отключить автооткрытие или отозвать специальное разрешение. Запрос должен показать ссылку/уведомление для ручного запуска. При блокировке Android проверить появление ручного варианта после grace-периода; повторный `camera_scan` с тем же ID не открывает второй сеанс. Проверить звук и выбранный тайм-аут.
- [ ] Отказать в разрешении CAMERA; получить `camera_result: error`, `code: permission_denied` (после возврата в Chrome).
- [ ] Нажать «Назад» на экране камеры, проверить отмену; не открывать камеру после истечения 120 с, проверить тайм-аут.
- [ ] Свернуть Chrome при открытии камеры; искусственно разорвать WebSocket, вернуться в ту же вкладку, получить результат с тем же requestId. Другая вкладка без этого ID не должна получить событие.
- [ ] Отказ WMS/хранилища → нет camera_ack, повтор camera_get возвращает тот же ID. После успешной обработки и ACK camera_get возвращает not_found.
- [ ] Два одновременно запрошенных сеанса → busy для второго; переключение вкладок не ограничивает число клиентов.
- [ ] Перезапустить сервис во время незавершённого сеанса → not_found. Проверить сохранность аппаратной FIFO при этом.
- [ ] Проверить на целевом ТСД поведение deep link, разрешения, системных уведомлений и возврата из Activity; при kiosk/MDM проверить разрешённость запуска внешних Activity.

## 10. Указания разработчикам и AI-агентам

Для воспроизведения или сопровождения всего решения используйте [полный промпт МясКо Scan 3.4](myasko-scan-solution-prompt-ru.md). Он содержит границы архитектуры, требования к Android и Chrome, примеры обмена камерой, порядок сборки и критерии приёмки. При интеграции только веб-страницы сохраняйте этот контракт Android без самостоятельной смены протокола.

При реализации функции сканирования в новом веб-проекте использовать данный документ как контракт с существующим Android-драйвером. Для обычной камеры использовать раздел 3.6, включать кнопку только при cameraScan и активной подписке, сохранять requestId для возврата из Activity, поддерживать автооткрытие (`autoLaunching`), показывать отдельную intent-ссылку только как резервный вариант и использовать camera_ack. Не использовать отдельное WebSocket-подключение для камеры. Не менять протокол Android и не добавлять альтернативные интерфейсы без отдельного согласования. Реализовать единый модуль сканера (адаптер), вызывающий прикладную функцию `processScan(scan)` / `onBarcode(scan)`, управлять им из жизненного цикла страницы и отделить обработку бизнес-данных от транспорта. Показывать состояние подключения и обработки; `active` означает назначенную подписку и готовность принимать сканы, а не только открытый сокет. Протокол ACK, heartbeat и дедупликация обязательны. Предусмотреть явное подключение/отключение, конфигурируемый локальный порт и проверку разрешения Chrome. Не подтверждать события до принятия их в согласованное постоянное хранилище. Не генерировать сканы через клавиатуру в дополнение к WebSocket, чтобы не создавать двойную обработку.

В принимающем проекте дополнительно определить: API учётной системы, бизнес-результат успешного скана, правила работы с накопленной очередью, контекст операции, обработку отказов, допустимые маршруты сканирования и долговечное хранилище ID. Эти параметры не определены Android-протоколом.

## 11. Основание и ограничения спецификации

Контракт аппаратного сканера основан на версии 3.2 (`idata-websocket-to-myasko-scan.patch`); раздел 3.6 и камера — на версии 3.4 после применения `myasko-scan-camera-autolaunch.patch` к 3.3. Источники внутри проекта:

- `app/src/main/java/com/example/idatawebview/LocalScannerServer.kt` — handshake, протокол 2, реестр клиентов, lease, ACK, повторная доставка, HTTP-сервер.
- `app/src/main/java/com/example/idatawebview/ScanQueue.kt` — формат `ScanEvent`, SQLite, FIFO.
- `app/src/main/java/com/example/idatawebview/ScannerConfig.kt` — порты и валидность настроек.
- `app/src/main/java/com/example/idatawebview/ScannerService.kt` — BroadcastReceiver, входные данные, ограничения размера, Foreground Service.
- `app/src/main/assets/scanner-test.html` — действующий эталон тестовой страницы, локальной подписки и камеры.
- `CameraRequests.kt`, `CameraOptions.kt`, `CameraScanActivity.kt`, `ScannerApplication.kt`, `MainActivity.kt`, `ScannerPrefs.kt` — состояние камеры, настройки, Activity, автооткрытие и уведомление; `examples/myasko-scan.js` — ES-модуль для веб-проектов.
- `app/src/main/java/com/example/idatawebview/MainActivity.kt`, `StartMinimize.kt` — запуск и сворачивание.

Внешняя документация для веб-разработчиков:

- [Chrome for Developers — Local Network Access](https://developer.chrome.com/docs/modern-web-guidance/guides/security/local-network-access) — разрешения loopback, WebSocket и HTTPS.
- [Chrome for Developers — Chrome 147 beta: WebSocket LNA](https://developer.chrome.com/blog/chrome-147-beta) — расширение LNA на WebSocket.
- [MDN — Document.visibilityState](https://developer.mozilla.org/en-US/docs/Web/API/Document/visibilityState).
- [MDN — Document.hasFocus()](https://developer.mozilla.org/en-US/docs/Web/API/Document/hasFocus).

Историческая проверка подготовки спецификации 3.4: накопительный патч применён к отдельной распакованной копии исходного проекта; встроенный `tests/browser-contract.cjs` успешно выполнен. Референсный ES-модуль из раздела 6 прошёл проверку синтаксиса и отдельные Node.js-тесты с моделями DOM и WebSocket: handshake, активная подписка, защита от параллельного повтора, отсутствие ACK при ошибке и скрытии, позднее сообщение, восстановление страницы, очистка клиента, несовместимый протокол. Эти тесты не заменяют проверку в реальном браузере.

Данный файл описывает контракт исходного кода и рекомендуемые требования принимающего веб-приложения. Проверки 3.4: `node tests/browser-contract.cjs`, `node tests/integration-module.cjs` (в том числе асинхронная WMS-обработка и отказ ACK при потере активности), Kotlin-тесты CameraRequests/CameraOptions и JVM smoke через реальное loopback-соединение с имитацией открытия и результата Activity, включая одноразовый запуск, переход в ручной режим и отказ запоздавшему запуску. Нативная камера, сборка APK и Chrome Android требуют проверки на ТСД. URL `/api/scans`, конкретные бизнес-операции и схема авторизации WMS в примере условны. Foreground Service не гарантирует приём при принудительной остановке Android, выгрузке процесса, отказе SQLite или неработающем сканере; ограничений размера всей очереди в текущем коде нет, но объём памяти устройства конечен. Проверка реальной сборки APK, Chrome Android и аппаратного iData в исходной среде не выполнена. Для расширения 3.5 тесты добавлены, но их повторный запуск не подтверждён; актуальные результаты см. в STATE.md. Перед внедрением необходимо пройти приёмочные испытания на целевой модели ТСД.


## Аппаратные кнопки (промежуточный этап 3.6)

`ready.buttonsSubscription: true` объявляет поддержку расширения. Протокол остаётся 2, только 127.0.0.1, без авторизации. Android: в «Передаваемые кнопки» включить передачу, выбрать локальный профиль, при необходимости разрешить блокировку и указать пакеты активных приложений (по умолчанию Chrome); затем вручную включить службу специальных возможностей. Служба не читает содержимое окон или текст. Перехват не действует на заблокированном экране, вне разрешённого приложения или при отсутствии действующей подписки. Проверка пакета активного окна не удостоверяет владельца сокета; риск постороннего локального клиента принят владельцем. Определение фокуса/парольного поля зависит от Android и приложения; текстовые и цифровые клавиши, модификаторы и защищённые системные клавиши исключены по белому списку независимо от фокуса.

```json
{"type":"presence","active":true,"buttons":{"function":"block","confirmation":"pass"}}
```

Поле `buttons`: false — выключить; true — локальный профиль; отсутствует — локальный профиль только при включённой автоподписке; объект — режимы по группам, пропущенные группы off. `subscription.buttons` сообщает согласованные режимы всех шести групп. Разрешение block без локального согласия понижается до pass. Поддерживаются F1–F12, PROG_RED/GREEN/YELLOW/BLUE, DPAD-навигация, ENTER/DPAD_CENTER, VOLUME_UP/DOWN. Группа scan пока off: универсального кода триггера нет, необходим проверенный адаптер производителя. Неизвестные коды не передаются. Аппаратная клавиатура определяется эвристически, доступность каждой кнопки не гарантируется.

```json
{"type":"buttons","group":"function","keyCode":131,"keyName":"KEYCODE_F1","scanCode":59,"action":"down","repeatCount":0,"blocked":false,"source":"accessibility","receivedAt":1798012800000}
```

Событие только исходному действующему подписчику, best effort, без ACK, RAM FIFO, повторной доставки и записи в постоянное хранилище; при занятом транспортном буфере, ошибке отправки, потере получателя, истечении lease или остановке сервиса штатная обработка. `services_get` добавляет boolean `buttons`, `buttonsPermissionGranted`, `hardwareKeyboard` и string `buttonsSource` (accessibility/none). `buttonsPermissionGranted` означает фактически подключённую службу, а `buttons` — локальное разрешение, подключённую службу и обнаруженную физическую клавиатуру, не доказательство поддержки конкретного ТСД. ES-модуль: опция onButtons(event), setButtons(profile), getButtons() — эффективные режимы. Старым серверам поле buttons не посылается. Диагностическая страница показывает до 40 последних событий кнопок только в памяти страницы. Отдельная проверка Android и кодов iData/ATOL/Urovo/M3 обязательна.


## Разделы настроек и отдельная диагностика (промежуточный этап 3.6)
Экран MainActivity разделён на пять вкладок: Общий, Аппаратный сканер, Камера, Bluetooth, Кнопки. Переключение не пересоздаёт поля; выбранная вкладка восстанавливается при пересоздании Activity. Общий: порт, запуск/остановка и состояние сервиса. Аппаратный сканер: Broadcast Action/Extra, сохранение и запуск. Камера и Кнопки сохраняют прежние локальные настройки и разрешения. Bluetooth: пока только раздел со статусом и переходом к диагностике, SPP/RFCOMM не реализован. Список пакетов кнопок не изменён. Требование Action/Extra для запуска также пока сохранено.

| Раздел | HTTP-путь (порт WS + 1) |
| --- | --- |
| Аппаратный сканер | /hardware-test.html |
| Камера | /camera-test.html |
| Bluetooth | /bluetooth-test.html |
| Кнопки | /buttons-test.html |

У каждой страницы собственный URL и специализированный интерфейс. Все четыре адреса и прежние /, /scanner-test.html используют общий HTML/JS asset scanner-test.html с выбором режима по пути. Общий диагностический адрес сохранён для совместимости, отдельная тестовая страница для вкладки «Общий» не добавлена. HTTP остаётся только IPv4 loopback, разрешены только перечисленные пути, GET, точный Host; существующие заголовки безопасности сохранены. WebSocket protocol 2 не менялся.

Каждая диагностическая страница использует общую активную подписку. На аппаратной, камерной и Bluetooth-страницах показаны только сканы соответствующего source; на странице кнопок только журнал кнопок в RAM и настройки подписки. Камера не запрашивается с других специализированных страниц, buttons на них явно false, если расширение поддерживается. Скан другого источника не теряется: сохраняется в существующем общем localStorage-журнале (до 500 записей суммарно), ACK после успешного сохранения, доступен через «Все тесты». Очистка специализированного журнала удаляет только записи его источника. Кнопки по-прежнему без ACK, постоянного хранения и повтора.

Проверки: синтаксис HTML/JS и тестов проверен; все пять групп tests/browser-contract.cjs прошли в моделируемой JS-среде с адаптерами Node fs/vm/assert/URL/crypto и существующими моделями DOM/WS, включая четыре специализированных адреса, фильтрацию, очистку, camera_ack, buttons и отсутствие Bluetooth API. Это не запуск настоящего Node/Chrome или HTTP-сервера на Android. Полная Android-сборка, проверка расположения вкладок и физический ТСД не выполнены. Версия 3.5/8 сохранена до завершения 3.6.


## Утверждённая редакция профилей кнопок и диагностики
Данный раздел заменяет прежние правила автоматической подписки, общего разрешения block, списка пакетов и off для пропущенных групп. Единственный локальный выключатель buttons_enabled немедленно отключает передачу и блокировку; профиль скрывается, сохранённые режимы остаются. При включении локальный профиль действует для активного подписчика по умолчанию. Android AccessibilityService требует явного разрешения; текстовые клавиши, защищённые системные клавиши и заблокированный экран исключены. Авторизации и списка пакетов нет; риск постороннего локального клиента принят владельцем.

presence.buttons: объект переопределяет только указанные группы локального профиля, включая block; отсутствующие группы наследуются. false отключает кнопки для данного сокета, true явно возвращает локальный профиль. Отсутствие поля сохраняет ранее переданный профиль этого сокета, для нового сокета используется локальный. Потеря lease, фокуса или смена активного подписчика прекращает доставку/блокировку, но не удаляет профиль открытого сокета; закрытие сокета удаляет профиль. Клиентский JS может заново отправить собственную конфигурацию при reconnect. subscription.buttons сообщает эффективные режимы. Android показывает источник и текущие режимы, обновляя их при открытом экране. Группа scan пока не поддерживается.

Четыре самостоятельных файла hardware-test.html, camera-test.html, bluetooth-test.html, buttons-test.html и совместимый scanner-test.html используют scanner-common.js и scanner-common.css. Описания в details без open. HTTP обслуживает только перечисленные файлы на 127.0.0.1 с точным Host, GET, MIME для HTML/JS/CSS, CSP self для скриптов. Bluetooth SPP ещё не реализован.

Проверка: пять групп browser-contract.cjs прошли в моделируемой JS-среде с адаптерами Node и DOM/WS, включая частичный профиль и сохранение его при потере фокуса. Синтаксис ES-модуля и integration-module.cjs проверен. Kotlin-тест обновлён, но не запускался; полная сборка Android и физическое тестирование не выполнены. Проверка реального сервера на сохранение профиля при lease/смене вкладки остаётся задачей приёмки. Версия 3.5/8, protocol 2.


## Дополнительные группы физических кнопок
Добавлены numeric, editing, alphabetic, modifiers, symbols; по умолчанию off, общие режимы pass/block/off. Парольный фокус не фильтруется по решению владельца; внешний клиент обязан управлять профилем и не сохранять чувствительный ввод. Передаются физические KeyCode, не результирующий текст; Fn и сочетания зависят от прошивки. Системные защищённые клавиши и scan без адаптера не добавлены. Журнал перенесён выше сворачиваемых настроек. Синтаксис JS проверен, APK и физические тесты не выполнены.


## Локальная диагностика клавиш
Владелец подтвердил numeric и editing на iData; alphabetic и modifiers не сработали, причина неизвестна. Во вкладке «Кнопки» добавлен явный режим диагностики через Activity.dispatchKeyEvent, включая неизвестные KeyCode и виртуальные источники, ScanCode, MetaState, UnicodeChar, action, repeatCount, группу и источник. Последние 40 записей только в памяти Activity. При диагностике AccessibilityService не отправляет и не блокирует события. Диагностика не потребляет события, прекращается при смене вкладки, потере фокуса, паузе или уничтожении Activity. Не видит события, которые прошивка/IME/Android не доставляют Activity. Проверка: начать, нажать цифры, Fn и сочетания, остановить; убедиться в отсутствии WS событий и остановке при уходе. APK и тесты не запускались.


## AccessibilityService — диагностика 24.12.2026
На iData Android 11/API 30 владелец подтвердил 6/6 сценариев: Chrome, обычное закрытие/открытие, перезапуск WS, блокировка/разблокировка, перезагрузка с сохранением разрешения, кнопки после перезагрузки. После force-stop наблюдались DEAD/Crashed при сохранённом разрешении; ручное переключение не помогло, чистая перезагрузка без Android Studio восстановила службу. После обновления APK ещё не проверено. Не обходить force-stop. При необходимости выключить/включить службу, затем перезагрузить ТСД и запустить вручную. Logcat: adb logcat -s MyaskoButtons. Журнал только жизненного цикла, без клавиш. Новый необязательный boolean buttonsAccessibilityEnabled отражает системную настройку; прежний buttonsPermissionGranted сохраняет смысл фактического подключения, protocol 2 без изменения. Старый сервер: настройка неизвестна. Профили и перезапуск WS без изменений. F1–F12, 0–9, Backspace/Delete подтверждены владельцем; остальные группы и адаптеры отложены до появления других устройств, существующее поведение не меняется. Новая сборка и приёмка интерфейса ещё не выполнены.

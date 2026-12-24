'use strict';
// Protocol 2: ready -> presence -> subscription -> barcode -> ack.
const detached = new Map();
const $ = id => {
  const node = document.getElementById(id);
  if (node) return node;
  if (!detached.has(id)) detached.set(id, document.createElement('div'));
  return detached.get(id);
};
const pageRoutes = {
  '/hardware-test.html': ['hardware','Аппаратный сканер','navHardware'],
  '/camera-test.html': ['camera','Камера','navCamera'],
  '/bluetooth-test.html': ['bluetooth','Bluetooth','navBluetooth'],
  '/buttons-test.html': ['buttons','Аппаратные кнопки','navButtons']
};
const [pageMode, pageName, navId] = pageRoutes[location.pathname] || ['all','Все тесты','navAll'];
const cameraPage = pageMode === 'all' || pageMode === 'camera';
const buttonsPage = pageMode === 'all' || pageMode === 'buttons';
function matchesPage(scan) {
  return pageMode === 'all' ||
    (pageMode === 'hardware' && (scan.source === 'broadcast' || scan.source == null)) ||
    (pageMode === 'camera' && scan.source === 'camera') ||
    (pageMode === 'bluetooth' && scan.source === 'bluetooth');
}
function visibleHistory() { return history.filter(matchesPage); }
function sourceLabel(scan) {
  if (scan.source === 'camera') return 'Камера · ' + (scan.format || '');
  if (scan.source === 'bluetooth') return 'Bluetooth';
  if (scan.source === 'broadcast' || scan.source == null) return 'Broadcast';
  return 'Другой источник';
}
function configurePage() {
  document.title = 'МясКо Scan · ' + pageName;
  $('pageTitle').textContent = 'МясКо Scan · ' + pageName;
  const nav = $(navId);
  if (typeof nav.setAttribute === 'function') nav.setAttribute('aria-current','page');
  if ($('buttonsSection')) $('buttonsSection').hidden = !buttonsPage;
  if ($('cameraSection')) $('cameraSection').hidden = !cameraPage;
  if ($('bluetoothSection')) $('bluetoothSection').hidden = pageMode !== 'bluetooth';
  $('lastSection').hidden = pageMode === 'buttons';
  $('historySection').hidden = pageMode === 'buttons';
  if (pageMode !== 'all') {
    $('sourceNotice').hidden = false;
    $('sourceNotice').textContent = 'Тестовая страница занимает активную подписку. Сканы других источников сохраняются с ACK в общем журнале, но здесь не показываются. Для просмотра откройте «Все тесты».';
    $('historyDescription').textContent = 'Показаны только сканы этого источника из общего журнала (до 500 записей суммарно). Очистка удаляет только показанный источник. ACK отправляется после сохранения.';
  }
}
const storageKey = 'idata.websocket.scans.v1';
const MAX_HISTORY = 500;
let history = [];
let socket = null, desired = false, serverReady = false;
let retryTimer = null, readyTimer = null, heartbeatTimer = null, attempt = 0;
let suspended = false, presenceSent = null, subscribed = false, tabCount = 0;
const HEARTBEAT_MS = 2000;
let servicesQuery = false, servicesId = null, servicesTimer = null;
const buttonGroups = ['function','programmable','navigation','confirmation','scan','volume','numeric','editing','alphabetic','modifiers','symbols'];
const buttonModes = ['off','pass','block'];
let buttonsSupported = false, effectiveButtons = {}, buttonJournal = [], pressJournal = [], appliedButtons = true;
function requestedButtons() {
  if ($('buttonsProfile').value === 'local') return true;
  if ($('buttonsProfile').value !== 'custom') return false;
  return Object.fromEntries(buttonGroups.filter(g => buttonModes.includes($('button_'+g).value)).map(g => [g, $('button_'+g).value]));
}
function buttonsStatus() {
  $('buttonsStatus').textContent = !serverReady ? 'Нет связи' : !buttonsSupported ? 'Сервер не поддерживает кнопки' :
    !subscribed || !isActivePage() ? 'Нет активной подписки' :
    buttonGroups.map(g => g + ': ' + (effectiveButtons[g] || 'off')).join(' · ');
  $('buttonsApply').disabled = !serverReady || !buttonsSupported;
}
function resetButtons() { buttonsSupported = false; effectiveButtons = {}; buttonsStatus(); }
function buttonDescription(msg) {
  if (/^KEYCODE_F(?:[1-9]|1[0-2])$/.test(msg.keyName)) return 'Функциональная кнопка ' + msg.keyName.slice(8);
  if (/^KEYCODE_(?:NUMPAD_)?[0-9]$/.test(msg.keyName)) return 'Цифра ' + msg.keyName.slice(-1);
  if (/^KEYCODE_[A-Z]$/.test(msg.keyName)) return 'Буква ' + msg.keyName.slice(-1);
  const names = {
    KEYCODE_DEL: 'Удаление символа (Backspace)', KEYCODE_FORWARD_DEL: 'Delete',
    KEYCODE_FUNCTION: 'Fn', KEYCODE_SHIFT_LEFT: 'Shift (левый)', KEYCODE_SHIFT_RIGHT: 'Shift (правый)',
    KEYCODE_ALT_LEFT: 'Alt (левый)', KEYCODE_ALT_RIGHT: 'Alt (правый)',
    KEYCODE_CTRL_LEFT: 'Ctrl (левый)', KEYCODE_CTRL_RIGHT: 'Ctrl (правый)',
    KEYCODE_META_LEFT: 'Meta (левый)', KEYCODE_META_RIGHT: 'Meta (правый)',
    KEYCODE_CAPS_LOCK: 'Caps Lock', KEYCODE_NUM_LOCK: 'Num Lock',
    KEYCODE_STAR: 'Звёздочка (*)', KEYCODE_POUND: 'Решётка (#)', KEYCODE_PLUS: 'Плюс (+)',
    KEYCODE_MINUS: 'Минус (-)', KEYCODE_EQUALS: 'Равно (=)', KEYCODE_SPACE: 'Пробел',
    KEYCODE_COMMA: 'Запятая', KEYCODE_PERIOD: 'Точка', KEYCODE_SLASH: 'Косая черта',
    KEYCODE_BACKSLASH: 'Обратная косая черта', KEYCODE_SEMICOLON: 'Точка с запятой',
    KEYCODE_APOSTROPHE: 'Апостроф', KEYCODE_GRAVE: 'Обратный апостроф',
    KEYCODE_LEFT_BRACKET: 'Левая квадратная скобка', KEYCODE_RIGHT_BRACKET: 'Правая квадратная скобка',
    KEYCODE_AT: 'Собака (@)', KEYCODE_NUMPAD_ENTER: 'Enter (цифровая клавиатура)',
    KEYCODE_NUMPAD_DIVIDE: 'Деление (/)', KEYCODE_NUMPAD_MULTIPLY: 'Умножение (*)',
    KEYCODE_NUMPAD_SUBTRACT: 'Минус (-)', KEYCODE_NUMPAD_ADD: 'Плюс (+)',
    KEYCODE_NUMPAD_DOT: 'Точка', KEYCODE_NUMPAD_COMMA: 'Запятая', KEYCODE_NUMPAD_EQUALS: 'Равно (=)',
    KEYCODE_NUMPAD_LEFT_PAREN: 'Левая круглая скобка', KEYCODE_NUMPAD_RIGHT_PAREN: 'Правая круглая скобка',
    KEYCODE_PROG_RED: 'Красная программируемая кнопка',
    KEYCODE_PROG_GREEN: 'Зелёная программируемая кнопка',
    KEYCODE_PROG_YELLOW: 'Жёлтая программируемая кнопка',
    KEYCODE_PROG_BLUE: 'Синяя программируемая кнопка',
    KEYCODE_DPAD_UP: 'Стрелка вверх', KEYCODE_DPAD_DOWN: 'Стрелка вниз',
    KEYCODE_DPAD_LEFT: 'Стрелка влево', KEYCODE_DPAD_RIGHT: 'Стрелка вправо',
    KEYCODE_ENTER: 'Enter (подтверждение)', KEYCODE_DPAD_CENTER: 'Подтверждение',
    KEYCODE_VOLUME_UP: 'Увеличение громкости', KEYCODE_VOLUME_DOWN: 'Уменьшение громкости'
  };
  return Object.hasOwn(names, msg.keyName) ? names[msg.keyName] : msg.keyName + ' (KeyCode ' + msg.keyCode + ')';
}
function handleButton(msg, ws) {
  if (!buttonsPage || !buttonsSupported || !mayReceive(ws) || !buttonGroups.includes(msg.group) ||
      !['pass','block'].includes(effectiveButtons[msg.group]) || !['down','up'].includes(msg.action) ||
      typeof msg.keyName !== 'string' || !Number.isInteger(msg.keyCode) ||
      !Number.isInteger(msg.scanCode) || !Number.isInteger(msg.repeatCount) ||
      typeof msg.blocked !== 'boolean' || msg.source !== 'accessibility') return;
  if (msg.action === 'down' && msg.repeatCount === 0) {
    pressJournal.unshift('Нажата - "' + buttonDescription(msg) + '"');
    pressJournal = pressJournal.slice(0, 40);
    $('buttonPressLog').textContent = pressJournal.join('\n');
  }
  buttonJournal.unshift(msg.keyName + ' · ' + msg.keyCode + '/' + msg.scanCode + ' · ' + msg.action +
    ' · repeat=' + msg.repeatCount + ' · ' + (msg.blocked ? 'block' : 'pass'));
  buttonJournal = buttonJournal.slice(0, 40);
  $('buttonsLog').textContent = buttonJournal.join('\n');
}
let cameraSupported = false, cameraId = null, cameraPhase = '', cameraMessage = '', cameraAutoLaunching = false;
const cameraKey = 'myasko.camera.pending.v1';
const cameraIdValid = id => typeof id === 'string' && /^[A-Za-z0-9_-]{16,80}$/.test(id);
try {
  const saved = cameraPage ? sessionStorage.getItem(cameraKey) : null;
  if (cameraIdValid(saved)) cameraId = saved;
} catch (_) {} // in-memory fallback while the document lives
function finishServices(message) {
  clearTimeout(servicesTimer); servicesTimer = null; servicesId = null;
  $('servicesStatus').textContent = message;
  $('servicesRefresh').disabled = !servicesQuery;
}
function resetServices() {
  servicesQuery = false;
  finishServices('Нет связи с сервисом');
  $('bluetoothStatus').textContent = 'Нет связи с сервисом. Bluetooth-сканирование ещё не реализовано в текущей версии.';
}
function requestServices() {
  const ws = socket;
  if (!serverReady || !servicesQuery || servicesId || !ws || ws.readyState !== WebSocket.OPEN) return;
  const bytes = new Uint8Array(16);
  crypto.getRandomValues(bytes);
  servicesId = Array.from(bytes, x => x.toString(16).padStart(2, '0')).join('');
  $('servicesStatus').textContent = 'Проверка доступных способов…';
  $('servicesRefresh').disabled = true;
  servicesTimer = setTimeout(() => finishServices('Сервис не ответил на запрос. Повторите проверку.'), 5000);
  try { ws.send(JSON.stringify({type:'services_get', requestId:servicesId})); }
  catch (_) { ws.close(); }
}
function handleServices(msg) {
  if (!servicesId || msg.requestId !== servicesId) return;
  if (![msg.hardwareScan, msg.cameraScan, msg.cameraPermissionGranted, msg.cameraAutoLaunch]
      .every(v => typeof v === 'boolean')) {
    finishServices('Некорректный ответ сервиса'); return;
  }
  const hardware = msg.hardwareScan ? 'приём готов' : 'недоступен';
  const camera = !msg.cameraScan ? 'недоступна' :
    (msg.cameraAutoLaunch ? 'автооткрытие подготовлено' :
      (msg.cameraPermissionGranted ? 'ручное открытие' : 'требуется разрешение CAMERA'));
  const buttons = typeof msg.buttons !== 'boolean' ? '' :
    ' · Кнопки: ' + (msg.buttons ? 'доступны' : 'недоступны') +
    ' · Разрешение Accessibility: ' + (typeof msg.buttonsAccessibilityEnabled !== 'boolean' ? 'неизвестно' : msg.buttonsAccessibilityEnabled ? 'включено' : 'выключено') +
    ' · Служба: ' + (msg.buttonsPermissionGranted ? 'подключена' : 'не подключена') +
    (msg.buttonsAccessibilityEnabled === true && !msg.buttonsPermissionGranted ? ' · Выключите и включите службу в настройках Android; если не помогло, перезагрузите ТСД без force-stop.' : '') +
    ' · Физическая клавиатура: ' + (msg.hardwareKeyboard ? 'есть' : 'нет');
  const bluetooth = typeof msg.bluetoothScan !== 'boolean' ? 'Bluetooth-сканирование не реализовано или сервер не поддерживает это поле' :
    !msg.bluetoothScan ? 'Bluetooth недоступен' :
    msg.bluetoothConnected === true ? 'Bluetooth подключён' : 'Bluetooth не подключён';
  $('bluetoothStatus').textContent = bluetooth;
  if (pageMode === 'hardware') finishServices('Аппаратный скан: ' + hardware);
  else if (pageMode === 'camera') finishServices('Камера: ' + camera);
  else if (pageMode === 'buttons') finishServices(buttons ? buttons.slice(3) : 'Сервер не поддерживает аппаратные кнопки');
  else if (pageMode === 'bluetooth') finishServices(bluetooth);
  else finishServices('Аппаратный скан: ' + hardware + ' · Камера: ' + camera + buttons);
}
function rememberCamera(id) {
  cameraId = id;
  try { if (id) sessionStorage.setItem(cameraKey,id); else sessionStorage.removeItem(cameraKey); } catch (_) {}
}
function cameraControls() {
  const allowed = cameraPage && cameraSupported && socket && mayReceive(socket) && socket.readyState === WebSocket.OPEN;
  $('cameraRequest').disabled = !allowed || !!cameraId;
  $('cameraCancel').disabled = !allowed || !cameraId || cameraPhase !== 'awaiting_launch';
  $('cameraLaunch').hidden = !(allowed && cameraId && cameraPhase === 'awaiting_launch' && !cameraAutoLaunching);
  if (!$('cameraLaunch').hidden) {
    $('cameraLaunch').href = `intent://camera/${cameraId}#Intent;scheme=myaskoscan;package=com.example.idatawebview;end`;
  }
  $('cameraStatus').textContent = cameraMessage || (cameraId ? 'Ожидание результата запроса…' :
    (serverReady && !cameraSupported ? 'Камера недоступна или требуется МясКо Scan 3.3' :
      (allowed ? 'Готово к запросу камеры' : 'Ожидание активной подписки')));
}
function sendCamera(type) {
  const ws = socket;
  if (!cameraPage || !cameraSupported || !cameraId || !ws || !mayReceive(ws) || ws.readyState !== WebSocket.OPEN) return false;
  try { ws.send(JSON.stringify({type, requestId:cameraId})); return true; }
  catch (_) { ws.close(); return false; }
}
function pollCamera() { if (cameraId) sendCamera('camera_get'); }
function startCamera() {
  if (!cameraPage || !cameraSupported || !socket || !mayReceive(socket) || cameraId) return;
  const bytes = new Uint8Array(16);
  crypto.getRandomValues(bytes);
  rememberCamera(Array.from(bytes, b => b.toString(16).padStart(2,'0')).join(''));
  cameraPhase = 'requesting'; cameraAutoLaunching = false; cameraMessage = 'Запрос отправлен…';
  sendCamera('camera_scan'); cameraControls();
}
function handleCamera(msg, ws) {
  if (!cameraPage || !cameraId || msg.requestId !== cameraId || !mayReceive(ws)) return;
  if (msg.type === 'camera_status') {
    if (msg.status === 'awaiting_launch') {
      cameraPhase = msg.status; cameraAutoLaunching = msg.autoLaunching === true;
      cameraMessage = cameraAutoLaunching ? 'Камера открывается автоматически…' :
        'Запрос принят. Откройте камеру.' + (msg.code ? ' · ' + msg.code : '');
    } else if (msg.status === 'scanning') {
      cameraPhase = msg.status; cameraAutoLaunching = false; cameraMessage = 'Сканирование… Ожидаем возврата из камеры.';
    }
    cameraControls(); return;
  }
  if (msg.status === 'ok') {
    if (msg.id !== 'camera-' + cameraId || msg.source !== 'camera' ||
        typeof msg.format !== 'string' || typeof msg.text !== 'string' || !msg.text.length ||
        !Number.isFinite(msg.receivedAt)) {
      cameraMessage = 'Некорректный результат камеры; подтверждение не отправлено.'; cameraControls(); return;
    }
    // Same local journal, independent camera ACK. Do not ACK the hardware FIFO.
    if (!saveScan({...msg, type:'barcode'}, ws)) return;
    cameraMessage = 'Код считан камерой: ' + msg.format;
  } else if (['busy','not_found','cancelled','error','timeout'].includes(msg.status)) {
    const labels = {busy:'Камера уже занята другим запросом',not_found:'Запрос отсутствует или истёк. Создайте новый.',cancelled:'Сканирование отменено',error:'Ошибка камеры',timeout:'Время запроса истекло'};
    cameraMessage = labels[msg.status] + (msg.code ? ' · ' + msg.code : '');
  } else return;
  if (sendCamera('camera_ack')) { rememberCamera(null); cameraPhase = ''; cameraAutoLaunching = false; }
  cameraControls();
}
function isActivePage() {
  return !suspended && document.visibilityState === 'visible' && document.hasFocus();
}
function mayReceive(ws) {
  return desired && socket === ws && serverReady && subscribed && presenceSent === true && isActivePage();
}
let activeUrl = '';
const localPage = location.protocol === 'http:' && location.hostname === '127.0.0.1' && Number(location.port) >= 1025;
if (localPage) {
  $('url').value = `ws://127.0.0.1:${Number(location.port)-1}/scan`;
}
function setStatus(message, state = 'idle') { $('status').textContent = message; $('status').dataset.state = state; }
function setNotice(message) { $('notice').textContent = message; }
function controls() {
  $('connect').disabled = desired; $('disconnect').disabled = !desired;
  $('url').disabled = desired;
  const hasVisible = visibleHistory().length > 0;
  $('copy').disabled = !hasVisible; $('export').disabled = !hasVisible;
  cameraControls();
}
function displayText(text) {
  return text.replace(/[\u0000-\u001f\u007f]/g, c => ({'\u001d':'<GS>','\r':'<CR>','\n':'<LF>','\t':'<TAB>','\0':'<NUL>'}[c] || `<0x${c.charCodeAt(0).toString(16).padStart(2,'0').toUpperCase()}>`));
}
function validScan(x) {
  return x && x.type === 'barcode' && typeof x.id === 'string' && x.id.length > 0 && typeof x.text === 'string' && Number.isFinite(x.receivedAt);
}
function render() {
  const visible = visibleHistory();
  const last = visible[0];
  $('last').textContent = last ? displayText(last.text) : '—';
  $('lastMeta').textContent = last ? new Date(last.receivedAt).toLocaleString() + (' · ' + sourceLabel(last) + ' · ') + last.id : 'Ожидание данных от сканера';
  $('count').textContent = String(visible.length);
  $('tabCount').textContent = String(tabCount);
  const fragment = document.createDocumentFragment();
  for (const scan of visible) {
    const li = document.createElement('li'), code = document.createElement('code'), meta = document.createElement('small');
    code.textContent = displayText(scan.text);
    meta.textContent = new Date(scan.receivedAt).toLocaleString() + (' · ' + sourceLabel(scan) + ' · ') + scan.id;
    li.append(code, meta); fragment.append(li);
  }
  $('history').replaceChildren(fragment); controls();
}
try {
  const raw = localStorage.getItem(storageKey);
  if (raw !== null) {
    const saved = JSON.parse(raw);
    if (!Array.isArray(saved) || !saved.every(validScan)) throw Error('Invalid history');
    history = saved.slice(0, MAX_HISTORY);
  }
} catch (e) { setNotice('Не удалось прочитать журнал. Проверьте доступность хранилища Chrome.'); }
function saveScan(scan, ws) {
  if (!mayReceive(ws)) return false;
  if (!validScan(scan)) { setNotice('Некорректный формат скана. ACK не отправлен.'); return false; }
  try {
    // Re-read storage before ACK; preserve data across reload and browser reconnect.
    const raw = localStorage.getItem(storageKey);
    const stored = raw === null ? [] : JSON.parse(raw);
    if (!Array.isArray(stored) || !stored.every(validScan)) throw Error('Invalid history');
    const found = stored.find(x => x.id === scan.id);
    if (found && found.text !== scan.text) throw Error('Conflicting event ID');
    const next = (found ? stored : [scan, ...stored]).slice(0, MAX_HISTORY);
    // ACK must never precede successful persistent storage, even for duplicates.
    localStorage.setItem(storageKey, JSON.stringify(next));
    history = next;
    if (!found && matchesPage(scan)) tabCount++;
  } catch (e) {
    setNotice('Не удалось сохранить скан. ACK не отправлен; Android повторит доставку. Освободите место или очистите журнал.');
    return false;
  }
  setNotice(''); render(); return true;
}
function saveAndAck(scan, ws) {
  if (!saveScan(scan, ws)) return;
  if (mayReceive(ws) && ws.readyState === WebSocket.OPEN) {
    try { ws.send(JSON.stringify({type:'ack', id:scan.id})); }
    catch (e) { ws.close(); }
  }
}
function clearHeartbeat() { clearTimeout(heartbeatTimer); heartbeatTimer = null; }
function clearTimers() { clearTimeout(retryTimer); clearTimeout(readyTimer); retryTimer = readyTimer = null; clearHeartbeat(); }
function presenceStatus() {
  cameraControls(); buttonsStatus();
  if (!serverReady) return;
  if (!isActivePage()) setStatus('Подключено · страница неактивна, приём приостановлен');
  else if (subscribed) setStatus('Подключено · активная страница, ожидаем сканирование', 'ready');
  else setStatus('Подключено · ожидание активной подписки');
}
function syncPresence(force = false) {
  clearHeartbeat();
  const ws = socket;
  if (!desired || !serverReady || !ws || ws.readyState !== WebSocket.OPEN) return;
  const active = isActivePage();
  if (active !== presenceSent) { subscribed = false; effectiveButtons = {}; }
  if (force || active !== presenceSent) {
    try {
      const message = {type:'presence', active};
      if (buttonsSupported) message.buttons = buttonsPage ? appliedButtons : false;
      ws.send(JSON.stringify(message)); presenceSent = active;
    }
    catch (e) { ws.close(); return; }
  }
  presenceStatus();
  if (active) { pollCamera(); heartbeatTimer = setTimeout(() => syncPresence(true), HEARTBEAT_MS); }
}
function scheduleReconnect() {
  if (!desired || suspended || retryTimer !== null) return;
  if (document.visibilityState !== 'visible') { setStatus('Нет связи · ожидание возвращения на вкладку'); return; }
  const delay = Math.min(15000, 1000 * 2 ** Math.min(attempt++, 4));
  setStatus(`Нет связи. Повтор через ${Math.round(delay/1000)} с…`, 'error');
  retryTimer = setTimeout(() => { retryTimer = null; if (desired) connect(); }, delay);
}
function connect() {
  if (!desired || socket || suspended || document.visibilityState !== 'visible') return;
  serverReady = false; subscribed = false; presenceSent = null; cameraSupported = false; cameraControls(); resetServices(); resetButtons();
  setStatus('Подключение…');
  let ws;
  try { ws = new WebSocket(activeUrl); }
  catch (e) { setNotice('Chrome отклонил WebSocket. Проверьте URL и политику безопасности страницы.'); scheduleReconnect(); return; }
  socket = ws;
  readyTimer = setTimeout(() => { if (socket === ws && !serverReady) ws.close(); }, 12000);
  ws.onopen = () => {
    if (socket !== ws || !desired) { ws.close(); return; }
    setStatus('Ожидание сервера…');
  };
  ws.onmessage = event => {
    if (socket !== ws || !desired || suspended) return;
    let msg;
    try { msg = JSON.parse(event.data); } catch (e) { ws.close(1000, 'Invalid JSON'); return; }
    if (msg && msg.type === 'ready') {
      if (msg.protocol !== 2) {
        setNotice('Несовместимая версия протокола. Обновите Android-приложение и HTML до версии 3.0.');
        desired = false; clearTimers(); resetServices(); socket = null; ws.close(); controls(); setStatus('Несовместимый сервер', 'error'); return;
      }
      serverReady = true; cameraSupported = msg.cameraScan === true; attempt = 0; clearTimeout(readyTimer); readyTimer = null;
      servicesQuery = msg.servicesQuery === true;
      buttonsSupported = msg.buttonsSubscription === true;
      setNotice(''); syncPresence(true);
      if (servicesQuery) requestServices();
      else finishServices('Сервер не поддерживает запрос доступности. Обновите МясКо Scan.');
    } else if (serverReady && msg && msg.type === 'services') {
      handleServices(msg);
    } else if (serverReady && msg && msg.type === 'subscription') {
      subscribed = msg.active === true && presenceSent === true && isActivePage();
      effectiveButtons = subscribed && buttonsSupported && msg.buttons ? msg.buttons : {};
      presenceStatus(); if (subscribed) pollCamera();
    } else if (serverReady && msg && (msg.type === 'camera_status' || msg.type === 'camera_result')) {
      handleCamera(msg, ws);
    } else if (serverReady && msg && msg.type === 'buttons') {
      handleButton(msg, ws);
    } else if (serverReady && msg && msg.type === 'barcode') {
      // A scan already in transit may arrive after the tab becomes hidden.
      // Never process or acknowledge it in an inactive tab; Android keeps it queued.
      if (mayReceive(ws)) saveAndAck(msg, ws);
      else if (!isActivePage() && presenceSent !== false) syncPresence();
    }
  };
  ws.onerror = () => { if (socket === ws) setNotice('Проверьте, что сервис запущен, Chrome имеет доступ к локальному устройству.'); };
  ws.onclose = event => {
    if (socket !== ws) return;
    socket = null; serverReady = false; subscribed = false; presenceSent = null; cameraSupported = false; cameraControls(); resetServices(); resetButtons();
    clearTimeout(readyTimer); readyTimer = null; clearHeartbeat();
    if (!desired) return;
    if (event.code === 1008) {
      desired = false; controls(); setStatus('Сервер закрыл соединение: проверьте протокол', 'error');
    } else scheduleReconnect();
  };
}
function closeTransport() {
  clearTimers();
  const ws = socket;
  if (ws && serverReady && presenceSent === true && ws.readyState === WebSocket.OPEN) {
    try { ws.send(JSON.stringify({type:'presence', active:false})); } catch (e) {}
  }
  socket = null; serverReady = false; subscribed = false; presenceSent = null; cameraSupported = false; cameraControls(); resetServices(); resetButtons();
  if (ws) ws.close();
}
function stop() {
  desired = false; closeTransport();
  setStatus('Отключено'); controls();
}
function start() {
  if (desired) return;
  const candidate = $('url').value.trim();
  let parsed;
  try { parsed = new URL(candidate); } catch (e) { setNotice('Некорректный URL.'); return; }
  // Connect only to the local Android driver.
  if (parsed.protocol !== 'ws:' || parsed.hostname !== '127.0.0.1' || !parsed.port || parsed.pathname !== '/scan' || parsed.search || parsed.hash || parsed.username || parsed.password) {
    setNotice('Нужен адрес ws://127.0.0.1:ПОРТ/scan.'); return;
  }
  activeUrl = parsed.href; attempt = 0; desired = true; setNotice(''); controls(); connect();
}
$('buttonsApply').onclick = () => {
  if (!buttonsPage) return;
  const next = requestedButtons();
  if (JSON.stringify(next) !== JSON.stringify(appliedButtons)) {
    appliedButtons = next; effectiveButtons = {}; syncPresence(true);
  }
};
$('buttonsClear').onclick = () => { buttonJournal = []; pressJournal = []; $('buttonsLog').textContent = ''; $('buttonPressLog').textContent = 'Ожидание нажатия кнопки…'; };
$('servicesRefresh').onclick = requestServices;
$('cameraRequest').onclick = startCamera;
$('cameraCancel').onclick = () => sendCamera('camera_cancel');
$('connect').onclick = start;
$('disconnect').onclick = stop;
$('clear').onclick = () => {
  if (!confirm(pageMode === 'all' ? 'Очистить локальный журнал Chrome? Это не удаляет очередь Android.' :
    'Очистить записи только этого источника? Это не удаляет очередь Android.')) return;
  // Disconnect first; no simultaneous ACK while deleting dedup history.
  stop();
  try {
    if (pageMode === 'all') {
      localStorage.removeItem(storageKey); history = [];
    } else {
      const raw = localStorage.getItem(storageKey);
      const stored = raw === null ? [] : JSON.parse(raw);
      if (!Array.isArray(stored) || !stored.every(validScan)) throw Error('Invalid history');
      history = stored.filter(scan => !matchesPage(scan)).slice(0, MAX_HISTORY);
      localStorage.setItem(storageKey, JSON.stringify(history));
    }
    tabCount = 0; render(); setNotice('Журнал очищен. Подключитесь заново.');
  }
  catch (e) { setNotice('Не удалось очистить хранилище.'); }
};
$('copy').onclick = async () => {
  const visible = visibleHistory();
  if (!visible.length) return;
  try { await navigator.clipboard.writeText(visible[0].text); setNotice('Исходный код скопирован.'); }
  catch (e) { setNotice('Chrome не разрешил копирование. Используйте экспорт JSON.'); }
};
$('export').onclick = () => {
  const blob = new Blob([JSON.stringify(visibleHistory(), null, 2)], {type:'application/json'});
  const url = URL.createObjectURL(blob), a = document.createElement('a');
  a.href = url; a.download = 'idata-scans.json'; a.click(); setTimeout(() => URL.revokeObjectURL(url), 1000);
};
function updatePresence() {
  cameraControls();
  if (!desired || suspended) return;
  if (document.visibilityState === 'visible' && !socket) {
    clearTimeout(retryTimer); retryTimer = null; connect();
  } else if (document.visibilityState !== 'visible') {
    clearTimeout(retryTimer); retryTimer = null;
  }
  syncPresence();
}
function suspendPage() {
  suspended = true; closeTransport();
  if (desired) setStatus('Подключение приостановлено до возврата на страницу');
}
function resumePage() { suspended = false; updatePresence(); }
document.addEventListener('visibilitychange', updatePresence);
window.addEventListener('focus', updatePresence);
window.addEventListener('blur', updatePresence);
document.addEventListener('freeze', suspendPage);
document.addEventListener('resume', resumePage);
window.addEventListener('pagehide', suspendPage);
window.addEventListener('pageshow', resumePage);
configurePage();
render();
if (localPage) start();

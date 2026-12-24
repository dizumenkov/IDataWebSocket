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
  const buttonGroups = ['function','programmable','navigation','confirmation','scan','volume','numeric','editing','alphabetic','modifiers','symbols'];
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

// Node.js tests of the actual inline script, with independent mock tabs.
const fs = require('node:fs');
const vm = require('node:vm');
const assert = require('node:assert/strict');
const path = require('node:path');
const script = fs.readFileSync(path.join(__dirname, '../app/src/main/assets/scanner-common.js'), 'utf8');
function page(initial = new Map(), port = '8766', local = true, visible = true, session = new Map(), pathname = '/scanner-test.html') {
  const elements = new Map(), listeners = {}, timers = new Map(), sockets = [];
  let nextTimer = 0, failStorage = false, focused = visible;
  const element = () => ({textContent:'', value:'', disabled:false, dataset:{}, children:[], append(...x){this.children.push(...x)}, replaceChildren(...x){this.children=x}});
  const document = {
    visibilityState: visible ? 'visible':'hidden',
    hasFocus(){return focused},
    getElementById(id){if(!elements.has(id))elements.set(id,element());return elements.get(id)},
    createDocumentFragment:element, createElement:element,
    addEventListener(n,cb){listeners[n]=cb}
  };
  const get = id => document.getElementById(id);
  get('url').value = 'ws://127.0.0.1:8765/scan';
  class WS {
    static OPEN = 1;
    constructor(url){this.url=url;this.sent=[];this.readyState=0;sockets.push(this)}
    send(msg){assert.equal(this.readyState,1);this.sent.push(JSON.parse(msg))}
    close(code=1000){this.readyState=3;this.onclose?.({code})}
    open(){this.readyState=1;this.onopen?.()}
    message(msg){this.onmessage?.({data:JSON.stringify(msg)})}
  }
  const context = {
    document, window:{addEventListener(n,cb){listeners[n]=cb}},
    location:{origin:local?`http://127.0.0.1:${port}`:'null',protocol:local?'http:':'file:',hostname:local?'127.0.0.1':'',port:local?port:'',pathname},
    localStorage:{getItem(k){if(failStorage)throw Error('storage denied');return initial.get(k)??null},setItem(k,v){if(failStorage)throw Error('storage full');initial.set(k,v)},removeItem(k){initial.delete(k)}},
    sessionStorage:{getItem:k=>session.get(k)??null,setItem:(k,v)=>session.set(k,v),removeItem:k=>session.delete(k)},
    crypto:require('node:crypto').webcrypto,
    WebSocket:WS, URL, console, confirm:()=>true,
    setTimeout(cb,delay){const id=++nextTimer;timers.set(id,{cb,delay});return id},
    clearTimeout(id){timers.delete(id)},
    navigator:{clipboard:{writeText:async()=>{}}}
  };
  vm.createContext(context); vm.runInContext(script,context);
  return { get, sockets, initial, timers, listeners,
    setFail(v){failStorage=v},
    setVisible(v, fire=true){document.visibilityState=v?'visible':'hidden'; if(fire)listeners.visibilitychange()},
    setFocus(v, fire=true){focused=v;if(fire)listeners[v?'focus':'blur']()},
    start(){get('connect').onclick();return sockets.at(-1)},
    ready(ws,cameraScan=false,servicesQuery=false){ws.open();ws.message({type:'ready',protocol:2,heartbeatMs:2000,leaseMs:8000,cameraScan,...(servicesQuery ? {servicesQuery:true} : {})})},
    grant(ws,active=true){ws.message({type:'subscription',active})},
    fireTimer(delay){const t=[...timers.entries()].find(([,v])=>v.delay===delay);assert.ok(t,`timer ${delay}`);timers.delete(t[0]);t[1].cb()},
    records(){return JSON.parse(initial.get('idata.websocket.scans.v1')||'[]')}
  };
}
const scan = (id,text) => ({type:'barcode',id,text,receivedAt:123,source:'broadcast'});
const presence = active=>({type:'presence',active});
const ack = id=>({type:'ack',id});
{
  const p=page(); const ws=p.start(); assert.equal(ws.url,'ws://127.0.0.1:8765/scan');
  assert.equal(p.sockets.length,1); ws.open(); assert.deepEqual(ws.sent,[]);
  ws.message(scan('1','before-ready'));assert.equal(p.records().length,0);
  ws.message({type:'ready',protocol:2});assert.deepEqual(ws.sent,[presence(true)]);
  ws.message(scan('1','before-grant'));assert.equal(p.records().length,0);
  p.grant(ws);assert.equal(p.get('status').dataset.state,'ready');
  const raw=' 01"\\\u001dabc\r\n\0<svg onload=alert(1)> ';
  ws.message(scan('1',raw));assert.equal(p.records()[0].text,raw);assert.match(p.get('last').textContent,/<GS>/);assert.deepEqual(ws.sent.at(-1),ack('1'));
  ws.message(scan('1',raw));assert.equal(p.records().length,1);assert.deepEqual(ws.sent.at(-1),ack('1'));
  ws.message(scan('2',raw));assert.equal(p.records().length,2);assert.equal(p.get('tabCount').textContent,'2');
  const count=ws.sent.length;p.setFail(true);ws.message(scan('3','fail'));assert.equal(ws.sent.length,count);
  p.setFail(false);ws.message(scan('3','fail'));assert.equal(p.records().length,3);
  p.fireTimer(2000);assert.deepEqual(ws.sent.at(-1),presence(true));
  ws.close(1006);p.fireTimer(1000);const ws2=p.sockets.at(-1);assert.notEqual(ws2,ws);p.ready(ws2);p.grant(ws2);assert.deepEqual(ws2.sent,[presence(true)]);
  ws2.message(scan('3','fail'));assert.equal(p.records().length,3);assert.deepEqual(ws2.sent.at(-1),ack('3'));
  const refreshed=page(p.initial);assert.equal(refreshed.get('count').textContent,'3');assert.equal(refreshed.get('tabCount').textContent,'0');const ws3=refreshed.start();refreshed.ready(ws3);refreshed.grant(ws3);ws3.message(scan('3','fail'));assert.equal(refreshed.records().length,3);
}
{
  // A and B have independent DOM and WebSocket, but share the same origin storage.
  const a=page();const wa=a.start();a.ready(wa);a.grant(wa);
  const b=page(a.initial,'8766',true,false);assert.equal(b.sockets.length,0);
  wa.message(scan('a','A'));assert.equal(a.get('tabCount').textContent,'1');
  a.setVisible(false);assert.deepEqual(wa.sent.at(-1),presence(false));assert.equal(wa.readyState,1);assert.equal(a.timers.size,0);
  wa.message(scan('transit','late'));assert.equal(a.records().length,1);assert.deepEqual(wa.sent.at(-1),presence(false));
  b.setVisible(true);b.setFocus(true);const wb=b.sockets.at(-1);b.ready(wb);b.grant(wb);wb.message(scan('b','B'));
  assert.deepEqual(wb.sent.at(-1),ack('b'));assert.equal(b.get('tabCount').textContent,'1');assert.equal(a.get('tabCount').textContent,'1');
  // Ignore a late grant while hidden and an already queued packet.
  a.grant(wa);wa.message(scan('late','L'));assert.equal(a.records().length,2);
  b.setFocus(false);assert.deepEqual(wb.sent.at(-1),presence(false));wb.message(scan('blur','B'));assert.equal(b.records().length,2);
  a.setFocus(true);a.setVisible(true);assert.deepEqual(wa.sent.at(-1),presence(true));
  wa.message(scan('no-grant','N'));assert.equal(a.records().length,2);
  a.grant(wa);wa.message(scan('new','N'));assert.equal(a.get('tabCount').textContent,'2');assert.equal(a.records().length,3);
  // Even when visibilitychange hasn't arrived yet, current visibility gates onmessage.
  a.setVisible(false,false);wa.message(scan('racy','R'));assert.equal(a.records().length,3);assert.deepEqual(wa.sent.at(-1),presence(false));
  a.listeners.freeze();assert.equal(wa.readyState,3);assert.equal(a.timers.size,0);
  a.setVisible(true,false);a.listeners.resume();const wa2=a.sockets.at(-1);assert.notEqual(wa,wa2);a.ready(wa2);a.grant(wa2);wa2.message(scan('queued','Q'));assert.deepEqual(wa2.sent.at(-1),ack('queued'));
}
{
  const p=page(new Map(),'9101');assert.equal(p.get('url').value,'ws://127.0.0.1:9100/scan');assert.equal(p.sockets[0].url,'ws://127.0.0.1:9100/scan');
  const ws=p.start();ws.open();ws.close(1008);assert.equal(p.timers.size,0);assert.equal(p.get('connect').disabled,false);
  const ws2=p.start();ws2.open();ws2.message({type:'ready',protocol:1});assert.equal(p.timers.size,0);assert.equal(p.get('connect').disabled,false);
  p.get('url').value='ws://example.com:8765/scan';p.start();assert.equal(p.sockets.length,2);
}
{
  const p=page();const ws=p.start();p.ready(ws);p.grant(ws);ws.message(scan('1','one'));p.get('disconnect').onclick();assert.equal(p.timers.size,0);assert.equal(p.get('connect').disabled,false);assert.deepEqual(ws.sent.at(-1),presence(false));
  ws.message(scan('2','stale'));assert.equal(p.records().length,1);
  p.get('clear').onclick();assert.equal(p.records().length,0);
}
{
  const p=page(new Map(),'8766',false);assert.equal(p.sockets.length,0);const ws=p.start();p.ready(ws);p.grant(ws);assert.deepEqual(ws.sent,[presence(true)]);
  p.listeners.pagehide();assert.equal(ws.readyState,3);assert.equal(p.timers.size,0);
  p.listeners.pageshow({persisted:true});assert.equal(p.sockets.length,2);
}
console.log('PASS: multi-tab handoff, focus/visibility, late scan ignored, grant gate, heartbeat, freeze/resume, raw data/GS, duplicate IDs, ACK after persistence, reconnect, reload, protocol version, URL restriction, stop/clear.');

{
  const session=new Map(), p=page(new Map(),'8766',true,true,session), ws=p.start();p.ready(ws,true);p.grant(ws);
  assert.equal(p.get('cameraRequest').disabled,false);
  p.get('cameraRequest').onclick(); const req=ws.sent.at(-1);assert.equal(req.type,'camera_scan');assert.equal(req.requestId.length,32);
  const id=req.requestId;assert.equal(session.get('myasko.camera.pending.v1'),id);
  ws.message({type:'camera_status',requestId:id,status:'awaiting_launch',autoLaunching:true});assert.equal(p.get('cameraLaunch').hidden,true);
  assert.match(p.get('cameraStatus').textContent,/автоматически/);
  ws.message({type:'camera_status',requestId:id,status:'awaiting_launch',autoLaunching:false,code:'auto_launch_timeout'});assert.equal(p.get('cameraLaunch').hidden,false);assert.match(p.get('cameraLaunch').href,new RegExp(id));
  const result={type:'camera_result',requestId:id,status:'ok',id:'camera-'+id,source:'camera',format:'DATA_MATRIX',text:'0101\u001d21',receivedAt:456};
  p.setVisible(false);ws.message(result);assert.equal(p.records().length,0);assert.equal(p.get('cameraLaunch').hidden,true);
  // Another tab, even when active, does not have this request ID.
  const other=page(p.initial); const ow=other.start();other.ready(ow,true);other.grant(ow);ow.message(result);assert.equal(other.records().length,0);
  // Reload of the original tab restores session ID and polls after subscription.
  p.listeners.freeze(); const restored=page(p.initial,'8766',true,true,session), rw=restored.start();restored.ready(rw,true);restored.grant(rw);assert.deepEqual(rw.sent.at(-1),{type:'camera_get',requestId:id});
  restored.setFail(true);const n=rw.sent.length;rw.message(result);assert.equal(rw.sent.length,n);assert.equal(session.get('myasko.camera.pending.v1'),id);
  restored.setFail(false);rw.message(result);assert.equal(restored.records().length,1);assert.equal(restored.records()[0].text,'0101\u001d21');assert.equal(restored.records()[0].source,'camera');assert.deepEqual(rw.sent.at(-1),{type:'camera_ack',requestId:id});assert.equal(session.has('myasko.camera.pending.v1'),false);
  rw.message(result);assert.equal(restored.records().length,1);
  restored.get('cameraRequest').onclick();const id2=rw.sent.at(-1).requestId;rw.message({type:'camera_status',status:'awaiting_launch',requestId:id2});restored.get('cameraCancel').onclick();assert.deepEqual(rw.sent.at(-1),{type:'camera_cancel',requestId:id2});rw.message({type:'camera_result',status:'cancelled',requestId:id2});assert.equal(restored.get('cameraRequest').disabled,false);
}
console.log('PASS: camera request, gesture link, inactive gate, other tab isolation, reload, no ACK on storage error, result, cancellation.');

{
  const p=page(), ws=p.start();p.ready(ws,true,true);
  const q=ws.sent.at(-1);assert.equal(q.type,'services_get');assert.match(q.requestId,/^[a-f0-9]{32}$/);
  assert.equal(p.get('servicesRefresh').disabled,true);
  ws.message({type:'services',requestId:'other',hardwareScan:true,cameraScan:true,cameraPermissionGranted:true,cameraAutoLaunch:true});
  assert.match(p.get('servicesStatus').textContent,/Проверка/);
  ws.message({type:'services',requestId:q.requestId,hardwareScan:true,cameraScan:true,cameraPermissionGranted:false,cameraAutoLaunch:false});
  assert.match(p.get('servicesStatus').textContent,/приём готов/);assert.match(p.get('servicesStatus').textContent,/разрешение CAMERA/);
  assert.equal(p.get('servicesRefresh').disabled,false);assert.equal(p.records().length,0);
  p.get('servicesRefresh').onclick();const q2=ws.sent.at(-1);assert.notEqual(q2.requestId,q.requestId);
  p.fireTimer(5000);assert.match(p.get('servicesStatus').textContent,/не ответил/);
  p.get('servicesRefresh').onclick();ws.close(1006);
  assert.equal(p.get('servicesRefresh').disabled,true);assert.match(p.get('servicesStatus').textContent,/Нет связи/);
  const old=page(), legacy=old.start();old.ready(legacy);assert.deepEqual(legacy.sent,[presence(true)]);
  assert.match(old.get('servicesStatus').textContent,/не поддерживает/);
  console.log('PASS: diagnostic services query, correlation, timeout, reset, legacy handshake');
}

{
  const p=page(), ws=p.start();
  ws.open(); ws.message({type:'ready',protocol:2,heartbeatMs:2000,leaseMs:8000,buttonsSubscription:true});
  assert.deepEqual(ws.sent.at(-1),{type:'presence',active:true,buttons:true});
  p.get('buttonsProfile').value='custom';p.get('button_function').value='block';p.get('buttonsApply').onclick();
  assert.equal(ws.sent.at(-1).buttons.function,'block');
  assert.equal(Object.keys(ws.sent.at(-1).buttons).length,1);
  ws.message({type:'subscription',active:true,buttons:{function:'pass'}});
  const key={type:'buttons',group:'function',keyCode:131,keyName:'KEYCODE_F1',scanCode:59,action:'down',repeatCount:0,blocked:false,source:'accessibility',receivedAt:123};
  const n=ws.sent.length;ws.message(key);assert.match(p.get('buttonsLog').textContent,/KEYCODE_F1/);
  assert.equal(p.get('buttonPressLog').textContent,'Нажата - "Функциональная кнопка F1"');
  ws.message({...key,action:'up'});ws.message({...key,repeatCount:1});
  assert.equal(p.get('buttonPressLog').textContent,'Нажата - "Функциональная кнопка F1"');
  ws.message({...key,keyName:'KEYCODE_F12',keyCode:142});
  assert.equal(p.get('buttonPressLog').textContent.split('\n')[0],'Нажата - "Функциональная кнопка F12"');
  assert.equal(ws.sent.length,n);assert.equal(p.records().length,0);
  p.get('buttonsClear').onclick();assert.equal(p.get('buttonPressLog').textContent,'Ожидание нажатия кнопки…');p.setFocus(false);assert.equal(ws.sent.at(-1).buttons.function,'block');ws.message(key);assert.equal(p.get('buttonsLog').textContent,'');
  p.setFocus(true);ws.message({type:'subscription',active:true,buttons:{function:'pass'}});
  p.get('buttonsProfile').value='off';p.get('buttonsApply').onclick();ws.message(key);
  assert.equal(p.get('buttonsLog').textContent,'');
  console.log('PASS: diagnostic buttons profile, live events, active gate, no barcode history or ACK');
}

{
  const initial=new Map();
  const p=page(initial,'8766',true,true,new Map(),'/hardware-test.html'), ws=p.start();
  p.ready(ws,true);p.grant(ws);
  assert.equal(p.get('cameraSection').hidden,true);
  assert.equal(p.get('buttonsSection').hidden,true);
  assert.equal(p.get('bluetoothSection').hidden,true);
  assert.equal(p.get('lastSection').hidden,false);
  ws.message(scan('hw-1','HARDWARE'));
  ws.message({...scan('bt-1','BLUETOOTH'),source:'bluetooth'});
  assert.equal(p.get('last').textContent,'HARDWARE');
  assert.equal(p.get('count').textContent,'1');
  assert.equal(p.get('tabCount').textContent,'1');
  assert.equal(p.records().length,2);
  assert.deepEqual(ws.sent.at(-1),ack('bt-1'));
  p.get('clear').onclick();
  assert.deepEqual(p.records().map(x=>x.id),['bt-1']);
  const b=page(initial,'8766',true,true,new Map(),'/bluetooth-test.html'), bw=b.start();
  b.ready(bw,false,true);
  const q=bw.sent.at(-1);assert.equal(q.type,'services_get');
  bw.message({type:'services',requestId:q.requestId,hardwareScan:true,cameraScan:true,cameraPermissionGranted:true,cameraAutoLaunch:false});
  assert.match(b.get('bluetoothStatus').textContent,/не реализовано/);
  assert.equal(b.get('bluetoothSection').hidden,false);
  assert.equal(b.get('last').textContent,'BLUETOOTH');
  assert.equal(b.get('count').textContent,'1');
  const c=page(new Map(),'8766',true,true,new Map(),'/camera-test.html'), cw=c.start();
  c.ready(cw,true);c.grant(cw);
  assert.equal(c.get('cameraSection').hidden,false);
  assert.equal(c.get('buttonsSection').hidden,true);
  c.get('cameraRequest').onclick();const req=cw.sent.at(-1);
  assert.equal(req.type,'camera_scan');
  cw.message({type:'camera_result',requestId:req.requestId,status:'ok',id:'camera-'+req.requestId,source:'camera',format:'EAN_13',text:'CAMERA',receivedAt:1});
  assert.equal(c.get('last').textContent,'CAMERA');
  assert.equal(cw.sent.at(-1).type,'camera_ack');
  const k=page(new Map(),'8766',true,true,new Map(),'/buttons-test.html'), kw=k.start();
  kw.open();kw.message({type:'ready',protocol:2,buttonsSubscription:true,heartbeatMs:2000,leaseMs:8000});
  assert.equal(k.get('buttonsSection').hidden,false);
  assert.equal(k.get('lastSection').hidden,true);
  assert.equal(k.get('historySection').hidden,true);
  assert.equal(k.get('cameraSection').hidden,true);
  assert.deepEqual(kw.sent.at(-1),{type:'presence',active:true,buttons:true});
  k.get('buttonsProfile').value='local';k.get('buttonsApply').onclick();
  assert.equal(kw.sent.at(-1).buttons,true);
  kw.message({type:'subscription',active:true,buttons:{function:'pass'}});
  kw.message({type:'buttons',group:'function',keyCode:131,keyName:'KEYCODE_F1',scanCode:59,action:'down',repeatCount:0,blocked:false,source:'accessibility',receivedAt:1});
  assert.match(k.get('buttonsLog').textContent,/KEYCODE_F1/);
  assert.equal(k.records().length,0);
  console.log('PASS: four diagnostic routes, source-filtered journal, selective clear, camera and buttons, Bluetooth capability fallback');
}

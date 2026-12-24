// Tests of the reusable ES module, not just the inline demo HTML.
const fs = require('node:fs'), vm = require('node:vm'), assert = require('node:assert/strict');
const path = require('node:path');
const source = fs.readFileSync(path.join(__dirname,'../examples/myasko-scan.js'),'utf8').replace('export function','function');
const session = new Map(), listeners = new Map(), sockets = [], timers = new Map();
let timerId = 0;
let focused = true, fail = false, processed = [], deferred = null;
const document = {
  visibilityState:'visible', hasFocus:()=>focused,
  addEventListener:(k,v)=>listeners.set(k,v), removeEventListener:k=>listeners.delete(k)
};
const window = {addEventListener:document.addEventListener,removeEventListener:document.removeEventListener};
class WS {
  static OPEN=1;
  constructor(url){this.url=url;this.readyState=0;this.sent=[];sockets.push(this);}
  send(raw){assert.equal(this.readyState,1);this.sent.push(JSON.parse(raw));}
  close(){this.readyState=3;this.onclose?.({code:1000});}
  msg(m){this.onmessage?.({data:JSON.stringify(m)});}
  ready(cameraScan=true, servicesQuery=false){this.readyState=1;this.onopen?.();this.msg({type:'ready',protocol:2,heartbeatMs:2000,leaseMs:8000,cameraScan,...(servicesQuery ? {servicesQuery:true} : {})});}
  grant(){this.msg({type:'subscription',active:true});}
}
const context = vm.createContext({document,window,WebSocket:WS,crypto:require('node:crypto').webcrypto,
  sessionStorage:{getItem:k=>session.get(k)??null,setItem:(k,v)=>session.set(k,v),removeItem:k=>session.delete(k)},
  setTimeout:(cb,delay)=>{const id=++timerId;timers.set(id,{cb,delay});return id;},clearTimeout:id=>timers.delete(id),console});
vm.runInContext(source,context);
const callbacks={processScan:async s=>{if(fail)throw Error('WMS failure');processed.push(s.id);if(deferred)await deferred.promise;}};
const tick=()=>new Promise(resolve=>setImmediate(resolve));
(async()=>{
  let client=context.createMyaskoScanClient(callbacks);client.start();let ws=sockets.at(-1);ws.ready();ws.grant();
  assert.equal(client.getCameraState().canRequest,true);
  const id=client.requestCamera();assert.match(id,/^[a-f0-9]{32}$/);assert.deepEqual(ws.sent.at(-1),{type:'camera_scan',requestId:id});
  ws.msg({type:'camera_status',status:'awaiting_launch',requestId:id,autoLaunching:true});assert.equal(client.getCameraState().launchUrl,null);assert.equal(client.getCameraState().autoLaunching,true);
  ws.msg({type:'camera_status',status:'awaiting_launch',requestId:id,autoLaunching:false,code:'auto_launch_timeout'});assert.match(client.getCameraState().launchUrl,new RegExp(id));assert.equal(client.getCameraState().code,'auto_launch_timeout');
  document.visibilityState='hidden';focused=false;listeners.get('visibilitychange')();assert.equal(client.getCameraState().launchUrl,null);
  const result={type:'camera_result',status:'ok',requestId:id,id:'camera-'+id,source:'camera',text:'0123\u001d456',format:'DATA_MATRIX',receivedAt:123};
  ws.msg(result);await tick();assert.deepEqual(processed,[]);
  client.dispose();assert.equal(session.get('myasko.camera.pending.v1'),id);
  document.visibilityState='visible';focused=true;client=context.createMyaskoScanClient(callbacks);client.start();ws=sockets.at(-1);ws.ready();ws.grant();
  assert.deepEqual(ws.sent.at(-1),{type:'camera_get',requestId:id});
  fail=true;const n=ws.sent.length;ws.msg(result);await tick();assert.equal(ws.sent.length,n);assert.equal(client.getCameraState().requestId,id);
  fail=false;let resolve;deferred={promise:new Promise(r=>resolve=r)};ws.msg(result);ws.msg(result);await tick();assert.deepEqual(processed,[result.id]);
  document.visibilityState='hidden';focused=false;listeners.get('visibilitychange')();resolve();await tick();assert.notEqual(ws.sent.at(-1).type,'camera_ack');
  deferred=null;document.visibilityState='visible';focused=true;listeners.get('visibilitychange')();ws.grant();ws.msg(result);await tick();assert.deepEqual(ws.sent.at(-1),{type:'camera_ack',requestId:id});assert.equal(client.getCameraState().requestId,null);assert.equal(session.size,0);
  const next=client.requestCamera();ws.msg({type:'camera_status',requestId:next,status:'awaiting_launch'});assert.equal(client.cancelCamera(),true);assert.deepEqual(ws.sent.at(-1),{type:'camera_cancel',requestId:next});ws.msg({type:'camera_result',requestId:next,status:'cancelled'});await tick();assert.equal(client.getCameraState().canRequest,true);
  client.dispose();const old=context.createMyaskoScanClient(callbacks);old.start();ws=sockets.at(-1);ws.ready(false);ws.grant();assert.equal(old.requestCamera(),null);assert.equal(old.getCameraState().canRequest,false);old.dispose();
  // Feature negotiation: protocol 2.0-3.4 must not receive the new command.
  const legacy=context.createMyaskoScanClient(callbacks);legacy.start();ws=sockets.at(-1);ws.ready();
  const sentBefore=ws.sent.length;await assert.rejects(legacy.getServices(),/services_query_unsupported/);
  assert.equal(ws.sent.length,sentBefore);legacy.dispose();
  const services=context.createMyaskoScanClient(callbacks);
  await assert.rejects(services.getServices(),/services_not_connected/);
  services.start();ws=sockets.at(-1);ws.ready(true,true);
  // Read-only query before subscription and while the page has no focus.
  focused=false;listeners.get('blur')();
  const first=services.getServices();const query=ws.sent.at(-1);
  assert.equal(query.type,'services_get');assert.match(query.requestId,/^[a-f0-9]{32}$/);
  assert.equal(services.getServices(),first);
  let resolved=false;first.then(()=>{resolved=true;});
  const values={hardwareScan:true,cameraScan:true,cameraPermissionGranted:false,cameraAutoLaunch:false};
  ws.msg({type:'services',requestId:'unrelated_request',...values});
  await tick();assert.equal(resolved,false);
  ws.msg({type:'services',requestId:query.requestId,...values});
  assert.deepEqual(JSON.parse(JSON.stringify(await first)),values);
  assert.equal(services.getCameraState().canRequest,false);
  const nextQuery=services.getServices();const nextId=ws.sent.at(-1).requestId;assert.notEqual(nextId,query.requestId);
  const unavailable={hardwareScan:true,cameraScan:false,cameraPermissionGranted:false,cameraAutoLaunch:false};
  ws.msg({type:'services',requestId:nextId,...unavailable});
  assert.deepEqual(JSON.parse(JSON.stringify(await nextQuery)),unavailable);
  const invalid=services.getServices();const invalidRejected=assert.rejects(invalid,/invalid_services_response/);
  ws.msg({type:'services',requestId:ws.sent.at(-1).requestId,hardwareScan:'true'});
  await invalidRejected;
  const timeout=services.getServices();const timeoutRejected=assert.rejects(timeout,/services_timeout/);
  const deadline=[...timers.entries()].find(([,v])=>v.delay===5000);assert.ok(deadline);
  timers.delete(deadline[0]);deadline[1].cb();await timeoutRejected;
  const disconnected=services.getServices();const disconnectRejected=assert.rejects(disconnected,/services_disconnected/);
  ws.close();await disconnectRejected;services.dispose();focused=true;
  // Button feature negotiation and gating, including older servers.
  const events=[];
  const buttons=context.createMyaskoScanClient({...callbacks,onButtons:e=>events.push(e)});
  buttons.setButtons({function:'block'}); buttons.start(); ws=sockets.at(-1); ws.ready();
  assert.deepEqual(ws.sent.at(-1),{type:'presence',active:true}); buttons.dispose();
  const modern=context.createMyaskoScanClient({...callbacks,onButtons:e=>events.push(e)});
  modern.setButtons({function:'block'}); modern.start(); ws=sockets.at(-1);
  ws.readyState=1; ws.onopen(); ws.msg({type:'ready',protocol:2,heartbeatMs:2000,leaseMs:8000,buttonsSubscription:true,servicesQuery:true});
  assert.equal(ws.sent.at(-1).buttons.function,'block');
  assert.equal(Object.keys(ws.sent.at(-1).buttons).length,1);
  ws.msg({type:'subscription',active:true,buttons:{function:'pass'}});
  assert.equal(modern.getButtons().function,'pass');
  const key={type:'buttons',group:'function',keyCode:131,keyName:'KEYCODE_F1',scanCode:59,action:'down',repeatCount:0,blocked:false,source:'accessibility',receivedAt:123};
  const count=ws.sent.length; ws.msg(key); assert.equal(events.length,1); assert.equal(ws.sent.length,count);
  focused=false; listeners.get('blur')(); assert.equal(ws.sent.at(-1).buttons.function,'block'); ws.msg(key); assert.equal(events.length,1);
  assert.equal(modern.getButtons().function,'off');
  focused=true; listeners.get('focus')(); ws.msg({type:'subscription',active:true,buttons:{function:'block'}});
  modern.setButtons(false); assert.equal(ws.sent.at(-1).buttons,false); ws.msg(key); assert.equal(events.length,1);
  const discovery=modern.getServices(), requestId=ws.sent.at(-1).requestId;
  ws.msg({type:'services',requestId,...values,buttons:true,buttonsPermissionGranted:true,buttonsSource:'accessibility',hardwareKeyboard:true});
  assert.equal((await discovery).buttons,true);
  modern.dispose();
  assert.equal(timers.size,0);
  console.log('PASS: button capability negotiation, effective modes, active gating, no ACK, disabled profile');
  console.log('PASS: services feature negotiation, inactive query, correlation, fresh snapshots, malformed response, timeout and disconnect');
  console.log('PASS: reusable module capability, request, active gating, tab reload, async duplicate gate, no ACK on failure/blur, camera ACK, cancellation, legacy compatibility');
})().catch(e=>{console.error(e);process.exitCode=1;});

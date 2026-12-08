// Tests of the reusable ES module, not just the inline demo HTML.
const fs = require('node:fs'), vm = require('node:vm'), assert = require('node:assert/strict');
const path = require('node:path');
const source = fs.readFileSync(path.join(__dirname,'../examples/myasko-scan.js'),'utf8').replace('export function','function');
const session = new Map(), listeners = new Map(), sockets = [];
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
  ready(cameraScan=true){this.readyState=1;this.onopen?.();this.msg({type:'ready',protocol:2,heartbeatMs:2000,leaseMs:8000,cameraScan});}
  grant(){this.msg({type:'subscription',active:true});}
}
const context = vm.createContext({document,window,WebSocket:WS,crypto:require('node:crypto').webcrypto,
  sessionStorage:{getItem:k=>session.get(k)??null,setItem:(k,v)=>session.set(k,v),removeItem:k=>session.delete(k)},
  setTimeout:()=>1,clearTimeout:()=>{},console});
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
  console.log('PASS: reusable module capability, request, active gating, tab reload, async duplicate gate, no ACK on failure/blur, camera ACK, cancellation, legacy compatibility');
})().catch(e=>{console.error(e);process.exitCode=1;});

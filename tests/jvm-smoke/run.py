"""Real loopback WS against production LocalScannerServer.kt with mock Android/SQLite/HTTP/JSON.
Requires JDK 17, kotlinc, Python websockets, a Java-WebSocket JAR (WS_JAR env).
Optional WS_CLASSPATH includes dependencies such as SLF4J for the chosen JAR.
Does NOT compile the Android APK or validate actual Android lifecycle.
"""
import asyncio, json, os, pathlib, subprocess, tempfile
from websockets.asyncio.client import connect

HERE = pathlib.Path(__file__).resolve().parent
SRC = HERE.parents[1] / 'app/src/main/java/com/example/idatawebview'
JAR = os.environ.get('WS_JAR', '/usr/share/java/java_websocket.jar')
EXTRA = os.environ.get('WS_CLASSPATH', '')
CP = os.pathsep.join(x for x in (JAR, EXTRA) if x)
URL = 'ws://127.0.0.1:19765/scan'

async def expect(ws, kind, **fields):
    msg = json.loads(await asyncio.wait_for(ws.recv(), 3))
    assert msg['type'] == kind, msg
    assert all(msg.get(k) == v for k,v in fields.items()), msg
    return msg

async def silent(ws, seconds=.25):
    try:
        raise AssertionError('Unexpected message: ' + str(await asyncio.wait_for(ws.recv(), seconds)))
    except asyncio.TimeoutError:
        pass

async def presence(ws, value):
    await ws.send(json.dumps({'type':'presence','active':value}))

async def ack(ws, id):
    await ws.send(json.dumps({'type':'ack','id':id}))

async def test(proc):
    async with connect(URL, origin='https://any.example') as a, connect(URL) as b, connect(URL) as c:
        for ws in (a,b,c): await expect(ws,'ready',protocol=2,servicesQuery=True)
        async def services(ws, request_id, **fields):
            await ws.send(json.dumps({'type':'services_get','requestId':request_id}))
            await expect(ws,'services',requestId=request_id,hardwareScan=True,**fields)
        def capabilities(camera, permission, auto):
            proc.stdin.write(f'capabilities {str(camera).lower()} {str(permission).lower()} {str(auto).lower()}\n')
            proc.stdin.flush()
            assert proc.stdout.readline().strip() == 'CAPABILITIES'
        # Discovery works before presence; only requesting socket receives the answer.
        await services(b,'services_query_01',cameraScan=True,cameraPermissionGranted=True,cameraAutoLaunch=True)
        await silent(a); await silent(b); await silent(c)
        capabilities(True,False,True)
        await services(b,'services_query_02',cameraScan=True,cameraPermissionGranted=False,cameraAutoLaunch=False)
        capabilities(False,False,False)
        await services(c,'services_query_03',cameraScan=False,cameraPermissionGranted=False,cameraAutoLaunch=False)
        capabilities(True,True,True)
        # Invalid correlation IDs follow the normal protocol-error contract.
        async with connect(URL) as invalid:
            await expect(invalid,'ready',servicesQuery=True)
            await invalid.send(json.dumps({'type':'services_get','requestId':'bad'}))
            await invalid.wait_closed()
            assert invalid.close_code == 1008
        await silent(a); await silent(b); await silent(c)
        await presence(a,True); await expect(a,'subscription',active=True)
        await expect(a,'barcode',id='one')
        await services(b,'services_query_04',cameraScan=True,cameraPermissionGranted=True,cameraAutoLaunch=True)
        await presence(b,False); await silent(b); await silent(c)
        await ack(b,'one'); await ack(a,'wrong'); await silent(a)
        # New tab gets unacknowledged head; no rejection of second connection.
        await presence(b,True); await expect(a,'subscription',active=False)
        await expect(b,'subscription',active=True); await expect(b,'barcode',id='one')
        # A's heartbeat must not steal selection; old ACK must not drain queue.
        await presence(a,True); await ack(a,'one'); await silent(a); await silent(b)
        await presence(a,False); await ack(b,'one'); await expect(b,'barcode',id='two')
        # All tabs inactive. No new delivery until a tab activates again.
        await presence(b,False); await expect(b,'subscription',active=False)
        await ack(b,'two'); await silent(a); await silent(b); await silent(c)
        await presence(c,True); await expect(c,'subscription',active=True); await expect(c,'barcode',id='two')
        await ack(c,'two'); await expect(c,'barcode',id='three')
        # Same ID retried at 5s; after 8s presence lease expires even if socket still open.
        retry = json.loads(await asyncio.wait_for(c.recv(),6)); assert retry['id']=='three', retry
        expired = json.loads(await asyncio.wait_for(c.recv(),5)); assert expired['type']=='subscription' and expired['active'] is False, expired
        await ack(c,'three'); await silent(c)
        await presence(a,True); await expect(a,'subscription',active=True); await expect(a,'barcode',id='three')
        await ack(a,'three'); await silent(a)
        # New connection may enter after others, no single-client cap.
        async with connect(URL) as d:
            await expect(d,'ready',protocol=2); await presence(d,True)
            await expect(a,'subscription',active=False); await expect(d,'subscription',active=True); await silent(d)
            request_id='camera_request_12345678'
            other_id='camera_request_87654321'
            async def cmd(ws, kind, id=request_id):
                await ws.send(json.dumps({'type':kind,'requestId':id}))
            await cmd(a,'camera_scan'); await silent(a) # hidden page may not request camera
            await cmd(d,'camera_scan'); pending=await expect(d,'camera_status',status='awaiting_launch',requestId=request_id)
            assert pending['launchUrl'].startswith('intent://camera/'+request_id) and pending['autoLaunching'] is True
            assert proc.stdout.readline().strip() == 'CAMERA_LAUNCH '+request_id
            await cmd(d,'camera_scan'); await expect(d,'camera_status',status='awaiting_launch',requestId=request_id)
            await cmd(d,'camera_ack'); await cmd(d,'camera_get'); await expect(d,'camera_status',status='awaiting_launch') # ACK cannot remove pending
            await cmd(d,'camera_scan',other_id); await expect(d,'camera_result',status='busy',requestId=other_id)
            proc.stdin.write('claim '+request_id+'\n'); proc.stdin.flush()
            await asyncio.sleep(.1)
            await cmd(d,'camera_get'); await expect(d,'camera_status',status='scanning')
            await presence(d,False); await expect(d,'subscription',active=False)
            proc.stdin.write('complete '+request_id+'\n'); proc.stdin.flush()
            await asyncio.sleep(.1); await cmd(d,'camera_get'); await silent(d)
            await presence(a,True); await expect(a,'subscription',active=True); await silent(a)
            await cmd(a,'camera_get',other_id); await expect(a,'camera_result',status='not_found',requestId=other_id)
            await presence(a,False); await expect(a,'subscription',active=False)
            # New transport represents the same Chrome tab after freeze/restore.
            async with connect(URL) as e:
                await expect(e,'ready',cameraScan=True); await presence(e,True); await expect(e,'subscription',active=True)
                await cmd(e,'camera_get'); result=await expect(e,'camera_result',status='ok',requestId=request_id,source='camera',format='EAN_13',text='4601234567890')
                assert result['id']=='camera-'+request_id
                await cmd(e,'camera_get'); await expect(e,'camera_result',status='ok',id=result['id'])
                await cmd(e,'camera_ack'); await cmd(e,'camera_get'); await expect(e,'camera_result',status='not_found')
                await cmd(e,'camera_scan',other_id); await expect(e,'camera_status',status='awaiting_launch',autoLaunching=True)
                # Duplicate requests must not enqueue another launch. The next stdout is for other_id.
                assert proc.stdout.readline().strip() == 'CAMERA_LAUNCH '+other_id
                proc.stdin.write('fallback '+other_id+'\n'); proc.stdin.flush()
                await asyncio.sleep(.1)
                await cmd(e,'camera_get',other_id); await expect(e,'camera_status',status='awaiting_launch',autoLaunching=False,code='auto_launch_timeout')
                await cmd(e,'camera_cancel',other_id); await expect(e,'camera_result',status='cancelled')
    print('PASS: camera automatic launch callback once, manual fallback, active gate, correlation after reconnect, ACK, cancel.')
    print('PASS: real loopback WebSocket, 4 clients, inactive sockets silent, switch, stale ACK, heartbeat priority, FIFO, retry, lease expiry, reconnect.')

if __name__ == '__main__':
    with tempfile.TemporaryDirectory() as tmp:
        classes = pathlib.Path(tmp)/'classes'; classes.mkdir()
        jar = pathlib.Path(tmp)/'smoke.jar'
        subprocess.run(['javac','-d',str(classes),str(HERE/'NanoHTTPD.java')],check=True)
        cp = os.pathsep.join((str(classes),CP))
        subprocess.run(['kotlinc',str(SRC/'LocalScannerServer.kt'),str(SRC/'ScannerConfig.kt'),str(SRC/'CameraRequests.kt'),str(SRC/'ButtonPolicy.kt'),str(HERE/'Harness.kt'),str(HERE/'JSONObject.kt'),'-classpath',cp,'-include-runtime','-d',str(jar)],check=True)
        proc = subprocess.Popen(['java','-cp',os.pathsep.join((str(jar),cp)),'com.example.idatawebview.HarnessKt'],stdin=subprocess.PIPE,stdout=subprocess.PIPE,text=True)
        try:
            assert proc.stdout.readline().strip() == 'READY'
            asyncio.run(test(proc))
        finally:
            try:
                proc.communicate('\n',timeout=15)
            except subprocess.TimeoutExpired:
                proc.kill(); proc.communicate()

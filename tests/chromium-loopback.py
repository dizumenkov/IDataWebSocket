"""Optional desktop smoke test of actual Chromium and mock localhost HTTP/WS.
Needs Python aiohttp, playwright and a Chromium binary (CHROMIUM env override).
Mock server verifies page protocol; does not validate Kotlin or Android lifecycle.
"""
import asyncio
import json
import os
from pathlib import Path
from aiohttp import web
from playwright.async_api import async_playwright, expect

HTML = Path(__file__).resolve().parents[1] / 'app/src/main/assets/scanner-test.html'
PORT = 18765

def scan(id, text):
    return {'type':'barcode','id':id,'text':text,'receivedAt':123,'source':'broadcast'}

async def main():
    received = asyncio.Queue()
    connections = asyncio.Queue()
    active = None
    async def socket(request):
        nonlocal active
        ws = web.WebSocketResponse()
        await ws.prepare(request)
        await ws.send_json({'type':'ready','protocol':2,'heartbeatMs':2000,'leaseMs':8000})
        await connections.put(ws)
        try:
            async for msg in ws:
                if msg.type != web.WSMsgType.TEXT: continue
                data=json.loads(msg.data)
                if data['type']=='presence':
                    if data['active'] and active is not ws:
                        if active is not None and not active.closed:
                            await active.send_json({'type':'subscription','active':False})
                        active=ws
                        await ws.send_json({'type':'subscription','active':True})
                    elif not data['active'] and active is ws:
                        active=None
                        await ws.send_json({'type':'subscription','active':False})
                else: await received.put((ws,data))
        finally:
            if active is ws: active=None
        return ws
    async def page(request):
        return web.Response(text=HTML.read_text(), content_type='text/html', headers={'Cache-Control':'no-store','Content-Security-Policy':f"default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src ws://127.0.0.1:{PORT}; frame-ancestors 'none'"})
    ws_app,http_app=web.Application(),web.Application()
    ws_app.router.add_get('/scan',socket);http_app.router.add_get('/scanner-test.html',page)
    ws_runner,http_runner=web.AppRunner(ws_app),web.AppRunner(http_app)
    await ws_runner.setup();await http_runner.setup()
    await web.TCPSite(ws_runner,'127.0.0.1',PORT).start();await web.TCPSite(http_runner,'127.0.0.1',PORT+1).start()
    try:
        async with async_playwright() as p:
            browser=await p.chromium.launch(executable_path=os.environ.get('CHROMIUM','/usr/bin/chromium'),headless=True,args=['--no-sandbox'])
            try:
                context=await browser.new_context()
                async def open_tab():
                    tab=await context.new_page()
                    await tab.goto(f'http://127.0.0.1:{PORT+1}/scanner-test.html')
                    await tab.bring_to_front(); await tab.locator('h1').click()
                    ws=await asyncio.wait_for(connections.get(),5)
                    await expect(tab.locator('#status')).to_have_attribute('data-state','ready')
                    return tab,ws
                a,wa=await open_tab()
                raw=' 01"\\\x1dABC\r\n\x00 '
                await wa.send_json(scan('first',raw))
                assert await asyncio.wait_for(received.get(),5)==(wa,{'type':'ack','id':'first'})
                await expect(a.locator('#tabCount')).to_have_text('1')
                assert '<GS>' in await a.locator('#last').text_content()
                b,wb=await open_tab()
                await expect(a.locator('#status')).not_to_have_attribute('data-state','ready')
                await wb.send_json(scan('second','B'))
                assert await asyncio.wait_for(received.get(),5)==(wb,{'type':'ack','id':'second'})
                await expect(b.locator('#tabCount')).to_have_text('1')
                # A late data frame must not be processed by a background page.
                if not wa.closed: await wa.send_json(scan('late','IGNORE'))
                await a.bring_to_front();await a.locator('h1').click()
                await expect(a.locator('#status')).to_have_attribute('data-state','ready')
                assert active is not None
                await active.send_json(scan('third','A'))
                assert await asyncio.wait_for(received.get(),5)==(active,{'type':'ack','id':'third'})
                await expect(a.locator('#tabCount')).to_have_text('2')
                print('PASS: Chromium, active tab switching, presence, subscription and ACK')
            finally: await browser.close()
    finally: await http_runner.cleanup();await ws_runner.cleanup()

if __name__=='__main__': asyncio.run(main())

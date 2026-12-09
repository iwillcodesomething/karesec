"""Local UI contract, not Google integration evidence. Enabled in CI."""
import os
import socket
import threading
import time
import pytest
import uvicorn
from karesec.app import create_app


@pytest.mark.skipif(os.environ.get('KARESEC_BROWSER_TEST') != '1', reason='Browser smoke enabled in CI; local browser unavailable')
def test_browser_empty_state_mobile_and_csrf(tmp_path):
    from playwright.sync_api import sync_playwright
    app=create_app(tmp_path,start_worker=False)
    sock=socket.socket();sock.bind(('127.0.0.1',0))
    port=sock.getsockname()[1]
    server=uvicorn.Server(uvicorn.Config(app,log_level='error'))
    thread=threading.Thread(target=server.run,kwargs={'sockets':[sock]},daemon=True)
    thread.start()
    deadline=time.monotonic()+10
    while not server.started and time.monotonic()<deadline:
        time.sleep(.05)
    assert server.started
    try:
        with sync_playwright() as p:
            browser=p.chromium.launch(headless=True)
            page=browser.new_page(viewport={'width':390,'height':844})
            errors=[]
            page.on('pageerror',lambda e:errors.append(str(e)))
            page.goto(f'http://127.0.0.1:{port}')
            page.get_by_role('heading',name='Bir sonraki gönderini bul.').wait_for()
            assert not page.evaluate('document.documentElement.scrollWidth > innerWidth')
            page.get_by_role('button',name='Bana gönderi bul →').click()
            page.get_by_role('heading',name='Adaylar bulunuyor').wait_for()
            assert page.get_by_role('button',name='Durdur').is_visible()
            page.get_by_role('button',name='Durdur',exact=True).click()
            page.get_by_role('button',name='Kesilen işlemi sürdür').wait_for()
            assert not errors
            browser.close()
    finally:
        server.should_exit=True
        thread.join(timeout=10)
        sock.close()

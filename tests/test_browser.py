"""Yerel arayüzün gerçek tarayıcıda uçtan uca denemesi (deneme klasörüyle).

Google Fotoğraflar entegrasyonunun kanıtı değildir. CI'da KARESEC_BROWSER_TEST=1 ile çalışır.
"""
import os
import socket
import threading
import time

import pytest
import uvicorn

from karesec.app import create_app


@pytest.mark.skipif(os.environ.get("KARESEC_BROWSER_TEST") != "1", reason="Tarayıcı denemesi CI'da çalışır")
def test_browser_demo_flow_mobile(tmp_path, library):
    from playwright.sync_api import expect, sync_playwright
    app = create_app(tmp_path / "home", demo_dir=str(library))
    sock = socket.socket()
    sock.bind(("127.0.0.1", 0))
    port = sock.getsockname()[1]
    server = uvicorn.Server(uvicorn.Config(app, log_level="error"))
    thread = threading.Thread(target=server.run, kwargs={"sockets": [sock]}, daemon=True)
    thread.start()
    deadline = time.monotonic() + 10
    while not server.started and time.monotonic() < deadline:
        time.sleep(0.05)
    assert server.started
    try:
        with sync_playwright() as p:
            browser = p.chromium.launch(headless=True)
            page = browser.new_page(viewport={"width": 390, "height": 844}, accept_downloads=True)
            errors = []
            page.on("pageerror", lambda e: errors.append(str(e)))
            page.on("console", lambda m: m.type == "error" and errors.append(m.text))
            page.goto(f"http://127.0.0.1:{port}")
            page.get_by_role("heading", name="Bir sonraki gönderini bul.").wait_for()
            expect(page.get_by_text("Deneme modu")).to_be_visible()
            assert not page.evaluate("document.documentElement.scrollWidth > innerWidth")
            page.get_by_role("button", name="Bana gönderi bul").click()
            page.locator("#progress").wait_for()
            expect(page.locator(".steps li").first).to_have_text("Adaylar bulunuyor")
            page.get_by_role("heading", name="Öneri 1", exact=False).wait_for(timeout=90000)
            page.get_by_role("button", name="Aramaya devam et").wait_for(timeout=90000)
            with page.expect_download() as dl:
                page.get_by_role("link", name="Dışa aktar (1080 px)").first.click()
            assert dl.value.suggested_filename.endswith(".zip")
            page.get_by_role("button", name="Bunu sevdim").first.click()
            page.get_by_role("button", name="Beğenildi").first.wait_for()
            page.get_by_role("button", name="1:1").first.click()
            expect(page.get_by_role("button", name="1:1").first).to_have_class("on")
            assert not page.evaluate("document.documentElement.scrollWidth > innerWidth")
            assert not errors, errors
            browser.close()
    finally:
        server.should_exit = True
        thread.join(timeout=10)
        sock.close()

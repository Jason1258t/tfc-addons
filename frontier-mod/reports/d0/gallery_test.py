# /// script
# requires-python = ">=3.12"
# dependencies = ["playwright==1.66.1"]
# ///
from pathlib import Path
from playwright.sync_api import sync_playwright

root = Path(__file__).resolve().parent
with sync_playwright() as pw:
    browser = pw.chromium.launch()
    page = browser.new_page()
    errors = []
    page.on('pageerror',lambda e: errors.append(str(e)))
    page.goto((root/'index.html').as_uri())
    for width in [1380,390]:
        seen=set()
        page.set_viewport_size(dict(width=width,height=920))
        for button in page.locator('#views button').all():
            button.click()
            page.wait_for_function('Array.from(document.images).every(i=>i.complete && i.naturalWidth===1280 && i.naturalHeight===720)',timeout=5000)
            assert page.evaluate('document.documentElement.scrollWidth <= innerWidth')
            seen.update(page.evaluate('Array.from(document.images,i=>i.currentSrc)'))
        assert len(seen)==30,seen
        print('PASS',width,'px',len(seen),'originals')
    assert not errors,errors
    browser.close()

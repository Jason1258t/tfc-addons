# /// script
# requires-python = ">=3.12"
# dependencies = ["playwright==1.66.1"]
# ///
"""Optional UI smoke test with local headless Chromium."""

from playwright.sync_api import sync_playwright

from design import ROOT, SIZES

with sync_playwright() as pw:
    browser = pw.chromium.launch()
    page = browser.new_page(viewport={"width": 1380, "height": 940})
    errors = []
    page.on("pageerror", lambda e: errors.append(str(e)))
    page.goto((ROOT / "index.html").as_uri())
    for button in page.locator("#views button").all():
        button.click()
        page.wait_for_function(
            "Array.from(document.images).every(i=>i.complete && i.naturalWidth===1536)"
        )
    for i, (w, h, d) in enumerate(SIZES):
        page.locator("#levels button").nth(i).click()
        for y in range(h):
            page.locator("#slider").fill(str(y))
            assert page.locator("#grid button").count() == w * d
            assert page.locator("#elevation").inner_text() == f"Y = {y} / {h - 1}"
    page.locator("#jobs").select_option("desk")
    assert "(10, 5, 3)" in page.locator("#detail").inner_text()
    page.locator("#p10-2").click()
    assert "planks/oak" in page.locator("#detail").inner_text()
    page.locator("#delta").check()
    for width in (1380, 390):
        page.set_viewport_size({"width": width, "height": 940})
        assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")
    assert not errors, errors
    browser.close()
    print("PASS 21 images, 24 layers, desk selection, mobile and desktop widths")

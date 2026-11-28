"""Подписанный технический рендер визуального задела следующих этапов."""
from pathlib import Path
import subprocess
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[1]
REPO = ROOT.parents[1]
OUT = ROOT / "art" / "renders"
OUT.mkdir(parents=True, exist_ok=True)
ids = ["frontier:block/job_board", "frontier:block/payroll_chest", "frontier:block/stock_ledger"]
subprocess.run(
    ["node", str(REPO / "scripts/mcp/render.mjs"), str(ROOT), *ids, "--kind", "model", "--out", str(OUT), "--size", "512"],
    cwd=REPO,
    check=True,
)
subprocess.run(
    ["node", str(REPO / "scripts/mcp/render.mjs"), str(ROOT), "frontier:room_key", "--kind", "item", "--out", str(OUT), "--size", "512"],
    cwd=REPO,
    check=True,
)


def font(size):
    try:
        return ImageFont.truetype("/System/Library/Fonts/Supplemental/Arial.ttf", size)
    except OSError:
        return ImageFont.load_default(size=size)


sheet = Image.new("RGB", (1024, 1120), (239, 232, 214))
d = ImageDraw.Draw(sheet)
d.text((28, 22), "FRONTIER · ВИЗУАЛЬНЫЙ ЗАДЕЛ ЭТАПОВ 1–4", font=font(30), fill=(43, 47, 42))
items = [
    ("block_job_board.png", "Доска вакансий"),
    ("block_payroll_chest.png", "Касса зарплатного фонда"),
    ("block_stock_ledger.png", "Складской учёт"),
    ("room_key.png", "Ключ от комнаты"),
]
for i, (file, label) in enumerate(items):
    x, y = (i % 2) * 512, 70 + (i // 2) * 512
    image = Image.open(OUT / file).convert("RGBA")
    panel = Image.new("RGBA", image.size, (239, 232, 214, 255))
    panel.alpha_composite(image)
    sheet.paste(panel.convert("RGB"), (x, y))
    d.text((x + 24, y + 462), label, font=font(24), fill=(43, 47, 42))
d.text((28, 1090), "Технические рендеры подготовленных моделей · блоки и предмет ещё не зарегистрированы", font=font(18), fill=(94, 88, 72))
sheet.save(ROOT / "art" / "future_assets_preview.png")

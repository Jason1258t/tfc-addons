"""Общий технический рендер фактории штатным рендерером игровых моделей."""
import json
from pathlib import Path
import subprocess
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[1]
REPO = ROOT.parents[1]
RES = ROOT / "src/main/resources"
OUT = ROOT / "art" / "renders"
OUT.mkdir(parents=True, exist_ok=True)


def faces(side, top=None, south=None):
    top = top or side
    # Явный UV обязателен: у элементов 48×48 автоматический UV выходит за 0–16.
    return {
        direction: {"texture": texture, "uv": [0, 0, 16, 16]}
        for direction, texture in {
            "down": side, "up": top, "north": side, "south": south or side, "west": side, "east": side,
        }.items()
    }


def element(x, y, z, side, top=None, south=None):
    return {
        "from": [x * 16, y * 16, z * 16],
        "to": [(x + 1) * 16, (y + 1) * 16, (z + 1) * 16],
        "faces": faces(side, top, south),
    }


def model(cutaway):
    frame = "frontier:block/factoria_frame_side"
    formed = "frontier:block/factoria_frame_formed"
    roof = "frontier:block/factoria_roof_formed"
    elements = []
    for z in range(3):
        for x in range(3):
            elements.append(element(x, 0, z, frame, "tfc:block/wood/planks/oak"))
            if not cutaway:
                elements.append(element(x, 2, z, roof))
    for x, z in ((0, 0), (2, 0), (0, 2), (2, 2)):
        if not cutaway:
            elements.append(element(x, 1, z, formed, frame))
    core = element(1, 1, 1, frame, "tfc:block/wood/planks/oak")
    for direction in ("north", "south", "east", "west"):
        core["faces"][direction]["texture"] = "frontier:block/factoria_core_front"
    elements.append(core)
    return {"parent": "minecraft:block/block", "textures": {"particle": frame}, "elements": elements}


names = ("factoria_assembled", "factoria_cutaway")
try:
    for name, cutaway in zip(names, (False, True)):
        path = RES / f"assets/frontier/models/block/{name}.json"
        path.write_text(json.dumps(model(cutaway)), encoding="utf-8")
        subprocess.run(
            [
                "node", str(REPO / "scripts/mcp/render.mjs"), str(ROOT),
                f"frontier:block/{name}", "--kind", "model", "--out", str(OUT),
                "--size", "768", "--aa", "2",
            ],
            cwd=REPO,
            check=True,
        )
finally:
    for name in names:
        (RES / f"assets/frontier/models/block/{name}.json").unlink(missing_ok=True)


def label(draw, xy, text, size=28, fill=(43, 47, 42)):
    try:
        font = ImageFont.truetype("/System/Library/Fonts/Supplemental/Arial.ttf", size)
    except OSError:
        font = ImageFont.load_default(size=size)
    draw.text(xy, text, font=font, fill=fill)


sheet = Image.new("RGB", (1536, 916), (239, 232, 214))
for i, name in enumerate(names):
    image = Image.open(OUT / f"block_{name}.png").convert("RGBA")
    panel = Image.new("RGBA", image.size, (239, 232, 214, 255))
    panel.alpha_composite(image)
    sheet.paste(panel.convert("RGB"), (i * 768, 70))
d = ImageDraw.Draw(sheet)
label(d, (28, 20), "ФАКТОРИЯ · СОБРАННАЯ СХЕМА 3×3×3", 30)
label(d, (796, 20), "РАЗРЕЗ · ВИДЕН КОНТРОЛЛЕР", 30)
label(d, (28, 852), "23 блока: помост 3×3 · 4 столба · ядро · навес 3×3", 26)
label(d, (28, 884), "Технический рендер игровых моделей, не скриншот клиента", 20, (94, 88, 72))
sheet.save(ROOT / "art/factoria_assembled.png")

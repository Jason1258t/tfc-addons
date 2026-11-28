"""Механическая подготовка игровых PNG из сохранённых оригиналов."""
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).resolve().parents[1]
ART = ROOT / "art" / "generated"
RES = ROOT / "src" / "main" / "resources" / "assets" / "frontier" / "textures"


def save_block(source: str, target: str) -> None:
    image = Image.open(ART / source).convert("RGB").resize((16, 16), Image.Resampling.BOX)
    image = image.quantize(colors=12, method=Image.Quantize.MEDIANCUT).convert("RGB")
    path = RES / "block" / target
    path.parent.mkdir(parents=True, exist_ok=True)
    image.save(path)


for src, dst in {
    "frame_side.png": "factoria_frame_side.png",
    "frame_formed.png": "factoria_frame_formed.png",
    "roof_canvas.png": "factoria_roof.png",
    "core_front.png": "factoria_core_front.png",
    "stall_awning.png": "market_stall_awning.png",
}.items():
    save_block(src, dst)

planner = Image.open(ART / "market_planner.png").convert("RGBA").resize((16, 16), Image.Resampling.LANCZOS)
planner = planner.quantize(colors=16, method=Image.Quantize.FASTOCTREE).convert("RGBA")
planner.putalpha(planner.getchannel("A").point(lambda a: 255 if a >= 96 else 0))
(RES / "item").mkdir(parents=True, exist_ok=True)
planner.save(RES / "item" / "market_planner.png")

# Ванильная развёртка сохраняет лицо и руки; одежда собирается по UV-зонам из палитры концептов.
base = Image.open(ROOT / "art" / "references" / "villager_base.png").convert("RGBA")
base = base.resize((64, 64), Image.Resampling.NEAREST)
skins = RES / "entity"
skins.mkdir(parents=True, exist_ok=True)
palettes = {
    "guest_wanderer": ((82, 103, 70), (61, 79, 54), (67, 48, 32), (190, 184, 148)),
    "trader_supplier": ((39, 85, 96), (29, 63, 73), (75, 49, 32), (215, 207, 178)),
    "trader_broker": ((111, 42, 53), (77, 29, 39), (59, 56, 53), (198, 183, 154)),
}
# Грани UV основных частей тела жителя 64×64.
body_front = (20, 20, 28, 32)
body_back = (32, 20, 40, 32)
body_sides = [(16, 20, 20, 32), (28, 20, 32, 32)]
legs = [(4, 20, 8, 32), (20, 52, 24, 64), (0, 20, 4, 32), (16, 52, 20, 64)]
arms = [(44, 20, 48, 32), (52, 20, 56, 32)]
for name, (main, dark, leather, linen) in palettes.items():
    im = base.copy()
    px = im.load()
    def fill(box, color):
        for y in range(box[1], box[3]):
            for x in range(box[0], box[2]):
                if px[x, y][3]:
                    px[x, y] = color
    fill(body_front, main)
    fill(body_back, main)
    for box in body_sides:
        fill(box, dark)
    # Рубашка, ремень, пряжка и два вертикальных края жилета.
    for y in range(20, 23):
        for x in range(23, 25):
            px[x, y] = linen
    for box in [body_front, body_back, *body_sides]:
        for x in range(box[0], box[2]):
            if px[x, 28][3]:
                px[x, 28] = leather
    px[23, 28] = (198, 157, 63)
    for x in (20, 27):
        for y in range(20, 28):
            px[x, y] = dark
    for box in legs:
        fill(box, dark)
        for y in range(box[3] - 4, box[3]):
            for x in range(box[0], box[2]):
                if px[x, y][3]:
                    px[x, y] = leather
    for box in arms:
        for y in range(20, 26):
            for x in range(box[0], box[2]):
                if px[x, y][3]:
                    px[x, y] = main
        for y in range(26, 28):
            for x in range(box[0], box[2]):
                if px[x, y][3]:
                    px[x, y] = linen
    # Верхний слой головы: капюшон у гостя, шапки у торговцев.
    for box in [(32, 0, 64, 16)]:
        for y in range(box[1], box[3]):
            for x in range(box[0], box[2]):
                if px[x, y][3]:
                    px[x, y] = main if y < 12 else dark
    # У жителя нестандартная UV-развёртка: перекрашиваем все тканевые пиксели,
    # не затрагивая кожу; так сохраняются складки ванильной основы.
    for y in range(16, 64):
        for x in range(64):
            r, g, b, a = px[x, y]
            if not a:
                continue
            is_skin = r > g * 1.08 and r > b * 1.12
            if is_skin:
                continue
            if y >= 28 and max(r, g, b) < 125:
                px[x, y] = leather
            elif (r + g + b) / 3 > 155:
                px[x, y] = linen
            else:
                shade = (r + g + b) / 3
                px[x, y] = main if shade > 85 else dark
    im.save(skins / f"{name}.png")

# Контрольный лист для просмотра нативных ассетов без сглаживания.
files = [*sorted((RES / "block").glob("*.png")), RES / "item" / "market_planner.png", *sorted(skins.glob("*.png"))]
thumbs = []
for path in files:
    image = Image.open(path).convert("RGBA")
    if image.size != (64, 64):
        image.thumbnail((16, 16))
    canvas = Image.new("RGBA", (256, 256))
    enlarged = image.resize((256, 256), Image.Resampling.NEAREST)
    canvas.alpha_composite(enlarged)
    thumbs.append((path.stem, canvas))
sheet = Image.new("RGBA", (768, ((len(thumbs) + 2) // 3) * 288), (34, 34, 34, 255))
from PIL import ImageDraw
draw = ImageDraw.Draw(sheet)
for i, (label, image) in enumerate(thumbs):
    x, y = (i % 3) * 256, (i // 3) * 288
    sheet.alpha_composite(image, (x, y))
    draw.text((x + 6, y + 260), label, fill=(240, 240, 240, 255))
sheet.convert("RGB").save(ROOT / "art" / "assets_preview.png")

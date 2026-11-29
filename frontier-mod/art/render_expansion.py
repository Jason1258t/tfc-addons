"""Подписанные рендеры визуального расширения и три схемы компоновки."""
from copy import deepcopy
import json
from pathlib import Path
import subprocess
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[1]
REPO = ROOT.parents[1]
RES = ROOT / "src/main/resources"
MODELS = RES / "assets/frontier/models/block"
OUT = ROOT / "art" / "renders"
OUT.mkdir(parents=True, exist_ok=True)


def font(size):
    try:
        return ImageFont.truetype("/System/Library/Fonts/Supplemental/Arial.ttf", size)
    except OSError:
        return ImageFont.load_default(size=size)


def render(ids, kind, size=512):
    subprocess.run(
        ["node", str(REPO / "scripts/mcp/render.mjs"), str(ROOT), *ids, "--kind", kind, "--out", str(OUT), "--size", str(size), "--aa", "2"],
        cwd=REPO,
        check=True,
    )


block_ids = [
    "frontier:block/market_stall_supplier",
    "frontier:block/market_stall_broker",
    "frontier:block/warehouse_rack",
    "frontier:block/construction_table",
]
item_ids = ["frontier:schematic_order", "frontier:building_blueprint", "frontier:courier_route"]
render(block_ids, "model")
render(item_ids, "item")


def load_model(name):
    data = json.loads((MODELS / f"{name}.json").read_text(encoding="utf-8"))
    parent = data.get("parent", "")
    if parent.startswith("frontier:block/"):
        base = load_model(parent.removeprefix("frontier:block/"))
        return {
            "textures": {**base["textures"], **data.get("textures", {})},
            "elements": data.get("elements", base["elements"]),
        }
    if parent == "minecraft:block/orientable_with_bottom":
        textures = data.get("textures", {})
        return {
            "textures": textures,
            "elements": [{
                "from": [0, 0, 0],
                "to": [16, 16, 16],
                "faces": {
                    "north": {"texture": "#front"},
                    "south": {"texture": "#side"},
                    "west": {"texture": "#side"},
                    "east": {"texture": "#side"},
                    "up": {"texture": "#top"},
                    "down": {"texture": "#bottom"},
                },
            }],
        }
    return {"textures": data.get("textures", {}), "elements": data.get("elements", [])}


def default_uv(face, element):
    x0, y0, z0 = element["from"]
    x1, y1, z1 = element["to"]
    if face in ("north", "south"):
        return [x0, 16 - y1, x1, 16 - y0]
    if face in ("east", "west"):
        return [z0, 16 - y1, z1, 16 - y0]
    return [x0, z0, x1, z1]


def scene_model(placements):
    textures = {}
    elements = []
    for index, (name, offset) in enumerate(placements):
        model = load_model(name)
        prefix = f"part{index}"
        for key, value in model["textures"].items():
            textures[f"{prefix}_{key}"] = value
        for source in model["elements"]:
            element = deepcopy(source)
            element["from"] = [v + offset[i] for i, v in enumerate(source["from"])]
            element["to"] = [v + offset[i] for i, v in enumerate(source["to"])]
            for side, face in element["faces"].items():
                if face["texture"].startswith("#"):
                    face["texture"] = f"#{prefix}_{face['texture'][1:]}"
                face["uv"] = face.get("uv", default_uv(side, source))
            elements.append(element)
    textures["particle"] = "frontier:block/factoria_frame_side"
    return {"parent": "minecraft:block/block", "textures": textures, "elements": elements}


scenes = {
    "frontier_market_square": [
        ("market_stall_supplier", (0, 0, 16)),
        ("market_stall_broker", (32, 0, 16)),
        ("market_stall", (16, 0, 32)),
        ("factoria_core", (16, 0, 0)),
    ],
    "frontier_warehouse": [
        ("warehouse_rack", (0, 0, 0)),
        ("warehouse_rack", (16, 0, 0)),
        ("warehouse_rack", (32, 0, 0)),
        ("warehouse_rack", (0, 0, 24)),
        ("warehouse_rack", (32, 0, 24)),
        ("stock_ledger", (16, 0, 24)),
    ],
    "frontier_construction_site": [
        ("construction_table", (0, 0, 16)),
        ("construction_table", (32, 0, 16)),
        ("job_board", (16, 0, 0)),
        ("stock_ledger", (16, 0, 32)),
    ],
}
try:
    for name, placements in scenes.items():
        path = MODELS / f"{name}.json"
        path.write_text(json.dumps(scene_model(placements)), encoding="utf-8")
        render([f"frontier:block/{name}"], "model", 640)
finally:
    for name in scenes:
        (MODELS / f"{name}.json").unlink(missing_ok=True)


def panel(image, size, background):
    canvas = Image.new("RGBA", (size, size), (*background, 255))
    canvas.alpha_composite(Image.open(image).convert("RGBA"))
    return canvas


assets = [
    ("block_market_stall_supplier.png", "Лавка снабженца"),
    ("block_market_stall_broker.png", "Лавка скупщика"),
    ("block_warehouse_rack.png", "Складской стеллаж"),
    ("block_construction_table.png", "Стол чертежей"),
    ("schematic_order.png", "Заказ схемы"),
    ("building_blueprint.png", "Строительный чертёж"),
    ("courier_route.png", "Маршрутный лист курьера"),
]
gallery = Image.new("RGB", (1536, 1780), (239, 232, 214))
d = ImageDraw.Draw(gallery)
d.text((28, 22), "FRONTIER · РЫНОК, СКЛАД И СТРОИТЕЛЬСТВО", font=font(30), fill=(43, 47, 42))
for i, (file, label) in enumerate(assets):
    x, y = (i % 3) * 512, 80 + (i // 3) * 552
    background = (239, 232, 214) if i < 4 else ((48, 52, 53) if i % 2 else (239, 232, 214))
    gallery.paste(panel(OUT / file, 512, background).convert("RGB"), (x, y))
    d.text((x + 20, y + 510), label, font=font(23), fill=(43, 47, 42))
d.text((28, 1738), "Технические рендеры моделей · новые блоки и предметы ещё не зарегистрированы", font=font(19), fill=(94, 88, 72))
gallery.save(ROOT / "art/expansion_assets_preview.png")

scene_gallery = Image.new("RGB", (1920, 744), (239, 232, 214))
d = ImageDraw.Draw(scene_gallery)
for i, (name, label) in enumerate(zip(scenes, ("Рыночная площадь", "Склад", "Стройплощадка"))):
    scene_gallery.paste(panel(OUT / f"block_{name}.png", 640, (239, 232, 214)).convert("RGB"), (i * 640, 64))
    d.text((i * 640 + 24, 20), label, font=font(30), fill=(43, 47, 42))
d.text((24, 710), "Схемы компоновки из игровых моделей · технические рендеры, не скриншоты клиента", font=font(20), fill=(94, 88, 72))
scene_gallery.save(ROOT / "art/expansion_scenes_preview.png")

gui = Image.open(RES / "assets/frontier/textures/gui/factoria_core.png").convert("RGB").resize((352, 380), Image.Resampling.NEAREST)
gui_sheet = Image.new("RGB", (408, 456), (239, 232, 214))
gui_sheet.paste(gui, (28, 20))
d = ImageDraw.Draw(gui_sheet)
d.text((28, 410), "Ядро фактории · фон GUI 176×190", font=font(20), fill=(43, 47, 42))
d.text((28, 434), "Только текстура; слоты и поведение не реализованы", font=font(15), fill=(94, 88, 72))
gui_sheet.save(ROOT / "art/factoria_core_gui_preview.png")

"""Механическая подготовка игровых PNG из сохранённых оригиналов."""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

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
    "market_stall_supplier_awning.png": "market_stall_supplier_awning.png",
    "market_stall_broker_awning.png": "market_stall_broker_awning.png",
    "construction_table.png": "construction_table_top.png",
    "job_board_front.png": "job_board_front.png",
    "payroll_chest_front.png": "payroll_chest_front.png",
    "stock_ledger_front.png": "stock_ledger_front.png",
}.items():
    save_block(src, dst)

# Прозрачный фасад стеллажа сохраняет пустоты между полками.
rack = Image.open(ART / "warehouse_rack.png").convert("RGBA").resize((16, 16), Image.Resampling.LANCZOS)
rack = rack.quantize(colors=24, method=Image.Quantize.FASTOCTREE).convert("RGBA")
rack.putalpha(rack.getchannel("A").point(lambda a: 255 if a >= 96 else 0))
rack.save(RES / "block/warehouse_rack.png")

# Технический фон будущего GUI; слоты и поведение здесь не программируются.
gui = Image.open(ART / "factoria_core_gui.png").convert("RGB").resize((176, 190), Image.Resampling.LANCZOS)
gui = gui.quantize(colors=48, method=Image.Quantize.MEDIANCUT).convert("RGB")
(RES / "gui").mkdir(parents=True, exist_ok=True)
gui.save(RES / "gui/factoria_core.png")

# Собранный навес получает деревянную окантовку и швы: formed=true видно не только снизу.
roof = Image.open(RES / "block/factoria_roof.png").convert("RGB")
frame = Image.open(RES / "block/factoria_frame_side.png").convert("RGB")
wood = frame.getpixel((7, 7))
iron = frame.getpixel((0, 7))
for x, y in [(x, y) for x in range(16) for y in range(16) if x in (0, 15) or y in (0, 15)]:
    roof.putpixel((x, y), wood)
for p in (0, 15):
    roof.putpixel((p, p), iron)
roof.save(RES / "block/factoria_roof_formed.png")


def save_item(source: str, target: str) -> None:
    source_image = Image.open(ART / source).convert("RGBA")
    if source == "room_key.png":
        source_image = source_image.crop(source_image.getbbox())
        source_image.thumbnail((14, 14), Image.Resampling.LANCZOS)
        padded = Image.new("RGBA", (16, 16))
        padded.alpha_composite(source_image, ((16 - source_image.width) // 2, (16 - source_image.height) // 2))
        source_image = padded
    image = source_image.resize((16, 16), Image.Resampling.LANCZOS)
    image = image.quantize(colors=16, method=Image.Quantize.FASTOCTREE).convert("RGBA")
    image.putalpha(image.getchannel("A").point(lambda a: 255 if a >= 96 else 0))
    (RES / "item").mkdir(parents=True, exist_ok=True)
    image.save(RES / "item" / target)


save_item("market_planner.png", "market_planner.png")
save_item("room_key.png", "room_key.png")
save_item("schematic_order.png", "schematic_order.png")
save_item("building_blueprint.png", "building_blueprint.png")
save_item("courier_route.png", "courier_route.png")

# Ванильная развёртка сохраняет лицо и руки; одежда собирается по UV-зонам из палитры концептов.
base = Image.open(ROOT / "art" / "references" / "villager_base.png").convert("RGBA")
base = base.resize((64, 64), Image.Resampling.NEAREST)
skins = RES / "entity"
skins.mkdir(parents=True, exist_ok=True)
palettes = {
    "guest_wanderer": ((82, 103, 70), (61, 79, 54), (67, 48, 32), (190, 184, 148)),
    "guest_traveler": ((135, 91, 48), (91, 62, 38), (60, 46, 35), (207, 190, 151)),
    "guest_pilgrim": ((91, 78, 111), (65, 55, 82), (64, 48, 38), (196, 184, 165)),
    "trader_supplier": ((39, 85, 96), (29, 63, 73), (75, 49, 32), (215, 207, 178)),
    "trader_supplier_caravan": ((58, 103, 94), (37, 72, 68), (82, 51, 32), (215, 198, 155)),
    "trader_broker": ((111, 42, 53), (77, 29, 39), (59, 56, 53), (198, 183, 154)),
    "trader_broker_caravan": ((128, 66, 47), (88, 43, 35), (56, 51, 47), (208, 190, 157)),
    "worker_stockkeeper": ((166, 125, 43), (112, 79, 33), (72, 47, 28), (212, 198, 155)),
    "worker_courier": ((52, 82, 105), (36, 58, 78), (76, 49, 30), (203, 190, 151)),
    "worker_cheesemaker": ((103, 111, 77), (72, 80, 55), (80, 51, 29), (220, 213, 181)),
    "worker_distiller": ((81, 49, 68), (55, 36, 47), (68, 46, 32), (187, 181, 163)),
    "worker_animal_keeper": ((83, 91, 48), (55, 64, 35), (100, 62, 34), (198, 183, 139)),
    "worker_builder": ((137, 53, 42), (94, 38, 33), (72, 46, 29), (205, 190, 153)),
    "trader_contractor": ((166, 112, 42), (112, 72, 32), (70, 46, 29), (215, 204, 169)),
    "trader_schematic": ((38, 76, 101), (27, 52, 72), (70, 46, 31), (213, 207, 181)),
    "guest_job_seeker": ((63, 91, 88), (43, 65, 63), (78, 54, 36), (197, 190, 158)),
    "worker_farmer": ((91, 103, 51), (62, 73, 38), (84, 54, 30), (220, 211, 175)),
    "worker_artisan": ((125, 60, 40), (83, 40, 31), (67, 46, 32), (207, 194, 164)),
}
# Грани UV основных частей тела жителя 64×64.
body_front = (20, 20, 28, 32)
body_back = (32, 20, 40, 32)
body_sides = [(16, 20, 20, 32), (28, 20, 32, 32)]
legs = [(4, 20, 8, 32), (20, 52, 24, 64), (0, 20, 4, 32), (16, 52, 20, 64)]
arms = [(44, 22, 60, 26)]  # Скрещенные руки VillagerModel, одна деталь 16×4.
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
    # Верхний слой головы: капюшон у гостя, шапки у торговцев и работников.
    # В незаполненной ванильной основе этот слой прозрачен, поэтому создаём его заново.
    for y in range(0, 16):
        for x in range(32, 64):
            px[x, y] = (0, 0, 0, 0)
    hat = (183, 150, 59) if name == "worker_farmer" else main
    for y in range(0, 8):
        for x in range(32, 64):
            px[x, y] = (*hat, 255)
    for y in range(8, 11):
        for x in range(32, 64):
            px[x, y] = (*hat, 255)
    # Перекраска ткани по яркости исходной складки. Лицо находится выше y=16;
    # эвристику «кожа по цвету» здесь не используем: она ошибочно сохраняет сапоги телесными.
    for y in range(16, 64):
        for x in range(64):
            r, g, b, a = px[x, y]
            if not a:
                continue
            if y >= 28 and max(r, g, b) < 125:
                px[x, y] = leather
            elif (r + g + b) / 3 > 155:
                px[x, y] = linen
            else:
                shade = (r + g + b) / 3
                px[x, y] = main if shade > 85 else dark
    # Рабочие роли различаются не только цветом: фартук, шарф или инструментальный пояс.
    if name in {"worker_stockkeeper", "worker_cheesemaker", "worker_distiller", "worker_animal_keeper"}:
        for y in range(23, 32):
            for x in range(21, 27):
                px[x, y] = dark if name == "worker_distiller" else leather
        for x in (21, 26):
            for y in range(20, 23):
                px[x, y] = dark
    if name in {"worker_courier", "trader_schematic", "guest_job_seeker"}:
        for i in range(7):
            px[21 + i, 21 + i] = leather
            if i < 6:
                px[22 + i, 21 + i] = leather
        for x in range(20, 28):
            px[x, 20] = linen
    if name in {"worker_builder", "trader_contractor"}:
        for y in (24, 27):
            for x in range(21, 27):
                px[x, y] = (177, 132, 53)
        px[26, 29] = (74, 98, 119)
    if name == "trader_schematic":
        px[25, 23] = (198, 157, 63)
        px[26, 23] = (198, 157, 63)
        px[26, 29] = (215, 207, 181)
    if name == "guest_job_seeker":
        for x, y in ((21, 25), (25, 30), (2, 27), (18, 58)):
            px[x, y] = linen
    if name in {"worker_farmer", "worker_artisan"}:
        apron = linen if name == "worker_farmer" else (48, 53, 52)
        for y in range(23, 32):
            for x in range(21, 27):
                px[x, y] = apron
        for x in (21, 26):
            for y in range(20, 23):
                px[x, y] = apron
        for x in (22, 24):
            px[x, 25] = leather
        px[26, 29] = (177, 132, 53)
    im.save(skins / f"{name}.png")


def font(size):
    try:
        return ImageFont.truetype("/System/Library/Fonts/Supplemental/Arial.ttf", size)
    except OSError:
        return ImageFont.load_default(size=size)


# Контрольный лист нативных ассетов без сглаживания.
files = [*sorted((RES / "block").glob("*.png")), *sorted((RES / "item").glob("*.png")), *sorted(skins.glob("*.png"))]
thumbs = []
for path in files:
    image = Image.open(path).convert("RGBA")
    canvas = Image.new("RGBA", (256, 256))
    enlarged = image.resize((256, 256), Image.Resampling.NEAREST)
    canvas.alpha_composite(enlarged)
    thumbs.append((path.stem, canvas))
sheet = Image.new("RGBA", (768, ((len(thumbs) + 2) // 3) * 288), (34, 34, 34, 255))
draw = ImageDraw.Draw(sheet)
for i, (label, image) in enumerate(thumbs):
    x, y = (i % 3) * 256, (i // 3) * 288
    sheet.alpha_composite(image, (x, y))
    draw.text((x + 6, y + 260), label, fill=(240, 240, 240, 255))
sheet.convert("RGB").save(ROOT / "art" / "assets_preview.png")

# Лицевые проекции развёрток — для сравнения одежды, а не для проверки UV на клиенте.
def skin_front(im):
    out = Image.new("RGBA", (16, 32))
    for dst, box in [
        ((4, 0), (8, 8, 16, 16)), ((4, 8), (20, 20, 28, 32)),
        ((4, 20), (0, 22, 4, 34)), ((8, 20), (0, 22, 4, 34)),
    ]:
        out.paste(im.crop(box), dst)
    # У VillagerModel руки не опущены: это одна сложенная деталь 16×4 с UV (44,22).
    out.alpha_composite(im.crop((44, 22, 60, 26)), (0, 19))
    out.alpha_composite(im.crop((40, 8, 48, 16)), (4, 0))
    return out


labels = {
    "guest_wanderer": "Гость · шалфей", "guest_traveler": "Гость · охра", "guest_pilgrim": "Гость · слива",
    "trader_supplier": "Снабженец", "trader_supplier_caravan": "Снабженец · караван",
    "trader_broker": "Скупщик", "trader_broker_caravan": "Скупщик · караван",
    "worker_stockkeeper": "Кладовщик", "worker_courier": "Курьер", "worker_cheesemaker": "Сыровар",
    "worker_distiller": "Винокур", "worker_animal_keeper": "Животновод", "worker_builder": "Строитель",
    "trader_contractor": "Подрядчик", "trader_schematic": "Торговец схемами",
    "guest_job_seeker": "Соискатель работы", "worker_farmer": "Фермер", "worker_artisan": "Ремесленник",
}
names = list(palettes)
rows = (len(names) + 4) // 5
gallery = Image.new("RGB", (5 * 224, rows * 400 + 40), (239, 232, 214))
d = ImageDraw.Draw(gallery)
for i, name in enumerate(names):
    x, y = (i % 5) * 224, (i // 5) * 400
    image = skin_front(Image.open(skins / f"{name}.png").convert("RGBA")).resize((160, 320), Image.Resampling.NEAREST)
    gallery.paste(image, (x + 32, y + 12), image)
    d.text((x + 12, y + 348), labels[name], font=font(20), fill=(43, 47, 42))
d.text((16, rows * 400 + 8), "Технические проекции игровых скинов 64×64 · Easy NPC", font=font(20), fill=(94, 88, 72))
gallery.save(ROOT / "art" / "skins_preview.png")

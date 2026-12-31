"""One-block enamel cold cabinet. Model coordinates are in sixteenths, front north."""
import json
from pathlib import Path
from PIL import Image, ImageDraw

root = Path(__file__).resolve().parents[1] / "src/main/resources/assets/destroy_extras"
textures = root / "textures/block/machines"
path = "destroy_extras:block/machines/refrigerator_"
model = "destroy_extras:block/refrigerator"


def write(file, data):
    (root / file).write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n")


def tile(name, color):
    def tone(n):
        return tuple(max(0, min(255, v + n)) for v in color)

    im = Image.new("RGB", (16, 16), color)
    d = ImageDraw.Draw(im)
    d.line((0, 15, 0, 0, 15, 0), fill=tone(24))
    d.line((1, 15, 15, 15, 15, 1), fill=tone(-28))
    for x, y, length, shift in [(2, 1, 6, 12), (11, 2, 3, 10), (6, 6, 4, 4),
                                (1, 12, 4, -5), (11, 14, 3, -13), (4, 10, 2, -4)]:
        d.line((x, y, x + length, y), fill=tone(shift))
    if name == "snow":
        d.rectangle((1, 1, 14, 14), fill="#275f6d")
        for i in range(2, 14):
            d.rectangle((7, i, 8, i), fill="#deeee2")
            d.rectangle((i, 7, i, 8), fill="#deeee2")
        for a in range(3, 6):
            for b in (a, a + 1):
                for x, y in [(a, b), (a, 15-b), (15-a, b), (15-a, 15-b)]:
                    d.point((x, y), fill="#9ad8d4")
    im.save(textures / f"refrigerator_{name}.png")


palette = {"ivory": (222, 219, 194), "body": (57, 107, 101), "iron": (126, 145, 147),
           "black": (44, 49, 55), "copper": (186, 98, 58), "snow": (146, 169, 171),
           "light": (88, 244, 202), "off": (70, 87, 87)}
for material, tone in palette.items():
    tile(material, tone)

elements = []


def part(name, material, start, end):
    assert all(0 <= lo < hi <= 16 for lo, hi in zip(start, end))
    faces = {k: {"texture": "#" + material} for k in "north south west east up down".split()}
    if material == "snow":
        faces["north"]["uv"] = [0, 0, 16, 16]
    elements.append(dict(name=name, to=end, faces=faces, **{"from": start}))


part("Base", "black", [1, 0, 2], [15, 1, 14])
part("Compressor", "body", [.5, 1, 1.5], [15.5, 4, 14.5])
part("Cabinet", "ivory", [.5, 4, 2], [15.5, 15, 14.5])
part("Countertop", "iron", [.25, 15, 1.25], [15.75, 16, 14.75])
part("Door gasket", "black", [.75, 4.1, 1.5], [15.25, 14.9, 2])
part("Door", "ivory", [1, 4.35, 1], [15, 14.65, 1.5])
part("Badge", "snow", [6, 9.5, .85], [10, 13.5, 1])
for y in [5, 12]:
    part("Hinge", "iron", [14.5, y, .75], [15.5, y + 1.5, 1.5])
for y in [7, 11.25]:
    part("Handle post", "black", [2, y, .5], [3.5, y + 1, 1])
part("Handle", "iron", [2.25, 6.75, 0], [3.25, 12.5, .5])
part("Grille", "black", [5, 1.25, 1], [14.5, 3.75, 1.5])
for y in [1.5, 2.25, 3]:
    part("Louvre", "iron", [5.25, y, .75], [14.25, y + .25, 1])
part("Lamp case", "black", [1.75, 1.5, 1], [3.75, 3.5, 1.5])
part("Cooling", "lamp", [2, 1.75, .875], [3.5, 3.25, 1])
part("Condenser", "black", [1.5, 5, 14.5], [14.5, 14, 15])
for i in range(6):
    y = 5.5 + 1.5 * i
    part("Coil", "copper", [2, y, 15], [14, y + .5, 15.5])
    if i < 5:
        x = 2 if i % 2 else 13.5
        part("Return", "copper", [x, y + .5, 15], [x + .5, y + 1.5, 15.5])
for x in [5.5, 10.5]:
    part("Insulator", "black", [x - 1, 2.5, 14.5], [x + 1, 4.5, 15.25])
    part("Terminal", "copper", [x - .5, 3, 15.25], [x + .5, 4, 16])

materials = {key: path + key for key in palette if key not in {"light", "off"}}
materials.update(particle=path + "ivory", lamp=path + "off")
write("models/block/refrigerator.json", {"parent": "minecraft:block/block", "textures": materials, "elements": elements})
write("models/block/refrigerator_lit.json", {"parent": model, "textures": {"lamp": path + "light"}})
write("models/item/refrigerator.json", {"parent": model})
write("blockstates/refrigerator.json", {"variants": {
    f"facing={facing},lit={lit}": {"model": model + suffix, "y": i * 90}
    for i, facing in enumerate(("north", "east", "south", "west"))
    for lit, suffix in (("false", ""), ("true", "_lit"))}})

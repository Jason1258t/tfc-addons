"""Generate the vanilla cuboid M13 housing and its original textures. Requires Pillow."""
from pathlib import Path
import json
from itertools import product

from PIL import Image, ImageDraw, ImageColor

ASSETS = Path(__file__).resolve().parents[1] / "src/main/resources/assets/destroy_extras"
OUT = ASSETS / "textures/block/machines"
MODEL = ASSETS / "models/block/metallurgical_processor.json"
PORTS = {"west": "feed", "north": "reagent", "east": "main", "south": "side",
         "up": "feed", "down": "feed"}
RINGS = {"feed": "#4183d2", "reagent": "#32b9a9", "main": "#f0ac34", "side": "#da6044"}
METALS = {"iron": "#3c484e", "black": "#23272b", "steel": "#66777d", "silver": "#adbdbf",
          "cream": "#dfd9c2", "jade": "#35635f", "copper": "#bb623b", "bronze": "#8f4b2d"}
INK = "#191d24"


def shade(base, value):
    return tuple(min(255, max(0, c + value)) for c in ImageColor.getrgb(base))


def textures():
    tiles = {}

    def tile(name, color):
        result = Image.new("RGB", (16, 16), color)
        tiles[name] = result
        return ImageDraw.Draw(result)

    for name, color in METALS.items():
        draw = tile(name, color)
        draw.line((0, 15, 0, 0, 15, 0), fill=shade(color, 24))
        draw.line((15, 1, 15, 15, 1, 15), fill=shade(color, -24))
        for x, y, d, length in [(2, 4, 8, 3), (6, 9, -6, 2), (10, 7, 7, 3), (3, 10, 6, 1),
                                (2, 13, -5, 2), (12, 8, 4, 1), (12, 12, 8, 2), (9, 6, -7, 3)]:
            draw.line((x, y, x + length, y), fill=shade(color, d))

    for channel, color in RINGS.items():
        draw = tile(channel, METALS["iron"])
        draw.rectangle((0, 0, 15, 15), outline=INK)
        # Recessed mouth with enamel arrows. Inputs converge, outputs diverge.
        draw.regular_polygon((7.5, 7.5, 7.6), 8, fill=shade(color, -28))
        draw.regular_polygon((7.5, 7.5, 6.7), 8, fill=color)
        draw.regular_polygon((7.5, 7.5, 5), 8, fill=INK)
        draw.line((6, 4, 9, 4), fill="#556168")
        draw.line((6, 11, 9, 11), fill="#101620")
        for x, y in product((1, 13), repeat=2):
            draw.rectangle((x, y, x+1, y+1), fill=METALS["steel"])
            draw.point((x, y), fill=METALS["silver"])
        for x in (2, 13):
            step = 1 if x == 2 else -1
            base, tip = (x, x + step*2) if channel in ("feed", "reagent") else (x+step*2, x)
            draw.line((base, 5, tip, 7, tip, 8, base, 10), fill="#fff5da")

    draw = tile("dial", METALS["iron"])
    draw.ellipse((0, 0, 15, 15), fill="#c88946", outline=INK)
    draw.ellipse((2, 2, 13, 13), fill="#f3e8c9", outline="#ffefb6")
    draw.arc((3, 3, 12, 12), 160, 322, fill=INK)
    draw.arc((3, 3, 12, 12), 288, 333, fill="#bc402c", width=2)
    for x, y in [(4, 7), (5, 5), (7, 4), (10, 5)]:
        draw.point((x, y), fill=INK)
    draw.line((8, 8, 6, 5), fill=INK, width=2)
    draw.rectangle((7, 7, 8, 8), fill=INK)
    draw.line((6, 10, 9, 10), fill="#86654a")

    draw = tile("vents", METALS["iron"])
    for y in (1, 6, 11):
        draw.rectangle((1, y, 14, y+2), fill=INK)
        draw.line((1, y+3, 14, y+3), fill=METALS["steel"])
    draw = tile("bands", METALS["black"])
    for x in range(-16, 18, 8):
        draw.polygon([(x, 15), (x+3, 15), (x+19, 0), (x+16, 0)], fill="#e1a441")
    draw = tile("lamps", METALS["iron"])
    for y, base in [(1, "#b24a3b"), (9, "#df9e32")]:
        draw.rectangle((1, y, 14, y+5), fill=INK)
        draw.rectangle((3, y+1, 12, y+4), fill=base)
        draw.line((4, y+1, 7, y+1), fill=shade(base, 81))
        draw.line((3, y+4, 12, y+4), fill=shade(base, -38))

    draw = tile("level", METALS["black"])
    draw.rectangle((1, 1, 14, 14), fill="#26353b")
    draw.rectangle((2, 6, 9, 13), fill="#579f90")
    draw.line((3, 2, 3, 13), fill="#d0dfd6", width=2)
    for y in range(2, 15, 2):
        draw.line((9 if y % 4 == 2 else 11, y, 13, y), fill="#f3dbb1")

    OUT.mkdir(parents=True, exist_ok=True)
    for name, image in tiles.items():
        image.save(OUT / f"m13_{name}.png")
    return {name: "destroy_extras:block/machines/m13_" + name for name in tiles}


def build():
    elements = []
    tiles = textures()
    tiles["particle"] = tiles["jade"]

    def cube(start, end, material, **overrides):
        assert all(0 <= a < b <= 16 for a, b in zip(start, end))
        faces = {}
        for face in PORTS:
            name = overrides.get(face, material)
            assert name in tiles
            faces[face] = {"uv": [0, 0, 16, 16], "texture": "#" + name}
        elements.append({"from": start, "to": end, "faces": faces})

    # Ports match DestroyExtras.registerCapabilities. EE contacts retain their original
    # positions inside the housing. No orientation property or clickable post is added.
    cube([.48, .55, .48], [15.52, 1.68, 15.52], "iron", up="steel")
    cube([1.5, 1.68, 1.5], [14.5, 11.63, 14.5], "jade")
    cube([1.35, 2, 1.35], [14.65, 2.45, 14.65], "steel")
    cube([1.18, 11.47, 1.18], [14.82, 11.97, 14.82], "bronze", up="copper")
    cube([1.37, 11.97, 1.37], [14.63, 14.39, 14.63], "cream")
    cube([1, 14.39, 1], [15, 14.96, 15], "iron", up="silver")
    cube([2.28, 14.96, 2.28], [13.72, 15.33, 13.72], "steel", up="jade")

    # Corner tie rods, vibration pads and clamp blocks.
    for x, z in product((1.65, 14.35), repeat=2):
        for y, top, half, material in [(.03, 1.01, 1.47, "black"), (1.63, 3.38, 1.19, "steel"),
                                      (3.38, 11.81, .78, "copper"), (11.79, 14.48, 1.03, "steel"),
                                      (14.94, 15.55, .57, "iron")]:
            cube([round(x-half, 3), y, round(z-half, 3)], [round(x+half, 3), top, round(z+half, 3)], material)

    # Build identical brackets in the local coordinates of each wall.
    def wall(face, u0, v0, d0, u1, v1, d1, material, paint=None):
        def xyz(u, v, d):
            return {"north": [16-u, v, d], "east": [16-d, v, 16-u],
                    "south": [u, v, 16-d], "west": [d, v, u]}[face]
        ranges = [sorted((round(a, 3), round(b, 3))) for a, b in zip(xyz(u0,v0,d0), xyz(u1,v1,d1))]
        lo, hi = zip(*ranges)
        cube(list(lo), list(hi), material, **({face: paint} if paint else {}))

    for face in ("north", "east", "south", "west"):
        wall(face, 4.65, 4.65, .71, 11.35, 11.35, 1.58, "iron")
        wall(face, 5.12, 5.12, .04, 10.88, 10.88, .71, "steel", PORTS[face])
        wall(face, 4.17, 2.72, .98, 11.83, 4.24, 1.53, "steel", "vents")
        if face in ("north", "south"):
            wall(face, 3.12, 10.97, .35, 6.98, 14.83, 1.45, "iron", "dial")
            wall(face, 10.67, 11.88, .74, 12.75, 14.45, 1.44, "black", "lamps")
            wall(face, 11.77, 5.26, 1.01, 13.39, 10.58, 1.55, "bronze", "level")
        else:
            wall(face, 4.75, 12.53, 1.15, 11.25, 13.82, 1.43, "black", "bands")

    # Top and bottom both connect to the raw solution tank.
    cube([5.15, 15.33, 5.15], [10.85, 15.96, 10.85], "iron", up="feed")
    cube([5.15, .04, 5.15], [10.85, .55, 10.85], "iron", down="feed")
    for x in (3.25, 11.39):
        cube([x, 15.31, 4], [x+1.36, 15.74, 12], "steel", up="vents")

    for direction, channel in PORTS.items():
        matches = [e for e in elements if e["faces"][direction]["texture"] == "#" + channel]
        assert len(matches) == 1
        e = matches[0]
        center = [(x+y)/2 for x, y in zip(e["from"], e["to"])]
        assert center.count(8) == 2 and round(max(abs(c-8) for c in center), 2) > 7.5
    assert {v["texture"][1:] for e in elements for v in e["faces"].values()} == set(tiles)-{"particle"}
    model = {"parent": "minecraft:block/block", "textures": tiles, "elements": elements}
    MODEL.write_text(json.dumps(model, indent=2, ensure_ascii=False)+"\n", encoding="utf-8")
    print(f"{len(elements)} cuboids, {len(tiles)-1} textures, six verified port centres")


if __name__ == "__main__":
    build()

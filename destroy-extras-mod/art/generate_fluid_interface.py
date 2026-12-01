#!/usr/bin/env python3
"""Собирает текстуры и блочную модель лабораторного жидкостного интерфейса."""
import json
from pathlib import Path

from PIL import Image, ImageColor

ROOT = Path(__file__).parents[1]
ART = ROOT / "art"
RESOURCES = ROOT / "src/main/resources"
NS = "destroy_extras"
TEXTURES = RESOURCES / f"assets/{NS}/textures/block/machines"
MODELS = RESOURCES / f"assets/{NS}/models/block"
BLOCKSTATES = RESOURCES / f"assets/{NS}/blockstates"

for folder in (TEXTURES, MODELS, BLOCKSTATES):
    folder.mkdir(parents=True, exist_ok=True)

source = Image.open(ART / "fluid-interface-front-source.png").convert("RGB")
source.resize((32, 32), Image.Resampling.LANCZOS).quantize(colors=24).convert("RGBA").save(
    TEXTURES / "fluid_interface_front.png"
)


def texture(name, base, accents):
    image = Image.new("RGBA", (16, 16), base)
    pixels = image.load()
    for x, y, color in accents:
        pixels[x, y] = ImageColor.getcolor(color, "RGBA")
    image.save(TEXTURES / f"{name}.png")


texture(
    "fluid_interface_tube",
    "#172d31",
    [(x, y, "#32636a") for x, y in ((1, 0), (1, 1), (1, 4), (1, 5), (1, 9), (1, 10), (14, 2), (14, 3), (14, 7), (14, 8))]
    + [(x, y, "#4c8990") for x, y in ((2, 1), (2, 2), (2, 5), (2, 6), (2, 10))]
    + [(x, y, "#0c1c20") for x, y in ((0, 15), (15, 15), (15, 0))],
)
texture(
    "fluid_interface_input",
    "#24777c",
    [(x, y, "#55b7b3") for x, y in ((1, 1), (2, 1), (1, 2), (12, 4), (13, 4), (12, 5), (4, 11), (5, 11), (4, 12))]
    + [(x, y, "#174c54") for x, y in ((14, 14), (13, 14), (14, 13), (0, 15), (15, 0))],
)
texture(
    "fluid_interface_output",
    "#9b4f28",
    [(x, y, "#dc8b45") for x, y in ((1, 1), (2, 1), (1, 2), (12, 4), (13, 4), (12, 5), (4, 11), (5, 11), (4, 12))]
    + [(x, y, "#63321f") for x, y in ((14, 14), (13, 14), (14, 13), (0, 15), (15, 0))],
)
texture(
    "fluid_interface_terminal",
    "#b96d37",
    [(x, y, "#e2a261") for x, y in ((1, 1), (2, 1), (1, 2), (10, 3), (11, 3), (10, 4))]
    + [(x, y, "#744025") for x, y in ((14, 14), (13, 14), (14, 13), (0, 15), (15, 0))],
)
texture("fluid_interface_insulator", "#261d20", [(1, 1, "#593238"), (2, 1, "#593238"), (14, 14, "#120f12")])

CASE = f"{NS}:block/machines/processor_case"
FRONT = f"{NS}:block/machines/fluid_interface_front"
TUBE = f"{NS}:block/machines/fluid_interface_tube"
INPUT = f"{NS}:block/machines/fluid_interface_input"
OUTPUT = f"{NS}:block/machines/fluid_interface_output"
TERMINAL = f"{NS}:block/machines/fluid_interface_terminal"
INSULATOR = f"{NS}:block/machines/fluid_interface_insulator"


def faces(texture):
    return {side: {"texture": texture} for side in ("north", "east", "south", "west", "up", "down")}


def element(start, end, texture, name):
    return {"name": name, "from": start, "to": end, "faces": faces(texture)}


elements = [
    element([0, 0, 0], [16, 1, 16], CASE, "Плоское основание"),
    {
        "name": "Корпус лабораторного компьютера",
        "from": [1, 1, 1],
        "to": [15, 11, 15],
        "faces": {
            "north": {"texture": FRONT},
            "east": {"texture": CASE},
            "south": {"texture": CASE},
            "west": {"texture": CASE},
            "up": {"texture": CASE},
            "down": {"texture": CASE},
        },
    },
]

for x, fluid, label in ((2, INPUT, "Входная труба"), (10, OUTPUT, "Выходная труба")):
    elements.extend(
        [
            element([x, 11, 7], [x + 4, 12, 11], TERMINAL, f"{label}: нижняя муфта"),
            element([x + 0.5, 12, 7.5], [x + 3.5, 15.5, 10.5], TUBE, f"{label}: защитный кожух"),
            element([x + 1, 12, 7], [x + 3, 15, 8], fluid, f"{label}: цветная метка"),
            element([x + 1, 12, 10], [x + 3, 15, 11], fluid, f"{label}: задняя метка"),
            element([x + 0.5, 15.5, 7.5], [x + 3.5, 16, 10.5], TERMINAL, f"{label}: верхняя крышка"),
        ]
    )

for y, label in ((4, "Минус"), (8, "Плюс")):
    elements.extend(
        [
            element([15, y, 5.5], [15.5, y + 2.5, 9], INSULATOR, f"Клемма {label}: изолятор"),
            element([15.5, y + 0.5, 6.25], [16.5, y + 2, 8.25], TERMINAL, f"Клемма {label}: медный контакт"),
            element([16.5, y + 0.75, 6.5], [16.75, y + 1.75, 8], TERMINAL, f"Клемма {label}: торец"),
        ]
    )

model = {
    "parent": "minecraft:block/block",
    "textures": {
        "case": CASE,
        "front": FRONT,
        "tube": TUBE,
        "input": INPUT,
        "output": OUTPUT,
        "terminal": TERMINAL,
        "insulator": INSULATOR,
        "particle": CASE,
    },
    "elements": elements,
}
(MODELS / "fluid_interface.json").write_text(json.dumps(model, ensure_ascii=False, indent=2) + "\n")
variants = {}
for facing, rotation in (("north", 0), ("east", 90), ("south", 180), ("west", 270)):
    variants[f"facing={facing}"] = {"model": f"{NS}:block/fluid_interface", **({"y": rotation} if rotation else {})}
(BLOCKSTATES / "fluid_interface.json").write_text(json.dumps({"variants": variants}, indent=2) + "\n")

item_model = RESOURCES / f"assets/{NS}/models/item/fluid_interface.json"
item_model.parent.mkdir(parents=True, exist_ok=True)
item_model.write_text(json.dumps({"parent": f"{NS}:block/fluid_interface"}, indent=2) + "\n")

loot = RESOURCES / f"data/{NS}/loot_table/blocks/fluid_interface.json"
loot.parent.mkdir(parents=True, exist_ok=True)
loot.write_text(
    json.dumps(
        {
            "type": "minecraft:block",
            "pools": [
                {
                    "rolls": 1,
                    "entries": [{"type": "minecraft:item", "name": f"{NS}:fluid_interface"}],
                    "conditions": [{"condition": "minecraft:survives_explosion"}],
                }
            ],
        },
        indent=2,
    )
    + "\n"
)
for locale, name in (("ru_ru", "Лабораторный жидкостный интерфейс"), ("en_us", "Laboratory fluid interface")):
    lang = RESOURCES / f"assets/{NS}/lang/{locale}.json"
    values = json.loads(lang.read_text())
    values[f"block.{NS}.fluid_interface"] = name
    lang.write_text(json.dumps(values, ensure_ascii=False, indent=2) + "\n")
print("Модель и шесть текстур жидкостного интерфейса собраны")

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
    "fluid_interface_glass",
    "#8fb9bd18",
    [(x, y, "#263b42c0") for x, y in ((0, 0), (15, 0), (0, 15), (15, 15))]
    + [(0, y, "#3e606888") for y in range(1, 15)]
    + [(15, y, "#16272d88") for y in range(1, 15)]
    + [(1, y, "#c1e1df80") for y in (1, 2, 3, 6, 7, 8)]
    + [(x, 0, "#51747a80") for x in range(1, 15)],
)
texture(
    "fluid_interface_hatch",
    "#25282a",
    [(x, y, "#8d4d31") for x in range(1, 15) for y in (1, 14)]
    + [(x, y, "#8d4d31") for x in (1, 14) for y in range(2, 14)]
    + [(x, y, "#c07545") for x in range(3, 13) for y in (3, 12)]
    + [(x, y, "#c07545") for x in (3, 12) for y in range(4, 12)]
    + [(x, y, "#0c1114") for x in range(4, 12) for y in range(4, 12)]
    + [(x, y, "#513120") for x, y in ((1, 1), (14, 1), (1, 14), (14, 14))]
    + [(x, y, "#172126") for x, y in ((4, 4), (11, 4), (4, 11), (11, 11))],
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
GLASS = f"{NS}:block/machines/fluid_interface_glass"
HATCH = f"{NS}:block/machines/fluid_interface_hatch"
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
    # Плоская крышка 6⅔×6⅔: труба Create закроет её при подключении.
    element([0.875, 4.6667, 4.6667], [1, 11.3333, 11.3333], HATCH, "Левый уменьшенный лючок под трубу"),
    element([15, 4.6667, 4.6667], [15.125, 11.3333, 11.3333], HATCH, "Правый уменьшенный лючок под трубу"),
]

for x, fluid, fluid_id, label in ((2, INPUT, "input", "Вход"), (10, OUTPUT, "output", "Выход")):
    elements.extend(
        [
            element([x, 11, 7], [x + 4, 12, 11], TERMINAL, f"{label}: нижняя муфта колбы"),
            element([x + 0.5, 12, 7.5], [x + 3.5, 15.5, 10.5], GLASS, f"{label}: стеклянная колба"),
            # Демонстрационный уровень предмета; в мире BER рисует настоящий объём от Y=12 до Y=15.
            element([x + 1, 12, 8], [x + 3, 14.25, 10], fluid, f"{fluid_id}_fluid_level"),
            element([x + 0.5, 15.5, 7.5], [x + 3.5, 16, 10.5], TERMINAL, f"{label}: верхняя крышка колбы"),
        ]
    )

for x, label in ((4.5, "Минус"), (9, "Плюс")):
    elements.extend(
        [
            element([x, 4, 15], [x + 2.5, 6.5, 15.5], INSULATOR, f"Задняя клемма {label}: изолятор"),
            element([x + 0.5, 4.5, 15.5], [x + 2, 6, 16.5], TERMINAL, f"Задняя клемма {label}: медный контакт"),
            element([x + 0.75, 4.75, 16.5], [x + 1.75, 5.75, 16.75], TERMINAL, f"Задняя клемма {label}: торец"),
        ]
    )

model = {
    "parent": "minecraft:block/block",
    "render_type": "minecraft:translucent",
    "textures": {
        "case": CASE,
        "front": FRONT,
        "glass": GLASS,
        "hatch": HATCH,
        "input": INPUT,
        "output": OUTPUT,
        "terminal": TERMINAL,
        "insulator": INSULATOR,
        "particle": CASE,
    },
    "elements": elements,
}
# Minecraft разрешает текстуру грани через ключ словаря; прямой путь здесь становится missing texture.
texture_keys = {value: f"#{key}" for key, value in model["textures"].items() if key != "particle"}
for part in elements:
    for face in part["faces"].values():
        face["texture"] = texture_keys[face["texture"]]
(MODELS / "fluid_interface_display.json").write_text(json.dumps(model, ensure_ascii=False, indent=2) + "\n")
model["elements"] = [e for e in elements if e.get("name") not in ("input_fluid_level", "output_fluid_level")]
(MODELS / "fluid_interface.json").write_text(json.dumps(model, ensure_ascii=False, indent=2) + "\n")
variants = {}
for facing, rotation in (("north", 0), ("east", 90), ("south", 180), ("west", 270)):
    variants[f"facing={facing}"] = {"model": f"{NS}:block/fluid_interface", **({"y": rotation} if rotation else {})}
(BLOCKSTATES / "fluid_interface.json").write_text(json.dumps({"variants": variants}, indent=2) + "\n")

item_model = RESOURCES / f"assets/{NS}/models/item/fluid_interface.json"
item_model.parent.mkdir(parents=True, exist_ok=True)
item_model.write_text(json.dumps({"parent": f"{NS}:block/fluid_interface_display"}, indent=2) + "\n")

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
                    "functions": [{"function": "minecraft:copy_components", "source": "block_entity", "include": ["minecraft:block_entity_data"]}],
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

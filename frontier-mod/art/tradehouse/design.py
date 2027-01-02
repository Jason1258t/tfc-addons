"""Frontier B · authoring coordinates X right, Y up, Z inland from market."""

import json
from itertools import product
from pathlib import Path

ROOT = Path(__file__).resolve().parent
SIZES = [(7, 6, 7), (15, 7, 15), (25, 11, 21)]  # XYZ
STAGES = ["I", "II", "III"]
FACES = ("north", "east", "south", "west")
CORE = (2, 1, 1)
OAK = "tfc:wood/planks/oak"
CHEST = "tfc:wood/chest/oak"
DOOR = "tfc:wood/door/oak"
BOOK = "frontier:factoria_core"
SHELF = "tfc:wood/bookshelf/oak"
LADDER = "minecraft:ladder"
P = {}


def block(key, name, **properties):
    assert key not in P and len(key) == 1
    P[key] = {"id": name, "state": {k: str(v).lower() for k, v in properties.items()}}


for key, name in [
    ("o", OAK),
    ("s", "tfc:wood/planks/chestnut"),
    ("b", "tfc:wood/planks/pine"),
    ("c", "tfc:rock/cobble/dacite"),
    ("g", "tfc:rock/bricks/dacite"),
    ("r", "minecraft:bricks"),
    ("w", "minecraft:white_wool"),
    ("t", "minecraft:cyan_wool"),
    ("v", "minecraft:glass"),
]:
    block(key, name)
for axis in "xyz":
    block(axis, "tfc:wood/log/oak", axis=axis, branch_direction="none")
for a, d in zip("><^VAH", ["east", "west", "north", "south", "east", "west"]):
    stairs = (
        OAK + "_stairs"
        if a in "><"
        else ("tfc:wood/planks/chestnut_stairs" if a in "^V" else "minecraft:brick_stairs")
    )
    block(a, stairs, facing=d, shape="straight", half="bottom", waterlogged=False)
block("u", OAK + "_slab", type="bottom", waterlogged=False)
block("L", LADDER, facing="south", waterlogged=False)
block("K", BOOK, facing="south", formed=False)
for a, half in [("D", "lower"), ("d", "upper")]:
    block(a, DOOR, facing="north", half=half, open=False, powered=False, hinge="left")
for a, face in [("C", "south"), ("N", "north"), ("W", "west")]:
    block(a, CHEST, facing=face, type="single", waterlogged=False)
block("F", SHELF, facing="east", **{f"slot_{i}_occupied": False for i in range(6)})


def rotate(pos, turn):
    """Local XYZ to Minecraft offset from the same corner. Clockwise quarter turns."""
    x, y, z = pos
    z = -z
    for _ in range(turn):
        x, z = -z, x
    return x, y, z


def state(entry, turn=0):
    attrs = entry["state"].copy()
    if "facing" in attrs:
        attrs["facing"] = FACES[(FACES.index(attrs["facing"]) + turn) % 4]
    if turn % 2 and attrs.get("axis") in ("x", "z"):
        attrs["axis"] = "x" if attrs["axis"] == "z" else "z"
    suffix = ",".join(f"{k}={v}" for k, v in sorted(attrs.items()))
    return entry["id"] + ("[" + suffix + "]" if suffix else "")


class Plan:
    def __init__(self):
        self.cells, self.points, self.roofs, self.doors = {}, {}, [], {}

    def put(self, x, y, z, key):
        p = x, y, z
        if p in self.cells:
            raise ValueError(f"collision {p}: {key} / {self.cells[p]}")
        self.cells[p] = key

    def door(self, name, x, z):
        self.doors[name] = (x, 1, z)
        self.put(x, 1, z, "D")
        self.put(x, 2, z, "d")

    def point(self, name, stand, target, key, label):
        dx, dz = stand[0] - target[0], stand[2] - target[2]
        side = {(1, 0): "east", (-1, 0): "west", (0, 1): "north", (0, -1): "south"}[dx, dz]
        self.points[name] = {"feet": stand, "target": target, "side": side, "key": key, "label": label}

    def roof(self, name, x0, z0, width, depth, profile, along_x=True):
        self.roofs.append(
            {
                "name": name,
                "origin": [x0, z0],
                "size": [width, depth],
                "axis": "x" if along_x else "z",
                "profile": profile,
            }
        )
        for i, j in product(range(width), range(depth)):
            y, key = profile[i if along_x else j]
            self.put(x0 + i, y, z0 + j, key)

    def shop(self):
        for x, z in product(range(7), repeat=2):
            self.put(x, 0, z, "o" if 0 < x < 6 and 1 < z < 5 else "c")
        for z in range(1, 6):
            for x in range(7):
                if z in (1, 5):
                    self.put(x, 3, z, "x")
                elif x in (0, 6):
                    self.put(x, 3, z, "z")
                if x in (0, 4, 6) and z in (1, 5):
                    for y in (1, 2):
                        self.put(x, y, z, "y")
                elif x in (0, 6):
                    self.put(x, 1, z, "o")
                    self.put(x, 2, z, "." if z == 3 else "o")
                elif x == 5 and z in (1, 5):
                    self.door("staff" if z == 1 else "yard", x, z)
                elif z == 5:
                    self.put(x, 1, z, "o")
                    self.put(x, 2, z, "." if x == 2 else "o")
                elif z == 1:
                    self.put(x, 1, z, "oKN"[x - 1])
        self.put(1, 1, 4, "C")
        for x, cloth in enumerate("twtwt"):
            self.put(x, 3, 0, cloth)
        for z in range(1, 6):
            for x in (2, 4):
                self.put(x, 4, z, "z")
            if z in (1, 5):
                self.put(3, 4, z, "y")
        self.roof(
            "shop", 0, 0, 7, 7, [(4, ">"), (4, "o"), (5, ">"), (5, "o"), (5, "<"), (4, "o"), (4, "<")]
        )
        self.point("customer", (2, 1, 0), CORE, "K", "Окно · книга")
        self.point("clerk", (2, 1, 2), CORE, "K", "Представитель")
        self.point("cash", (3, 1, 2), (3, 1, 1), "N", "Касса · сундук, выплаты в проекте")
        self.point("stock", (1, 1, 3), (1, 1, 4), "C", "Запас лавки")
        for x in (1, 3):
            self.put(x, 1, 0, ".")  # full window frontage
        self.put(4, 1, 4, "+")

    def yard(self):
        for x, z in product(range(15), repeat=2):
            if x >= 7 or z >= 7:
                self.put(x, 0, z, "g" if x in (7, 12) or z in (8, 14) else "c")
        for x in range(15):
            for y in range(1, 4):
                self.put(
                    x, y, 14, "y" if x % 4 == 0 or x == 14 else "v" if y == 2 and x % 4 == 2 else "s"
                )
            for z in (10, 13):
                self.put(x, 4, z, "x")
            if x % 4 == 0:
                for y in (1, 2, 3):
                    self.put(x, y, 10, "g" if y == 1 else "y")
            for z in (11, 12):
                self.put(x, 5, z, "b" if x in (0, 14) else "s")
        for x in (1, 3, 5, 7, 9, 11):
            self.put(x, 1, 13, "C")
            self.point("bin" + str(x), (x, 1, 12), (x, 1, 13), "C", f"Склад · секция {x}")
        for x, key, name, title in [
            (2, "o", "orders", "Заказы · место под доску"),
            (6, "C", "intake", "Приёмка"),
            (10, "C", "shipping", "Отгрузка"),
        ]:
            self.put(x, 1, 10, key)
            self.point(name, (x, 1, 9), (x, 1, 10), key, title)
            self.point(name + "_back", (x, 1, 11), (x, 1, 10), key, title + " · склад")
        self.put(2, 2, 10, "?")
        self.point("transfer", (12, 1, 13), (11, 1, 13), "C", "Контакт со складом")
        for x, flag in [(1, "w"), (5, "t"), (9, "w")]:
            self.put(x, 3, 10, flag)
            self.put(x + 1, 3, 10, flag)
        self.roof(
            "gallery", 0, 9, 15, 6, [(4, "^"), (5, "^"), (6, "^"), (6, "V"), (5, "V"), (4, "V")], False
        )
        for x in (0, 4, 8):
            self.put(x, 1, 13, "+")

    def office(self):
        for x, z in product(range(7, 13), range(1, 7)):
            if (x, z) != (11, 5):
                self.put(x, 4, z, "x" if z in (1, 6) else "z" if x in (7, 12) else "o")
            if x not in (7, 12) and z not in (1, 6):
                continue
            post = x in (7, 12) and z in (1, 6)
            for y in (1, 2, 3, 5, 6, 7):
                if x == 8 and z in (1, 6) and y < 3:
                    if y == 1:
                        self.door("office" if z == 1 else "office_back", x, z)
                    continue
                window = (x in (8, 11) and z in (1, 6)) or (z in (3, 4) and x in (7, 12))
                if y == 7:
                    key = "x" if z in (1, 6) else "z"
                elif post or (x == 9 and z in (1, 6)):
                    key = "y"
                elif y == 1:
                    key = "g"
                elif y in (2, 3, 5, 6) and window and (x, z) != (11, 6):
                    key = "v"
                else:
                    key = "b"
                self.put(x, y, z, key)
        for y in range(1, 6):
            self.put(11, y, 5, "L")
        for z in (1, 6):
            for x in range(8, 12):
                self.put(x, 8, z, "b" if x in (8, 11) else "y")
            for x in (9, 10):
                self.put(x, 9, z, "v")
        for z in range(2, 6):
            for x in (8, 11):
                self.put(x, 8, z, "z")
            for x in (9, 10):
                self.put(x, 9, z, "o")
        self.roof("office", 7, 0, 6, 7, [(8, "A"), (9, "A"), (10, "A"), (10, "H"), (9, "H"), (8, "H")])
        self.put(10, 1, 2, "C")
        self.point("files", (9, 1, 2), (10, 1, 2), "C", "Приём документов")
        for z in (3, 4):
            for y in (1, 2):
                self.put(8, y, z, "F")
            self.point("archive" + str(z), (9, 1, z), (8, 1, z), "F", "Архив · пустая полка")
        self.put(10, 5, 2, "o")
        self.put(10, 6, 2, "?")
        self.point("desk", (10, 5, 3), (10, 5, 2), "o", "Кабинет · место под пульт")
        self.put(11, 5, 2, "+")

    def terminal(self):
        for x in range(15, 25):
            for z in range(21):
                self.put(x, 0, z, "g" if x in (17, 24) or z in (8, 14, 20) else "c")
        # Recessed gate, open truck lane, two longitudinal steps up to the east dock.
        for z in range(9):
            self.put(21, 1, z, "g" if z in (2, 8) else "u")
            for x in (22, 23):
                self.put(x, 1, z, "o")
            for x in range(17, 25):
                if z < 2:
                    continue
                if x in (17, 24) or z in (2, 8):
                    pier = x in (17, 24) and z in (2, 5, 8) or x == 21 and z in (2, 8)
                    for y in range(1, 8):
                        if y < 5 and (18 <= x <= 20 or x == 17 and z in (3, 4, 5)):
                            continue
                        if x in (21, 22, 23) and y == 1 or x in (22, 23) and z == 2 and y < 4:
                            continue
                        if y == 5 and z in (2, 8) and x in (18, 19, 20):
                            key = "x"
                        elif y == 4:
                            key = "x" if z in (2, 8) else "z"
                        elif y == 1 or pier and y == 5:
                            key = "g"
                        elif not pier and (y in (6, 7) or y in (2, 3) and x == 24):
                            key = "v"
                        else:
                            key = "r"
                        self.put(x, y, z, key)
                    if pier:
                        self.put(x, 9, z, "r")
        for z in (1, 5, 7):
            self.put(23, 2, z, "W")
            self.point("dock" + str(z), (22, 2, z), (23, 2, z), "W", "Платформа · груз")
        for x in range(17, 25):
            self.put(x, 5, 1, "z" if x in (17, 21, 24) else "u")
        self.roof("terminal", 17, 2, 8, 7, [(8, "r")] * 8)
        for x in (17, 20, 24):
            self.put(x, 1, 19, "+")

    def save(self, i):
        width, height, depth = SIZES[i]
        for (x, y, z), key in self.cells.items():
            assert 0 <= x < width and 0 <= y < height and 0 <= z < depth
            assert key in P or key in ".+?"

        def symbol(x, y, z):
            if x < 15 and z >= 15:
                return "_"
            if i == 1 and 7 <= x <= 12 and z <= 6 and y > 0:
                assert (x, y, z) not in self.cells
                return "~"
            return self.cells.get((x, y, z), ".")

        layers = [
            ["".join(symbol(x, y, z) for x in range(width)) for z in range(depth)] for y in range(height)
        ]
        data = {
            "stage": STAGES[i],
            "sizeXYZ": SIZES[i],
            "index": "layers[y][z][x]",
            "layers": layers,
            "doors": self.doors,
            "fixtures": [
                {"xyz": list(p), "label": title}
                for p, title in [
                    ((2, 2, 10), "Место под доску заказов"),
                    ((10, 6, 2), "Место под пульт управляющего"),
                ]
                if self.cells.get(p) == "?"
            ],
            "work": self.points,
            "reserveXYZ": {"office": [[7, 1, 0], [12, 10, 6]], "drive": [[13, 1, 0], [16, 10, 8]]}
            if i == 1
            else {},
            "roofs": self.roofs,
            "drive": None if not i else {"x": [13, 12 + 2 * i], "z": [0, 8], "clearFromY": 1},
        }
        write(STAGES[i] + ".json", data)


def write(name, data):
    (ROOT / name).write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf8")


if __name__ == "__main__":
    write(
        "palette.json",
        {
            "project": "frontier/tradehouse",
            "revision": 1,
            "anchorXYZ": [0, 0, 0],
            "coreXYZ": CORE,
            "front": "south",
            "worldAxes": ["+X", "+Y", "-Z"],
            "clockwiseDegrees": [0, 90, 180, 270],
            "symbols": {
                ".": "air",
                "+": "decoration",
                "?": "future_fixture_air",
                "~": "reserved_air",
                "_": "outside",
            },
            "blocks": P,
        },
    )
    plan = Plan()
    for i, build in enumerate((plan.shop, plan.yard, plan.office)):
        build()
        if i == 2:
            plan.terminal()
        plan.save(i)
    # Keep file:// viewing possible without a local web server.
    package = [json.loads((ROOT / (name + ".json")).read_text(encoding="utf8")) for name in STAGES]
    gallery = {"plans": package, "blocks": {k: state(v) for k, v in P.items()}}
    (ROOT / "layers.js").write_text(
        "// Generated by design.py\nconst atlas = "
        + json.dumps(gallery, ensure_ascii=False, separators=(",", ":"))
        + ";\n",
        encoding="utf8",
    )

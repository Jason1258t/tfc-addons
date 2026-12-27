"""Generate only gas equipment and pipe graphics into assets/destroy_extras."""
import argparse
import json
import re
import sys
from itertools import combinations
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "art-common"))
from art_common import kit
from art_common.assets import Output
from gas_equipment import equipment

NS = "destroy_extras"
BASE = NS + ":block/"
ROTATIONS = {
    "north": {}, "east": {"y": 90}, "south": {"y": 180}, "west": {"y": 270},
    "up": {"x": 270}, "down": {"x": 90},
}
AXES = (("north", "south"), ("east", "west"), ("up", "down"))
PIPES = {
    "gas_pipe": ("universal", "copper_block"),
    "hydrogen_pipe": ("hydrogen", "light_blue_concrete"),
    "chlorine_pipe": ("chlorine", "yellow_concrete"),
}


class GasOutput(Output):
    def dump(self, data, filename, *, compact_faces=True):
        path = self.root / filename
        path.parent.mkdir(parents=True, exist_ok=True)
        text = json.dumps(data, indent=2)
        # Older arm and hub files keep just the coordinate arrays on one line.
        text = re.sub(r"\[[-.,0-9\s]+\]", lambda m: json.dumps(json.loads(m[0])), text)
        if compact_faces:
            text = re.sub(r'\{\s+"texture": [^{}]+\}', lambda m: json.dumps(json.loads(m[0])), text)
        path.write_text(text + "\n", encoding="utf-8")


def station(out):
    def gauge(w, h, rng):
        palette = {key: kit.hexc(color) for key, color in zip("dir", ("292922", "e2d5a5", "c44b32"))}
        return [[palette[c] for c in row] for row in ("ddddddd", "diidird", "diiirid", "diiriid", "ddddddd")]

    def metal(key, *colors):
        return kit.painted(key, list(map(kit.hexc, colors)))

    case = metal("case", "222328", "454b50", "555f64")
    copper = metal("copper", "623529", "b96040", "da8961")
    black = kit.solid("black", kit.hexc("181d22"))
    m = kit.Model(64)
    # Front bezel and grille sit in the first pixel of depth. No coplanar overlays.
    m.box((0, 0, 1), (16, 15, 15), case, north=black, up=None, south=None)
    for x in (0, 13):
        for lo, hi, material in ((0, 11, case), (11, 13, copper), (13, 15, case)):
            m.box((x, lo, 0), (x + 3, hi, 1), material, south=None)
    m.box((3, 0, 0), (13, 3, 1), kit.ribs("grille", (kit.HI, kit.DARK, kit.SOOT[0])), south=None)
    m.box((4.5, 10, 0), (11.5, 15, 1), case, north=kit.Mat("gauge", gauge), south=None)
    for x, y, w, h in ((4, 4, 2, 6), (10, 4, 2, 6), (6, 4, 4, 1), (6, 9, 4, 1)):
        m.box((x, y, 0), (x + w, y + h, 1), copper, south=None)
    # Fluid capability faces backwards. Centre the socket on the 3 px pipe.
    for x, y, w, h in ((0, 0, 16, 5), (0, 11, 16, 4), (0, 5, 5, 6), (11, 5, 5, 6)):
        m.box((x, y, 15), (x + w, y + h, 16), case, north=None)
    m.box((5, 5, 15), (11, 11, 16), copper, north=None, south=None)
    for x, y, w, h in ((5, 5, 1.5, 6), (9.5, 5, 1.5, 6), (6.5, 5, 3, 1.5), (6.5, 9.5, 3, 1.5)):
        m.box((x, y, 15), (x + w, y + h, 16), None, south=copper)
    m.box((6.5, 6.5, 15), (9.5, 9.5, 16), None, south=black)

    # GasFillingStationBlock.NODES is independent of FACING. Rotate the body only.
    split = len(m.els)
    m.box((0, 15, 0), (16, 15.5, 16), case, up=kit.steel())
    for z in (0, 15):
        m.box((0, 15.5, z), (16, 16, z + 1), case, down=None)
    for x in (0, 15):
        m.box((x, 15.5, 1), (x + 1, 16, 15), case, down=None)
    for x in (4, 12):
        m.box((x - 2, 15.5, 6), (x + 2, 16, 10), copper, down=None)
    name = "gas_filling_station"
    m.save(out.texture(name))
    model = {"parent": "minecraft:block/block", "textures": {"0": BASE + name, "particle": BASE + name}}
    for suffix, elements in (("", m.els), ("_body", m.els[:split]), ("_lid", m.els[split:])):
        out.dump({**model, "elements": elements}, f"models/block/{name}{suffix}.json")
    parts = [{"apply": {"model": BASE + name + "_lid"}}]
    for facing in ("north", "east", "south", "west"):
        parts.append({"when": {"facing": facing}, "apply": {"model": BASE + name + "_body", **ROTATIONS[facing]}})
    out.dump({"multipart": parts}, f"blockstates/{name}.json")


def pipes(out):
    def element(z1, z2, material, sides):
        return {"from": [6.5, 6.5, z1], "to": [9.5, 9.5, z2],
                "faces": {side: {"texture": material} for side in sides}}

    def run(start, end):
        outer = ("east", "west", "up", "down")
        return [element(start, 7, "#metal", (*outer, "north")),
                element(7, 9, "#stripe", outer),
                element(9, end, "#metal", (*outer, "south"))]

    def mask(sides):
        return {s: "true" if s in sides else "false" for s in ROTATIONS}

    # Keep the fitting if isolated, if any leg lacks its opposite, or if multiple
    # complete axes meet. Exactly three of the 64 masks are straight.
    fitting = [mask(())]
    for a, b in AXES:
        fitting.extend(({a: "true", b: "false"}, {b: "true", a: "false"}))
    for (a, _), (b, _) in combinations(AXES, 2):
        fitting.append({a: "true", b: "true"})

    for block, (gas, stripe) in PIPES.items():
        name = f"gas_pipe/{gas}"
        textures = {"particle": "tfc:block/metal/block/steel", "metal": "tfc:block/metal/block/steel",
                    "stripe": "minecraft:block/" + stripe}
        model = {"parent": "minecraft:block/block", "textures": textures}
        # Existing arms end at 5.5 and 10.5. The stripe is flush on straight sections.
        out.dump({**model, "elements": run(5.5, 10.5)}, f"models/block/{name}_straight.json")
        out.dump({**model, "elements": run(0, 16)}, f"models/block/{name}_item.json")
        parts = [{"when": {"OR": fitting}, "apply": {"model": BASE + name + "_center"}}]
        for axis in AXES:
            parts.append({"when": mask(axis), "apply": {"model": BASE + name + "_straight", **ROTATIONS[axis[0]]}})
        for side, rotation in ROTATIONS.items():
            parts.append({"when": {side: "true"}, "apply": {"model": BASE + name + "_arm", **rotation}})
        out.dump({"multipart": parts}, f"blockstates/{block}.json")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, required=True)
    output = GasOutput(parser.parse_args().out, NS)
    station(output)
    pipes(output)
    equipment(output)

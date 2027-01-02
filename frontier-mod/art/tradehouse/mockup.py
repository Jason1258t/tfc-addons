# /// script
# requires-python = ">=3.12"
# dependencies = ["nbtlib==2.0.4", "numpy==2.4.4"]
# ///
"""Sparse Minecraft structure files for a disposable scene. No air, NBT payloads or entities."""

import gzip
from io import BytesIO
from itertools import product

import nbtlib as nbt

from check import decode, read, require, run, world
from design import ROOT, SIZES, STAGES, rotate, write

OUT = ROOT / "mockup"
IntList = nbt.List[nbt.Int]
Entries = nbt.List[nbt.Compound]


def entry(block):
    name, _, props = block.partition("[")
    value = nbt.Compound(Name=nbt.String(name))
    if props:
        value["Properties"] = nbt.Compound(
            {k: nbt.String(v) for k, v in (p.split("=") for p in props[:-1].split(","))}
        )
    return value


def create(delta, size, offset, path):
    names = sorted(set(delta.values()))
    palette = Entries(map(entry, names))
    cells = Entries()
    for pos in sorted(delta, key=lambda p: (p[1], p[2], p[0])):
        at = IntList(a - b for a, b in zip(pos, offset))
        cells.append(nbt.Compound(pos=at, state=nbt.Int(names.index(delta[pos]))))
    doc = nbt.File(
        {
            "DataVersion": nbt.Int(3955),
            "size": IntList(size),
            "palette": palette,
            "blocks": cells,
            "entities": Entries(),
        }
    )
    stream = BytesIO()
    doc.write(stream)
    path.write_bytes(gzip.compress(stream.getvalue(), mtime=0))


def replay(path, offset, placed):
    doc = nbt.load(path)
    require(not doc["entities"], "entities")
    for cell in doc["blocks"]:
        at = cell["pos"]
        require("nbt" not in cell and all(0 <= j < limit for j, limit in zip(at, doc["size"])), "cell")
        pos = tuple(int(a) + b for a, b in zip(at, offset))
        require(pos not in placed, "duplicate placement", pos)
        value = doc["palette"][cell["state"]]
        props = ",".join(f"{k}={v}" for k, v in sorted(value.get("Properties", {}).items()))
        placed[pos] = str(value["Name"]) + ("[" + props + "]" if props else "")


if __name__ == "__main__":
    run()
    OUT.mkdir(exist_ok=True)
    offsets = {}
    for turn in range(4):
        placed = {}
        for i, name in enumerate(STAGES):
            full = world(decode(read(name), i), turn)
            delta = {p: v for p, v in full.items() if p not in placed}
            corners = [rotate(p, turn) for p in product(*[(0, n - 1) for n in SIZES[i]])]
            offset = list(map(min, zip(*corners)))
            size = [max(col) - lo + 1 for col, lo in zip(zip(*corners), offset)]
            path = OUT / f"tradehouse_{turn * 90}_{i + 1}.nbt"
            offsets[path.name] = offset
            create(delta, size, offset, path)
            replay(path, offset, placed)
            require(placed == full, "readback", path)
    write("mockup/offsets.json", offsets)
    print("PASS 12 sparse NBT files, readback and cumulative replay")

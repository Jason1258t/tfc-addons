# /// script
# requires-python = ">=3.12"
# dependencies = ["nbtlib==2.0.4", "numpy==2.4.4"]
# ///
"""Inspect the F16 two-section failure save. Only topology, no tank contents."""
import io
from pathlib import Path
import sys
import zlib

import nbtlib


def read_chunk(world, x, z):
    with (world / "region" / f"r.{x//32}.{z//32}.mca").open("rb") as region:
        region.seek(4 * (x % 32 + 32 * (z % 32)))
        address = int.from_bytes(region.read(4), "big")
        region.seek((address >> 8) * 4096)
        size = int.from_bytes(region.read(4), "big") - 1
        assert 0 < size <= (address & 255) * 4096 - 5 and region.read(1) == b"\x02"
        return nbtlib.File.parse(io.BytesIO(zlib.decompress(region.read(size))))


def state(chunk, x, y, z):
    section, = (s for s in chunk["sections"] if s["Y"] == y // 16)
    states = section["block_states"]
    palette = states["palette"]
    if len(palette) == 1:
        return palette[0]
    bits = max(4, (len(palette) - 1).bit_length())
    word, slot = divmod(y % 16 * 256 + z % 16 * 16 + x % 16, 64 // bits)
    index = (int(states["data"][word]) >> (slot * bits)) & ((1 << bits) - 1)
    return palette[index]


if __name__ == "__main__":
    if not __debug__:
        raise RuntimeError("Run without -O")
    world = Path(sys.argv[1]) if len(sys.argv) > 1 else (
        Path.home() / ".cache/tfc-plans/stand-queue/20261228-221833-8f62/world"
    )
    x, z = 1620, 1609
    chunk = read_chunk(world, x // 16, z // 16)
    assert state(chunk, x, 205, z)["Name"] == "minecraft:air"
    for y in (206, 207):
        pos = x, y, z
        be, = (b for b in chunk["block_entities"] if (b["x"], b["y"], b["z"]) == pos)
        live = state(chunk, *pos)
        assert live["Name"] == be["id"] == "create:fluid_tank"
        assert tuple(be["LastKnownPos"]) == pos and "Uninitialized" not in be
        assert live["Properties"]["bottom"] == str(y == 206).lower()
        assert live["Properties"]["top"] == str(y == 207).lower()
        if y == 206:
            assert "Controller" not in be and (be["Size"], be["Height"]) == (1, 2)
        else:
            assert tuple(be["Controller"]) == (x, 206, z)
        print(pos, live["Properties"].snbt(), "last", list(map(int, be["LastKnownPos"])),
              "controller", list(map(int, be.get("Controller", pos))), "pending", "Uninitialized" in be)

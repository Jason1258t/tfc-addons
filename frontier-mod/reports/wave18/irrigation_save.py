# /// script
# requires-python = ">=3.12"
# dependencies = ["nbtlib==2.0.4", "numpy==2.4.4"]
# ///
"""Inspect W18 saved chunks independently of the RCON checks. Read only."""
from pathlib import Path
import re
import sys
import nbtlib

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "f17"))
from f16_tank import read_chunk, state


def inspect(job):
    if not re.fullmatch(r"\d{8}-\d{6}-[0-9a-f]{4}", job):
        raise ValueError(job)
    world = Path.home() / ".cache/tfc-plans/stand-queue" / job / "world"
    clock = nbtlib.load(world / "data/tfc_calendar.dat")["data"]["calendar"]
    chunk = read_chunk(world, 101, 100)
    blocks = {(int(b["x"]), int(b["y"]), int(b["z"])): b for b in chunk["block_entities"]}
    tank = blocks[1619, 199, 1609]
    valve, = (b for b in blocks.values() if b["id"] == "frontier:irrigation_valve")
    water = tank["TankContent"]["Fluid"]
    if str(water["id"]) != "minecraft:water":
        raise ValueError("unexpected tank fluid")
    print(job, "calendar", int(clock["calendarTime"]), "month", int(clock["daysInMonth"]),
          "tank", int(water["amount"]), "cost", int(valve.get("LastCost", 0)),
          "ordered", "IrrigationOrder" in valve)
    for (x, y, z), be in sorted(blocks.items()):
        if y != 199 or z != 1604 or be["id"] != "tfc:farmland":
            continue
        history = be.get("FrontierWater", {}).get("Starts", [])
        print("  bed", x, "above", state(chunk, x, y+1, z)["Name"], "starts", list(map(int, history)))


for name in sys.argv[1:]:
    inspect(name)

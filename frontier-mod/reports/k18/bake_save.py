# /// script
# requires-python = ">=3.12"
# dependencies = ["nbtlib==2.0.4", "numpy==2.4.4"]
# ///
"""Read only the two rejected bake saves. Never enqueue or change the worlds."""
import sys
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "f17"))
from f16_tank import read_chunk

for job, x, outcome in (("20261229-174321-1d61", 100, "raw"), ("20261229-183650-ee8c", 101, "cooked")):
    world = Path.home() / ".cache/tfc-plans/stand-queue" / job / "world"
    blocks = read_chunk(world, x, 100)["block_entities"]
    top, = [b for b in blocks if b["id"] == "firmalife:oven_top"]
    bottom, = [b for b in blocks if b["id"] == "firmalife:oven_bottom"]
    dish, = top["inventory"]["inventory"]["Items"]
    assert dish["id"] == f"firmalife:food/{outcome}_pizza"
    print(job, dish["id"], top["cookTicks"], top["temperature"], bottom["burnTicks"])
    if outcome == "cooked":
        order, = [b["NeoForgeData"]["FrontierPizzaOrder"] for b in blocks
                  if "FrontierPizzaOrder" in b.get("NeoForgeData", {})]
        assert order["Phase"] == "BAKE" and "Observed" not in order["Work"]
        raw = order["Work"]["Raw"]["components"]["tfc:food"]
        food = dish["components"]["tfc:food"]
        assert raw["food"] == food["food"] and "firmalife:oven_baked" in food["traits"]
        assert "tfc:heat" not in dish["components"]
        print("BAKE", order["Work"]["ReadyTick"], "same food, baked, no heat")

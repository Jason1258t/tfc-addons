# /// script
# requires-python = ">=3.12"
# dependencies = ["nbtlib==2.0.4", "numpy==2.4.4"]
# ///
"""Print clock, heat, ingredients, counter balances and physical cooks in K15/K17 saves."""
import io
import re
import sys
import zlib
from pathlib import Path
from uuid import UUID

import nbtlib

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "f17"))
from f16_tank import read_chunk, state


def entities(world):
    with (world / "entities/r.3.3.mca").open("rb") as region:
        for x in (100, 101):
            region.seek(4 * (x % 32 + 32 * (100 % 32)))
            address = int.from_bytes(region.read(4), "big")
            if not address:
                continue
            region.seek((address >> 8) * 4096)
            size = int.from_bytes(region.read(4), "big") - 1
            if not 0 < size <= (address & 255) * 4096 - 5 or region.read(1) != b"\x02":
                raise ValueError(f"Unknown entity chunk format at {x},100")
            yield from nbtlib.File.parse(io.BytesIO(zlib.decompress(region.read(size))))["Entities"]


def uid(parts):
    return str(UUID(bytes=b"".join(int(i).to_bytes(4, "big", signed=True) for i in parts)))


def stocks(items):
    return [(str(i["id"]), int(i["count"]), int(i.get("components", {}).get("tfc:food", {}).get("creation_date", -1)))
            for i in items]


def buckets(items):
    result = []
    for item in items:
        if item["id"] != "tfc:wooden_bucket":
            continue
        data = item.get("components", {})
        fluid = data.get("tfc:fluid", {})
        result.append((str(data.get("minecraft:custom_name", "")), str(fluid.get("id", "")), int(fluid.get("amount", 0))))
    return result


def provision(tag):
    water = tag.get("Water", {})
    return dict(order=uid(tag["Order"]), phase=str(tag["Phase"]), initial=str(tag.get("InitialFire", "")),
                ingredients=stocks(tag.get("Ingredients", [])), fuel=str(tag.get("FuelStep", "")),
                boil=int(tag.get("ConfirmedBoil", 0)), prior=int(tag.get("BurnBefore", 0)),
                spare=stocks([tag["Spare"]]) if "Spare" in tag else [],
                bucket=buckets([water["Bucket"]]) if water else [], before=int(water.get("Before", -1)),
                start=int(water.get("Start", 0)))


def snapshot(job):
    if not re.fullmatch(r"\d{8}-\d{6}-[a-f0-9]{4}", job):
        raise ValueError(f"Bad job id {job!r}")
    root = Path.home() / ".cache/tfc-plans/stand-queue" / job
    world = root / "world"
    data = world / "data"
    time = int(nbtlib.load(world / "level.dat")["Data"]["Time"])
    clock = nbtlib.load(data / "tfc_calendar.dat")["data"]["calendar"]
    player = int(clock["playerTime"])
    chunk = read_chunk(world, 101, 100)
    print(job, "game", time, "chunk", int(chunk["LastUpdate"]), "player", player,
          "online", bool(clock["arePlayersLoggedOn"]), "rate", float(clock["calendarTickRate"]))
    stamps = {}
    for be in chunk["block_entities"]:
        pos = tuple(int(be[k]) for k in ("x", "y", "z"))
        if be["id"] == "tfc:pot":
            print("pot", pos, "lit", str(state(chunk, *pos)["Properties"]["lit"]),
                  "lag", player - int(be["lastPlayerTick"]), "fuel", int(be["burnTicks"]),
                  "temp", float(be["temperature"]), "pre", int(be["preBoilingTicks"]),
                  "boil", int(be["boilingTicks"]), "water", int(be["inventory"]["tank"].get("Fluid", {}).get("amount", 0)),
                  "slots", stocks(be["inventory"]["inventory"]["Items"]), "output", be.get("output"))
        elif be["id"] == "minecraft:chest" and pos[2] == 1607:
            items = be.get("Items", [])
            print("chest", pos, stocks(items), "buckets", buckets(items))
            stamp = be.get("NeoForgeData", {}).get("FrontierKitchen")
            if stamp:
                stamps[uid(stamp["Order"])] = provision(stamp)
    kitchen = data / "frontier_kitchen.dat"
    if kitchen.exists():
        for row in nbtlib.load(kitchen)["data"]["Orders"]:
            proof = provision(row)
            mirror = stamps.get(proof["order"])
            print("order", uid(row["Cook"]), proof, "cargo", stocks(row.get("Cargo", [])),
                  "supply fields", "absent" if mirror is None else "same" if mirror == proof else "DIFFERENT")
    routines = {uid(o["Npc"]): o for o in nbtlib.load(data / "frontier_resident_routines.dat")["data"]["Observed"]}
    for e in entities(world):
        key = uid(e["UUID"])
        if key in routines:
            r = routines[key]
            print(key, "pos", tuple(round(float(i), 4) for i in e["Pos"]), "contact", bool(e["OnGround"]),
                  "phase", str(r["Activity"]), int(r["Day"]), "requests", int(r["Requests"]), "next", int(r["NextAt"]))


if __name__ == "__main__":
    for job in sys.argv[1:]:
        snapshot(job)

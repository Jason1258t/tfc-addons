# /// script
# requires-python = ">=3.12"
# dependencies = ["nbtlib==2.0.4", "numpy==2.4.4"]
# ///
"""Read BUILD18 stand saves without starting Minecraft or editing the worlds."""
from pathlib import Path
import json
import re
import sys
import uuid

import nbtlib

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "f17"))
from f16_tank import read_chunk, state

PIPE, VALVE = "frontier:irrigation_pipe", "frontier:irrigation_valve"
QUEUE = Path.home() / ".cache/tfc-plans/stand-queue"


def uid(value):
    return str(uuid.UUID(bytes=b"".join(int(x).to_bytes(4, "big", signed=True) for x in value)))


def address(x, y, z):
    return x << 38 | z << 12 | y


def slots(chest):
    items = {int(i["Slot"]): (str(i["id"]), int(i["count"])) for i in chest["Items"]}
    assert len(items) == len(chest["Items"])
    return items


def inspect(job, phase):
    assert re.fullmatch(r"\d{8}-\d{6}-[0-9a-f]{4}", job)
    folder = QUEUE / job
    assert json.loads((folder / "result.json").read_text())["verdict"] == "passed"
    assert json.loads((folder / "scenario.json").read_text())["ok"]
    log = (folder / "latest.log").read_text()
    assert "ASSERTFAIL" not in log
    world = folder / "world"
    control, moving = phase == "build", phase == "carry"

    def data(name):
        tag = nbtlib.load(world / "data" / f"frontier_{name}.dat")["data"]
        assert not tag["Quarantined"], name
        return tag

    west, east = [read_chunk(world, x, 100) for x in (100, 101)]
    entities = {(int(b["x"]), int(b["y"]), int(b["z"])): b for c in (west, east) for b in c["block_entities"]}
    farmer, builder, city = (entities[1607, 200, 1604], entities[1612, 200, 1606], entities[1612, 200, 1611])
    receipt = builder["NeoForgeData"]["FrontierIrrigationBuild"]
    order, = data("irrigation_build")["Orders"]
    assert order["Stopped"] == "" and not order["Installing"]
    assert order["Original"] == 7 and order["Missing"] == (7 if moving else 0)
    assert order["Tank"] == address(1621, 199, 1603) and order["Anchor"] == address(1621, 199, 1606)
    assert order["Chest"] == address(1612, 200, 1606)
    assert {k: v for k, v in order.items() if k not in ("Start", "Stopped")} == receipt
    grant, = data("networks")["Networks"]
    assert grant["Anchor"] == order["Tank"] and uid(grant["Irrigation"]) == uid(order["Grant"])
    assert uid(grant["Seal"]) == uid(entities[1621, 199, 1603]["NeoForgeData"]["FrontierNetworkOrigin"]["Seal"])
    assert slots(builder) == {0: (PIPE, 1), 1: (VALVE, 1), **({2: (PIPE, 1)} if moving else {})}
    assert list(slots(city).values()) == [("numismatics:spur", 64)]
    staff = {uid(order["Worker"])}
    if not control:
        staff.add(uid(order["Supply"]["Trips"][0]["Keeper"]))
    payroll = data("settlement_payroll")
    assert len(staff) == len(payroll["Accounts"]) == (1 if control else 2)
    assert {uid(a["Npc"]) for a in payroll["Accounts"] if a["Paid"] == 64 and not a["Owed"]} == staff
    ledger, = payroll["Books"]
    assert ledger["Paid"] == 64 * len(staff) and not ledger["Held"]

    parts = [state(east, 1621, 199, z) for z in range(1604, 1608)]
    if moving:
        assert [p["Name"] for p in parts] == ["minecraft:air"] * 3 + ["tfc:dirt/mollisol"]
        assert not slots(farmer)
    else:
        assert [p["Name"] for p in parts] == [PIPE, PIPE, VALVE, "tfc:farmland/mollisol"]
        assert all(p["Properties"]["axis"] == "z" for p in parts[:2])
        assert parts[2]["Properties"]["facing"] == "south"
        assert slots(farmer) == {2: ("tfc:metal/hoe/copper", 1)}
        assert farmer["Items"][0]["components"]["minecraft:damage"] == 1
        site, = data("irrigation")["Sites"]
        assert site["Ready"] and site["Outlet"] == order["Anchor"] and list(site["Beds"]) == [address(1621, 199, 1607)]
        assert uid(site["Farmer"]) == uid(farmer["NeoForgeData"]["FrontierFarmOwner"])
        assert re.findall(r"FRONTIER BUILD18 part=(\d+) ", log) == ["1", "2", "3"]
    if control:
        assert "Supply" not in order
        print(job, "PASS build, 64 spur, three installed parts and one hoe use")
        return

    source = entities[1627, 200, 1607]
    assert slots(source) == {0: ("minecraft:paper", 3), 5: (PIPE, 5), 8: (VALVE, 4 if moving else 3)}
    assert not slots(entities[1629, 200, 1607])
    shipments = sorted(data("courier")["Orders"], key=lambda o: o["Irrigation"]["Slot"])
    plan = order["Supply"]["Trips"]
    assert [int(t["Slot"]) for t in plan] == [5, 8] and [int(t["Stock"]) for t in plan] == [6, 4]
    assert len(shipments) == (1 if moving else 2) and order["Shipped"] == (0 if moving else 2)
    assert len({uid(o["Order"]) for o in shipments}) == len(shipments)
    for i, trip in enumerate(shipments):
        supply = trip["Irrigation"]
        assert "Material" not in supply and trip["Form"] == "MUNICIPAL"
        assert uid(trip["Worker"]) == uid(plan[i]["Keeper"]) and uid(trip["Job"]) == uid(plan[i]["Job"])
        assert uid(supply["Build"]) == uid(order["Order"]) and uid(supply["Builder"]) == uid(order["Worker"])
        assert uid(supply["Vacancy"]) == uid(order["Job"])
        assert uid(supply["Seal"]) == uid(plan[i]["Seal"]) == uid(source["NeoForgeData"]["FrontierWarehouseBin"])
        assert trip["Source"] == plan[i]["From"] == address(1627, 200, 1607) and trip["Receiver"] == order["Chest"]
        assert trip["Count"] == plan[i]["Count"] == 1 and supply["Slot"] == plan[i]["Slot"]
        assert supply["Valve"] == plan[i]["Valve"] == i
        if moving:
            assert trip["Phase"] == "CARRYING" and trip["Cargo"] == {"id": PIPE, "count": 1}
        else:
            assert trip["Phase"] == "DONE" and "Cargo" not in trip
            route = re.findall(r"delivered View\[order=" + uid(trip["Order"]) + r", .*? walked=([\d.]+) steps=(\d+)", log)
            assert len(route) == 1 and float(route[0][0]) > 5 and int(route[0][1]) >= 10
    for chest, step in ((source, "Taken"), (builder, "Open" if moving else "Delivered")):
        stamp = chest["NeoForgeData"]["FrontierCourier"]
        assert stamp["Step"] == step and uid(stamp["Order"]) == uid(shipments[-1]["Order"])
    print(job, "PASS", phase, "paid=128, shipped", int(order["Shipped"]), "build", uid(order["Order"]))
    return order, shipments[0]


if __name__ == "__main__":
    if not __debug__ or len(sys.argv) != 5:
        raise SystemExit("use without -O and pass job IDs for build, delivery, carry, resume")
    inspect(sys.argv[1], "build")
    inspect(sys.argv[2], "delivery")
    before, picked = inspect(sys.argv[3], "carry")
    after, handed = inspect(sys.argv[4], "resume")
    assert {k: v for k, v in before.items() if k not in ("Missing", "Shipped")} == {
        k: v for k, v in after.items() if k not in ("Missing", "Shipped")}
    assert {k: v for k, v in picked.items() if k not in ("Cargo", "Phase")} == {
        k: v for k, v in handed.items() if k != "Phase"}
    print("PASS same order and pipe shipment after restart", uid(picked["Order"]))

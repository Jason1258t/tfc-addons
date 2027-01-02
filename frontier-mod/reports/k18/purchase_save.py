# /// script
# requires-python = ">=3.12"
# dependencies = ["nbtlib==2.0.4", "numpy==2.4.4"]
# ///
"""Verify the five 2026-12-29 worlds and the reviewed frames, entirely offline."""
import json
import sys
from hashlib import sha256
from pathlib import Path

import nbtlib

from harvest_save import CABBAGE, SPUR, count, date, farm_journal
from kitchen_save import entities, read_chunk, uid

# Pinned against the coordinator's ev66 report. Hashes of the candidate JARs, RCON and four frames.
MAIN = "966e7ff586b6c67cbb4e506d1aa455e371f6f01dc51436e3d7558bcb42b2f16a"
DEV = "29b82bb100db3c2ea469917570a94ffd7ac763fec945c5ce5557a16ebad13d51"
RELOAD = "ca77f46ed8048450c57314d2c8c281b71dd321832ef1256f0a215edc64edc45f"
CLIENT = "775c8d4f2e4a68c3bae3a088f3b05e6d44a5cf0b5eec5771616de614749ee59f"
RCON = {
    "112711-9137": "dea03f938b172afb1b8c5860e370fdee46fadbd6c0f5153c6efe827d49e761ea",
    "112717-b8e9": "e06a1abfaf6880c0d3fa92324625f8d4792716325e8ef7844d78ad4245eccfe9",
    "112849-6794": "01e44b21258222f6f252b7524ca158a19556cc388f76d8aa6a4bf577bda44430",
    "112855-9019": "1bee9a0110a9d34c4c55f947998a42726adac8735a3bafeced29400692a0a691",
    "112900-4ecf": "0444bc34e8585cb95c78e2dc048426886434953db1bd2df846585457356fefa0",
}
FRAMES = {
    "offer": "4e2c60b2ad454bf9583ed026e50fb5d036a15b70f54dec6a3aaf1306dd2c511e",
    "quote": "e215bc20126fa56f6a308195d6abf1a64b92555b1e12c95b4ca88463df9bd6a1",
    "tax": "cda130aea12d749bbc577d3722f0389c9a870ffadbd73c6544be536ce7eb6977",
    "next": "b7274af0f68a8b5b4cb13e7cc6ae0cf3cabb02ae1814dda83614d2ffdcd14487",
}


def run(queue, key, dev):
    root = queue / ("20261229-" + key)
    print(root.name, end=" ", flush=True)
    result = json.loads((root / "result.json").read_text())
    assert result["tfcJob"] == root.name and result["verdict"] == "passed"
    assert result["runId"] == json.loads((root / "passport.json").read_text())["runId"]
    manifest = json.loads((root / "candidate-manifest.json").read_text())
    assert sorted(f["sha256"] for f in manifest["files"] if f["path"].startswith("mods/frontier-")) == sorted([MAIN, dev])
    assert json.loads((root / "run-inputs.json").read_text())["snapshot"]["id"] == "20261117-180033-6dff"
    if key in RCON:
        assert sha256((root / "rcon.txt").read_bytes()).hexdigest() == RCON[key]
        assert "ASSERTFAIL" not in (root / "latest.log").read_text()
    return root


def cabbages(items, qty, created):
    assert count(items, CABBAGE) == qty
    for item in items:
        if item["id"] == CABBAGE:
            assert date(item) == created


def load(root):
    world = root / "world"
    blocks = {(int(b["x"])-1600, int(b["y"])-200, int(b["z"])-1600): b
              for x in (100, 101) for b in read_chunk(world, x, 100)["block_entities"]}
    files = world / "data"
    file, = files.glob("frontier_farm_*.dat")
    ledger = farm_journal(file)
    farm = blocks[7, 0, 4]
    tag = farm["NeoForgeData"]
    assert uid(tag["FrontierFarmOwner"]) == uid(ledger["Owner"])
    assert uid(tag["FrontierFarmWork"]) == uid(ledger["History"][-1]["Id"])
    assert all(r["Rate"] == 1000 and r["Period"] == 0 for r in ledger["History"])
    return files, blocks, ledger, [r["Stack"] for r in ledger["Inventory"]]


def surplus(root):
    files, blocks, ledger, shelf = load(root)
    field, = nbtlib.load(files / "frontier_fields.dat")["data"]["Jobs"]
    house = blocks[7, 0, 4]
    assert field["Phase"] == "DONE" and field["Surplus"] and field["Market"] and not field["Cargo"]
    assert field["Crop"] == "CABBAGE" and field["Food"] == 8 and field["Seeds"] == 1
    assert uid(field["Farmer"]) == uid(ledger["Owner"])
    assert uid(field["Order"]) == uid(house["NeoForgeData"]["FrontierFieldOrder"])
    assert count(house["Items"], "tfc:seeds/cabbage") == 1
    stock, buy = ledger["History"]
    assert stock["Action"] == "STOCK" and stock["Units"] == 6 and buy["Action"] == "BUY"
    assert buy["Units"] == 1 and buy["Balance"] == buy["Spur"] == count(shelf, SPUR) == 3
    assert uid(stock["Id"]) == uid(buy["Link"]) and uid(field["Owner"]) == uid(buy["Player"])
    cabbages(house["Items"], 2, 7056000)
    cabbages(shelf, 5, 7056000)
    cabbages([stock["Delta"][0]["Before"]], 6, 7056000)
    cabbages([r["After"] for r in buy["Delta"] if r["After"]], 1, 7056000)
    core = blocks[6, 1, 11]["NeoForgeData"]
    assert [core["FrontierIndependentTaxBps"+s] for s in ("", "Next", "From")] == [1000, 500, 1]
    print("PASS harvest=8 kept=2 shelf=5 sold=1 farm=3 tax=10% next=5%")


def purchase(root, phases, actions, *, model):
    assert model in ("villager", "humanoid")
    files, blocks, ledger, shelf = load(root)
    rows = ledger["History"]
    assert [r["Action"] for r in rows] == actions.split()
    assert rows[0]["Units"] == 4
    cabbages([rows[0]["Delta"][0]["Before"]], 4, 7037707)
    register = blocks[28, 0, 7]
    till = register["Items"]
    farm = blocks[7, 0, 4].get("Items", [])
    purchases = nbtlib.load(files / "frontier_kitchen_purchase.dat")["data"]
    orders = purchases["Orders"]
    assert not purchases["Quarantined"] and [r["Wallet"]["Phase"] for r in orders] == phases.split()
    last = orders[-1]
    assert register["NeoForgeData"]["FrontierKitchenPurchase"] == {k:v for k,v in last.items() if k not in ("Wallet", "Held")}
    assert uid(last["Order"]) in (root / "rcon.txt").read_text()
    staff = {uid(last["Worker"]), uid(last["Counter"]["Cook"])}
    present = {uid(e["UUID"]) for e in entities(root / "world") if e["id"] == f"easy_npc:{model}"}
    assert len(staff) == 2 and staff | {uid(ledger["Owner"])} <= present
    payroll = nbtlib.load(files / "frontier_settlement_payroll.dat")["data"]
    assert not payroll["Quarantined"] and len(payroll["Accounts"]) == 2
    assert {uid(a["Npc"]) for a in payroll["Accounts"] if a["Paid"] == 64 and not a["Owed"]} == staff
    assert count(blocks[12, 0, 11]["Items"], SPUR) == 64 and not blocks[12, 0, 6].get("Items")
    for record in orders:
        wallet = record["Wallet"]
        quote = record["Quote"]
        assert uid(record["Order"]) == uid(wallet["Order"]) and wallet["Quote"] == quote
        assert not record["Changing"] and not record["Held"] and not wallet["Held"]
        assert uid(quote["Farmer"]) == uid(ledger["Owner"]) and uid(quote["Lot"]) == uid(rows[0]["Id"])
        assert quote["Item"] == CABBAGE and quote["Date"] == 7037707 and quote["Count"] == 2 and quote["Unit"] == 3
        reserve, = (r for r in rows if uid(r["Id"]) == uid(record["Order"]))
        assert reserve["Action"] == "RESERVE" and uid(reserve["Link"]) == uid(quote["Lot"])
        assert reserve["Units"] == 2 and reserve["Spur"] == 0 and not reserve["Delta"]
        ended = [r for r in rows if "Link" in r and uid(r["Link"]) == uid(record["Order"])]
        if wallet["Phase"] == "FUNDED":
            assert not ended and record["Reserved"] and record["Funded"] and not record["Delivered"]
            continue
        end, = ended
        assert record["Delivered"] and not record["Reserved"] and not record["Funded"] and not wallet["Cargo"]
        assert uid(end["Player"]) == uid(reserve["Player"])
        if wallet["Phase"] == "DELIVERED":
            assert record["Bought"] and end["Action"] == "BUY" and end["Spur"] == end["Balance"] == 6
            assert uid(wallet["Wallet"]["FrontierFarm_"+uid(ledger["Owner"])]) == uid(end["Id"])
            change, = end["Delta"]
            assert count([change["Before"]], SPUR) == 6
            cabbages([change["After"]], 2, 7037707)
        else:
            assert record["Cancelled"] and end["Action"] == "CANCEL" and end["Spur"] == 0 and not end["Delta"]
    recalled = actions.endswith("RECALL")
    paid = 6 if last["Bought"] else 0
    in_transit = 6 if last["Funded"] else 0
    assert count(shelf, SPUR) == paid and count(till, SPUR) == 12-paid-in_transit
    cargo = last["Wallet"]["Cargo"]
    assert len(cargo) == int(bool(in_transit)) and count([r["Stack"] for r in cargo], SPUR) == in_transit
    cabbages(till, paid//3, 7037707)
    cabbages(shelf, 0 if recalled else 4-paid//3, 7037707)
    cabbages(farm, 4 if recalled else 0, -4)
    if recalled:
        assert rows[-1]["Units"] == 4 and rows[-1]["Balance"] == 0
        assert nbtlib.load(files / "tfc_calendar.dat")["data"]["calendar"]["playerTime"] > 7477707
    if len(orders) == 2:
        assert count(till,"minecraft:stone") == 25 and "full=blocked paid=6 noRefund=true" in (root/"latest.log").read_text()
    print(f"PASS {phases} farm={paid} wallet={in_transit} till={count(till,SPUR)} food={count(till,CABBAGE)} recall={count(farm,CABBAGE)}")
    return last, rows


def verify(queue):
    surplus(run(queue,"112711-9137",DEV))
    purchase(run(queue,"112717-b8e9",DEV),"CANCELLED DELIVERED","STOCK RESERVE CANCEL RESERVE BUY", model="villager")
    base, history = purchase(run(queue,"112849-6794",RELOAD),"FUNDED","STOCK RESERVE", model="villager")
    for key, phase, outcome in [("112855-9019","DELIVERED","BUY"), ("112900-4ecf","CANCELLED","CANCEL RECALL")]:
        branch, rows = purchase(run(queue,key,RELOAD),phase,"STOCK RESERVE "+outcome, model="villager")
        assert rows[:2] == history
        for field in ("Order","Counter","Quote","Job","Worker"):
            assert branch[field] == base[field]
    root = run(queue,"113058-f97d",CLIENT)
    log = (root/"client.log").read_text()
    assert "SCENE END PASS frontier-purchase-ui18" in log
    assert log.count("SCENE OK В продаже 4 кочана, в кассе 7 spur без движения") == 3
    for name, digest in FRAMES.items():
        frame = root / "screenshots" / f"scene-frontier-purchase-ui18-{name}.png"
        assert sha256(frame.read_bytes()).hexdigest() == digest and "SCENE SHOT "+name in log
    print("PASS reviewed frames=4 unsigned quote, scheduled tax only")


if __name__ == "__main__":
    if not __debug__ or len(sys.argv)>2:
        raise SystemExit("Use without -O and with at most one optional stand queue path")
    verify(Path(sys.argv[1]) if len(sys.argv)==2 else Path.home()/".cache/tfc-plans/stand-queue")

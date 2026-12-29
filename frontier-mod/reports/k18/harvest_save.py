# /// script
# requires-python = ">=3.12"
# dependencies = ["nbtlib==2.0.4", "numpy==2.4.4"]
# ///
"""Read-only cross-check of a HARVEST18 save after a clean stand stop."""
import io
import re
import sys
from pathlib import Path

import nbtlib

from kitchen_save import read_chunk, uid

CABBAGE = "tfc:food/cabbage"
CARROT = "tfc:food/carrot"
SPUR = "numismatics:spur"


def farm_journal(path):
    # FarmStore writes a big-endian CRC32C followed by uncompressed NBT.
    if not 4 < path.stat().st_size <= 8 << 20:
        raise ValueError(f"Bad F2 file size at {path}")
    raw = path.read_bytes()
    crc = 0xffffffff
    for byte in raw[4:]:
        crc ^= byte
        for _ in range(8):
            crc = (crc >> 1) ^ (0x82f63b78 if crc & 1 else 0)
    if crc ^ 0xffffffff != int.from_bytes(raw[:4], "big"):
        raise ValueError(f"Bad F2 checksum at {path}")
    payload = io.BytesIO(raw[4:])
    result = nbtlib.File.parse(payload)
    assert not payload.read(1) and not result["Pending"] and not result["Due"]
    return result


def count(items, key):
    return sum(int(i["count"]) for i in items if i["id"] == key)


def date(stack):
    return int(stack["components"]["tfc:food"]["creation_date"])


def servings(chest, pot, meal):
    data = chest["NeoForgeData"]
    tray = data["FrontierKitchenTray"]
    assert uid(tray["Meal"]) == uid(data["FrontierKitchen"]["Order"]) == uid(meal["Order"])
    assert meal["Phase"] == "DONE" and meal["Issued"] == 1 and not meal.get("Discarded")
    assert tray["Reservation"]["Single"] and tray["Reservation"]["Price"] == 6
    plate, = tray["Plates"]
    assert uid(plate["Receipt"]) == uid(meal["Reservation"]["Receipt0"])
    bowl, extra = plate["Expected"], pot["output"]["item"]
    assert bowl["id"] == extra["id"] == "tfc:food/vegetables_soup"
    assert bowl["count"] == extra["count"] == 1 and date(bowl) == date(extra) >= 0
    assert uid(extra["components"]["minecraft:custom_data"]["FrontierPotReserve"]["Order"]) == uid(meal["Order"])
    ingredients = bowl["components"]["tfc:ingredients"]
    assert ingredients == extra["components"]["tfc:ingredients"]
    assert [i["id"] for i in ingredients] == [CARROT, CARROT, CABBAGE]
    assert all(i["count"] == 1 for i in ingredients)
    return ingredients[2]


def verify(world):
    data = world / "data"
    purchase, = nbtlib.load(data / "frontier_kitchen_purchase.dat")["data"]["Orders"]
    meal, = nbtlib.load(data / "frontier_kitchen.dat")["data"]["Orders"]
    quote = purchase["Quote"]
    farmer = uid(quote["Farmer"])
    ledger = farm_journal(data / f"frontier_farm_{farmer}.dat")
    assert uid(ledger["Owner"]) == farmer
    assert [r["Action"] for r in ledger["History"]] == ["STOCK", "RESERVE", "BUY", "CLOSE"]
    stock, reserve, buy, close = ledger["History"]
    assert uid(stock["Id"]) == uid(quote["Lot"]) == uid(reserve["Link"])
    assert uid(reserve["Id"]) == uid(purchase["Order"]) == uid(buy["Link"])
    assert uid(reserve["Player"]) == uid(buy["Player"]) and not reserve["Delta"]
    assert quote["Item"] == CABBAGE and quote["Unit"] == 3
    assert reserve["Units"] == buy["Units"] == quote["Count"] == 4
    assert reserve["Spur"] == 0 and buy["Spur"] == buy["Balance"] == 12
    assert purchase["PaidPeriod"] == buy["Period"] == close["Period"] == close["Current"] - 1
    assert close["Spur"] == 1 and close["Rate"] == 1000 and close["Balance"] == 11 and close["Carry"] == 2000
    purse = purchase["Wallet"]
    assert purse["Phase"] == "DELIVERED" and not purse["Cargo"] and not purse["Held"] and not purchase["Held"]
    assert purchase["Bought"] and purchase["Delivered"] and not purchase["Reserved"] and not purchase["Funded"]
    assert uid(purse["Wallet"]["FrontierFarm_" + farmer]) == uid(buy["Id"])
    blocks = {(int(b["x"]), int(b["y"]), int(b["z"])): b for x in (100, 101)
              for b in read_chunk(world, x, 100)["block_entities"]}
    farm, city = blocks[1607, 200, 1604], blocks[1612, 200, 1611]
    store, pot = blocks[1628, 200, 1607], blocks[1628, 200, 1603]
    assert uid(farm["NeoForgeData"]["FrontierFarmWork"]) == uid(close["Id"])
    assert uid(city["NeoForgeData"]["FrontierFarm_" + farmer]) == uid(close["Id"])
    assert uid(store["NeoForgeData"]["FrontierKitchenPurchase"]["Order"]) == uid(purchase["Order"])
    assert count(city["Items"], SPUR) == 65 and count(store["Items"], SPUR) == 6
    assert count(store["Items"], CABBAGE) == 3 and count(store["Items"], "tfc:wooden_bucket") == 1
    assert count(farm["Items"], "tfc:seeds/cabbage") == 1 and count(farm["Items"], CABBAGE) >= 2
    private = count(farm["Items"], CABBAGE)
    account = [row["Stack"] for row in ledger["Inventory"]]
    assert count(account, CABBAGE) == stock["Units"] - 4 and count(account, SPUR) == 11
    ingredient = servings(store, pot, meal)
    source = stock["Delta"][0]["Before"]
    delivery, = (r["After"] for r in buy["Delta"] if r["After"].get("id") == CABBAGE)
    assert source["count"] == stock["Units"] and delivery["count"] == 4
    assert date(ingredient) == quote["Date"] >= 0
    for stack in [source, delivery, *account, *store["Items"], *farm["Items"]]:
        if stack["id"] == CABBAGE:
            assert stack["components"] == ingredient["components"]
    print(f"HARVEST18 SAVE PASS meal={uid(meal['Order'])} lot={uid(stock['Id'])} date={date(ingredient)}"
          f" private={private} free={count(account, CABBAGE)} counter=3 farm=11 town=65 till=6 carry=2000")


if __name__ == "__main__":
    if not __debug__ or len(sys.argv) != 2 or not re.fullmatch(r"\d{8}-\d{6}-[a-f0-9]{4}", sys.argv[1]):
        raise SystemExit("Use without -O, with one stand queue job id")
    verify(Path.home() / ".cache/tfc-plans/stand-queue" / sys.argv[1] / "world")

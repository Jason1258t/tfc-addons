#!/usr/bin/env python3
"""Read-only snapshot and declaration check. No Minecraft startup or Java compilation."""
import argparse
import hashlib
import json
from pathlib import Path
import re
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
JAVA = HERE.parents[1] / "src/main/java/frontier"


def check(ok, message):
    if not ok:
        raise SystemExit(f"FAIL {message}")


def declarations():
    source = (JAVA / "StorageCatalog.java").read_text(encoding="utf-8")
    groups = dict(re.findall(r'private static final String (\w+)="([^"]+)";', source))
    rows = re.findall(r'^\s*([A-Z_]+)\("([^"]+)", "([^"]+)", "([^"]+)", "([^"]+)", '
                      r'Stage\.([A-Z_]+),\s*"([^"]+)"\)[,;]', source, re.M)
    stages = dict(re.findall(r'([A-Z_]+)\("(I{1,3} · [^"]+)"\)', source))
    limits = (60, 60, 60, 60, 48, 150)
    longest = [0] * len(limits)
    for key, title, kind, product, cooling, stage, hint in rows:
        if key in {"VESSEL", "BARREL", "KEG"}:
            hint = "Сейчас запечатано. " + hint
        for i, value in enumerate((title, kind, product, cooling, stages[stage], hint)):
            check(0 < len(value) <= limits[i], f"{key} field {i} length {len(value)}")
            longest[i] = max(longest[i], len(value))
    survey = (JAVA / "StorageSurvey.java").read_text(encoding="utf-8")
    for field, text in re.findall(r'\b(kind|hint)="([^"]+)"', survey):
        i = 1 if field == "kind" else 5
        check(len(text) <= limits[i], f"oversized {field}")
        longest[i] = max(longest[i], len(text))
    ids = {}
    body = source.split("var ids=new HashMap<String,StorageCatalog>();")[1].split("return Map.copyOf(ids);")[0]
    for line in body.strip().splitlines():
        if not line.strip():
            continue
        row = re.fullmatch(r'\s*(add|variants)\(ids,([A-Z_]+),(.+)\);', line)
        check(row, f"unparsed declaration: {line}")
        op, key, values = row.groups()
        if op == "variants":
            pattern, group = values.rsplit(",", 1)
            names = [json.loads(pattern) % word for word in groups[group].split(" ")]
        else:
            names = json.loads("[" + values + "]")
        for name in names:
            check(name not in ids, f"duplicate {name}")
            check(re.fullmatch(r"[a-z0-9_.-]+:[a-z0-9_./-]+", name), f"invalid ID {name}")
            ids[name] = key
    check(set(ids.values()) == {row[0] for row in rows}, "unmatched card")
    print(f"cards={len(rows)} max(name/kind/resource/cooling/stage/hint)={longest} maxId={max(map(len, ids))}")
    return ids


def verify_files(ids, mods, client):
    checked = set()
    hashes = (HERE / "snapshot.tsv").read_text().splitlines()
    for line in hashes:
        mod, count, digest, filename = line.split("\t")
        path = client if mod == "minecraft" else mods / filename
        h = hashlib.sha256()
        with path.open("rb") as stream:
            for chunk in iter(lambda: stream.read(1024 * 1024), b""):
                h.update(chunk)
        check(h.hexdigest() == digest, f"snapshot changed: {filename}")
        names = {name for name in ids if name.startswith(mod + ":")}
        check(len(names) == int(count), f"{mod} count {len(names)} expected {count}")
        with ZipFile(path) as jar:
            for name in sorted(names):
                state = f"assets/{mod}/blockstates/{name.split(':')[1]}.json"
                if mod == "afc" and state not in jar.NameToInfo:
                    state = "firmalife_compat_assets/" + state
                data = json.loads(jar.read(state))
                check("variants" in data or "multipart" in data, f"missing blockstate {name}")
                if ids[name] in {"VESSEL", "BARREL", "KEG"}:
                    for sealed in ("true", "false"):
                        check(any("sealed=" + sealed in variant for variant in data.get("variants", {})),
                              f"missing sealed={sealed} {name}")
                checked.add(name)
            if mod == "functionalstorage":
                expected = {mod + ":" + s.split("/blockstates/")[1][:-5] for s in jar.namelist()
                            if s.startswith("assets/functionalstorage/blockstates/") and s.endswith(".json")}
                check(names == expected, "drawer variants")
            if mod == "barrels_2012":
                check(not any("/blockstates/" in s for s in jar.namelist()), "new Barrels 2012 blocks")
                back = json.loads(jar.read("data/curios/tags/item/back.json"))["values"]
                check({"#tfc:barrels", "tfc:ceramic/large_vessel"} <= set(back), "Curios back tag")
            if mod == "firmalifehardcore":
                for tag in ("FoodShelf", "LargeVessel"):
                    jar.getinfo("com/yukimods/firmalifehardcore/mixin/" + tag + "BlockEntityMixin.class")
            if mod == "tfcsbu":
                jar.getinfo("net/vvxzv/tfcsbu/common/item/upgrade/fridge/FridgeUpgradeLogic.class")
        print(f"{mod} {len(names)}")
    check(set(ids) == checked, f"unchecked ids: {set(ids)-checked}")
    print(f"PASS jars={len(hashes)} blockstates={len(checked)}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mods", type=Path, default=Path.home() / ".cache/tfc-plans/pack/mods")
    parser.add_argument("--client", type=Path, default=Path.home() /
                        ".gradle/caches/neoformruntime/artifacts/minecraft_1.21.1_client.jar")
    args = parser.parse_args()
    ids = declarations()
    examples = {
        "minecraft:barrel": "CASK", "tfc:wood/barrel/oak": "BARREL",
        "tfc:ceramic/large_vessel/blue": "VESSEL", "tfc:wood/shelf/oak": "SHELF",
        "firmalife:wood/food_shelf/oak": "FOOD", "afc:wood/keg_sub/teak": "KEG_PART",
        "functionalstorage:storage_controller": "CONTROLLER",
        "functionalstorage:framed_controller_extension": "EXTENSION",
        "functionalstorage:ender_drawer": "ENDER", "functionalstorage:framed_fluid_4": "FLUID_DRAWER",
        "functionalstorage:oak_4": "DRAWER", "create:item_vault": "VAULT", "create:fluid_tank": "TANK",
        "better_fluids:iron_tank_quarter": "QUARTER", "better_fluids:fluid_tap": "TAP",
        "cold_sweat:icebox": "ICEBOX", "destroy:cooler": "COOLER", "tfcsbu:steel_backpack": "BAG",
        "destroy_extras:gas_tank_controller_large": "GAS_CORE",
    }
    for name, card in examples.items():
        check(ids.get(name) == card, f"{name} expected {card}")
    for name in ("create:creative_fluid_tank", "create:creative_crate", "other:item_vault",
                 "better_fluids:iron_tank_fake", "better_fluids:aluminum_cladding",
                 "barrels_2012:barrel", "tfcsbu:fridge_upgrade", "tfc:ceramic/vessel",
                 "functionalstorage:oak_3", "firmalife:wood/food_shelf/unknown", "minecraft:air"):
        check(name not in ids, f"unexpected match {name}")
    verify_files(ids, args.mods, args.client)


if __name__ == "__main__":
    main()

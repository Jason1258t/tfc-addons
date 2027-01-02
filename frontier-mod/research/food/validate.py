"""Offline cross-checks, optionally against a complete pack and a new probe log."""

import argparse
import json
import re
import sys
import zipfile
from pathlib import Path

sys.dont_write_bytecode = True
from snapshot import snapshot

ROOT = Path(__file__).resolve().parent


def require(condition, message):
    if not condition:
        raise ValueError(message)


def read_json(path):
    return json.loads((ROOT / path).read_text(encoding="utf-8"))


def verify_graph(data, op):
    require(data["base"] == "350b1435cd6cd51dcc6384da373c61f942c9cabd", "baseline")
    require(data["frontierSha256"] in (ROOT / "../../reports/baseline.md").read_text(), "baseline SHA")
    require(len(op) == len(data["operations"]), "duplicate operation")
    require(
        set(op)
        == {
            "seed",
            "plant",
            "grow",
            "harvest",
            "equip",
            "cook",
            "serve",
            "care",
            "milk",
            "rennet",
            "cloth",
            "coagulate",
            "strain",
            "form",
            "age",
            "slice",
        },
        "missing step",
    )
    require(data["npcVerified"] is False and data["stand"]["foodTest"] == "pending", "unexpected acceptance")
    for step in op.values():
        require(
            step["sources"] and step["evidence"] and set(step["mods"]) <= data["versions"].keys(), step["id"]
        )
    crops = data["crops"]
    require(len({c["family"] for c in crops.values()}) == 2, "families")
    soup = op["cook"]
    require(set(soup["inputs"]) == {c["food"] for c in crops.values()}, "non-local ingredients")
    n = sum(soup["inputs"].values())
    require(n == 3 and n // 2 + 1 == soup["servings"] == 2, "dynamic soup")
    milk, first, second, last = (op[k] for k in ("milk", "coagulate", "strain", "form"))
    require(
        milk["fluid"] == first["fluid"]
        and milk["mb"] * milk["times"] == first["mb"] * first["times"] == 4000,
        "milk",
    )
    require(
        first["outFluid"] == second["fluid"]
        and first["outMB"] * first["times"] == second["mb"] * second["times"],
        "curdled milk",
    )
    require(first["count"] * first["times"] == 2 and first["item"] == op["rennet"]["item"], "rennet")
    require(
        op["cloth"]["output"] == second["item"]
        and op["cloth"]["yield"] - second["count"] * second["times"] == 4,
        "cloth reserve",
    )
    require(second["outMB"] * second["times"] == 4000 and second["outFluid"] == "firmalife:whey", "whey")
    require(
        second["output"] == last["item"]
        and second["yield"] * second["times"] - last["count"] * last["times"] == 1,
        "curd reserve",
    )
    require(last["chargeMB"] - last["mb"] * last["times"] == 250, "salt water remainder")
    age = op["age"]
    require(
        (age["daysExclusive"] + 1) * age["ticksPerDay"] == 696000
        and age["count"] - op["slice"]["perUse"] == op["slice"]["remainingAfterFirst"],
        "aging/cut",
    )
    cases = {case["case"]: case for case in data["negative"]}
    require(
        len(data["negative"]) == 5 and set(cases) == {"season", "fuel", "rot", "container", "knife"},
        "negative matrix",
    )
    require(
        cases["container"]["empty"] == "tfc:ceramic/bowl" and cases["knife"]["held"] == "minecraft:stick",
        "negative fixtures",
    )
    require(cases["season"]["temperature"] == 28 and cases["season"]["hydration"] == 40, "climate fixture")
    require(all(cases["season"]["temperature"] > c["temperature"][1] for c in crops.values()), "season")
    require(cases["fuel"]["logs"] == 0 and cases["rot"]["rotten"] in soup["inputs"], "fuel/rot")
    require(
        cases["container"]["empty"] != milk["container"] and cases["knife"]["held"] != op["slice"]["tool"],
        "wrong tool",
    )


def verify_sources(root, recorded, data, op):
    config = (root / "config/tfc-server.toml").read_text()
    require(
        re.search(r"^\s*enableTimeStopWhenServerEmpty\s*=\s*true", config, re.MULTILINE), "empty server clock"
    )
    for month in ('wildCropMaturityStartMonth = "JUNE"', 'wildCropMaturityEndMonth = "OCTOBER"'):
        require(month in config, "wild crop season")
    require(snapshot(root) == recorded, "pack fingerprint changed, compare snapshot.py output")
    mods = root / "mods"
    with (
        zipfile.ZipFile(next(mods.glob("TerraFirmaCraft-*.jar"))) as tfc,
        zipfile.ZipFile(next(mods.glob("Firmalife-*.jar"))) as fl,
    ):

        def resource(z, path):
            return json.loads(z.read("data/" + path + ".json"))

        for name, c in data["crops"].items():
            climate = resource(tfc, "tfc/tfc/climate_range/crop/" + name)
            for key in ["hydration", "temperature"]:
                require([climate[k + "_" + key] for k in ("min", "max")] == c[key], name + key)
            require(resource(tfc, "tfc/tfc/food/" + name)["decay_modifier"] == c["decay"], name + " decay")
            for kind in ("wild_crop", "crop"):
                pools = resource(tfc, f"tfc/loot_table/blocks/{kind}/{name}")["pools"]
                entry = pools[0]["entries"][0]
                prop = entry["conditions"][0]["properties"]
                expected = {"age": str(c["age"])} if kind == "crop" else {"mature": "true"}
                require(
                    prop == expected
                    and entry["name"] == c["food"]
                    and pools[1]["entries"][0]["name"] == c["seed"],
                    name + kind,
                )
        for k in ["milk_vinegar", "curdled_milk", "food/cheese"]:
            require(
                resource(fl, "tfc/recipe/barrel/" + k)["neoforge:conditions"] == [{"type": "neoforge:false"}],
                k,
            )
        require(
            op["rennet"]["example"] in resource(fl, "firmalife/tags/entity_type/drops_more_rennet")["values"],
            "sheep",
        )
        require(
            resource(fl, "firmalife/loot_modifiers/more_rennet")["item"]
            == {"id": op["rennet"]["item"], "count": op["rennet"]["declaredCount"]},
            "rennet loot",
        )
        with zipfile.ZipFile(next(mods.glob("firmalifehardcore-*.jar"))) as hc:
            require(
                op["form"]["output"]
                in resource(hc, "firmalifehardcore/tags/block/cellar_receivers")["values"],
                "receiver",
            )
        fuel = resource(tfc, "tfc/tfc/fuel/oak_logs")
        require(
            (fuel["duration"], fuel["temperature"])
            == (op["cook"]["burnTicks"], op["cook"]["burnTemperature"]),
            "oak",
        )
    classes = read_json("evidence/mcp.json")
    for jar in {info["jar"] for info in classes.values()}:
        with zipfile.ZipFile(mods / jar) as z:
            for cl, info in classes.items():
                if info["jar"] == jar:
                    z.getinfo(cl.replace(".", "/") + ".class")
    for name, pairs in [
        (
            "tfc",
            {
                "cowAdulthoodDays": op["care"]["days"],
                "cowUses": op["care"]["usesConfig"],
                "cowProduceTicks": op["milk"]["cooldownTicks"],
                "cowMinProduceFamiliarity": op["milk"]["familiarityExclusive"],
                "cropGrowthModifier": op["grow"]["growthModifier"],
                "cropExpiryModifier": op["grow"]["expiryModifier"],
                "woodenBucketCapacity": op["milk"]["mb"],
                "barrelCapacity": 10000,
                "foodDecayStackTicks": 144000,
                "foodDecayModifier": 1.0,
            },
        ),
        ("firmalife", {"cheeseAgedDays": op["age"]["daysExclusive"], "cheeseVintageDays": 112}),
        (
            "firmalifehardcore",
            {
                "tier1": op["age"]["effectiveMaxC"],
                "tier2": 8,
                "tier3": 0,
                "maxHorizontalSpan": 24,
                "maxVerticalSpan": 8,
            },
        ),
    ]:
        body = (root / "config" / (name + "-server.toml")).read_text()
        for key, value in pairs.items():
            match = re.search(r"^\s*" + key + r"\s*=\s*([0-9.]+)", body, re.MULTILINE)
            require(match and float(match[1]) == value, key)


def verify_timers(log, op):
    lines = log.splitlines()
    soup = op["cook"]
    finish = f"tick={soup['outputTick']} temperature={soup['burnTemperature']}.0 progress=0 output="
    servings = soup["servings"]
    full = finish + f"SoupOutput[stack={servings} {soup['output']}]"
    require(full in lines and finish + "null" in lines, "pot finish and empty")
    end = lines.index(finish + "null")
    start = lines.index(full)
    require(lines[start + 1] == "after {inventory:{Items:[],Size:9},tank:{}}", "empty inputs and water")
    served = [line for line in lines[start:end] if line.startswith("served ")]
    bowl = op["serve"]["container"]
    require(len(served) == servings and log.count(f"use {bowl} CONSUME") == servings, "two servings")
    for line in served:
        require(line.endswith('count:1,id:"' + soup["output"] + '"}'), "soup item")
        require(
            '"tfc:bowl":{count:1,id:"' + bowl + '"}' in line and '"tfc:ingredients":[' in line, "soup bowl"
        )
        require(f"decay_modifier:{soup['decay']}f" in line and "vegetables:3.0f" in line, "soup data")
        for item, count in soup["inputs"].items():
            require(line.count(f'count:1,id:"{item}"') == count, item)
    require(log.count("finishUsingItem 0 minecraft:air inventory=[]") == servings, "direct finish control")
    samples = {}
    for line in lines:
        match = re.match(r"sealed tick=(\d+) tfc=(\d+) ", line)
        if match:
            tick, clock = map(int, match.groups())
            require("sealed=true" in line and "excess:[]" in line, "seal")
            samples[tick] = (clock, line)
    strain = op["strain"]
    elapsed = strain["elapsedTicks"]
    require(
        elapsed == strain["duration"] + 1 and set(samples) == {1, elapsed, elapsed + 1, 1020}, "barrel timing"
    )
    for tick, (clock, line) in samples.items():
        require(clock - samples[1][0] == tick - 1, "TFC tick delta")
        if tick <= elapsed:
            require(
                'count:4,id:"firmalife:cheesecloth"' in line and 'amount:4000,id:"tfc:curdled_milk"' in line,
                "before timer",
            )
        else:
            require(
                'count:4,id:"firmalife:food/milk_curd"' in line
                and 'amount:4000,id:"firmalife:whey"' in line
                and "cheesecloth" not in line,
                "after timer",
            )


def verify_log(path, op):
    log = path.read_text()
    recipes = {}
    for line in log.splitlines():
        key, _, body = line.partition(" ")
        if key.startswith(("tfc:", "firmalife:")):
            recipes[key] = None if body == "absent" else json.loads(body)
    for step in op.values():
        for key in step.get("recipes", []):
            require(recipes.get(key), key + " missing from manager")
    require("recipes 21507" in log, "manager count")
    for k in ["milk_vinegar", "curdled_milk", "food/cheese"]:
        require(recipes["tfc:barrel/" + k] is None, k)
    s = op["cook"]
    r = recipes[s["recipes"][0]]
    require(
        r["type"] == "tfc:pot_soup" and r["fluid_ingredient"] == {"fluid": s["fluid"], "amount": s["minMB"]},
        "water",
    )
    require(r["temperature"] == s["temperatureExclusive"] and r["duration"] == s["duration"], "heat")
    require(
        r["ingredients"]
        == [{"type": "tfc:and", "children": [{"tag": "tfc:usable_in_soup"}, {"type": "tfc:not_rotten"}]}] * 3,
        "ingredients",
    )
    for k in ("coagulate", "strain", "form"):
        step = op[k]
        r = recipes[step["recipes"][0]]
        require(r["type"] == "tfc:barrel_sealed" and r["duration"] == step["duration"], k + " duration")
        require(r["input_fluid"] == {"fluid": step["fluid"], "amount": step["mb"]}, k + " fluid")
        inp = r["input_item"]
        require(inp["count"] == step["count"], k + " count")
        if k == "form":
            require(inp["children"] == [{"item": step["item"]}, {"type": "tfc:not_rotten"}], k + " freshness")
        else:
            require(inp["item"] == step["item"], k + " item")
        if "outFluid" in step:
            require(r["output_fluid"] == {"id": step["outFluid"], "amount": step["outMB"]}, k + " output")
        if "output" in step:
            require(r["output_item"] == {"id": step["output"], "count": step["yield"]}, k + " item output")
    for marker in [
        "above=Block{tfc:crop/carrot}[age=0]",
        "above=Block{tfc:crop/cabbage}[age=0]",
        "tfc:ceramic/bowl PASS cd=0 uses=0",
        "tfc:wooden_bucket CONSUME cd=24000 uses=1",
        'amount:1000,id:"minecraft:milk"',
        "PASS cd=24000 uses=1",
        'amount:4000,id:"tfc:curdled_milk"',
        'count:4,id:"firmalife:food/milk_curd"',
        'amount:4000,id:"firmalife:whey"',
        'amount:250,id:"tfc:salt_water"',
        'count:1,id:"firmalife:gouda_wheel"',
        "use minecraft:stick FAIL",
        "age=fresh,aging=false,count=4",
        "age=fresh,aging=false,count=3",
        "rotten matches=false",
        "fresh matches=true hot300=false hot301=true noFuelLight=false",
    ]:
        require(marker in log, marker)
    require(
        not any(k in log for k in ("ERROR ", "TIMEOUT", "ignition failed", "fallback", "Exception")),
        "probe incomplete",
    )
    require(recipes["firmalife:crafting/climate_station"] is None, "climate station")
    require(
        recipes["firmalife:crafting/cheesecloth"]["result"]
        == {"id": op["cloth"]["output"], "count": op["cloth"]["yield"]},
        "cloth",
    )
    for marker in [
        'pour CONSUME hand={count:1,id:"tfc:wooden_bucket"}',
        "use tfc:ceramic/pot CONSUME",
        "selected tfc:pot/soup_3",
        "tick=41 temperature=0.0 progress=0 output=null",
        "fuel rest=0 minecraft:air",
        'Slot:0,count:1,id:"tfc:wood/log/oak"',
        "light=true",
        "cellar Block{firmalife:gouda_wheel}[age=fresh,aging=true,count=4",
        'traits:["firmalife:fresh"]',
        'count:1,id:"firmalife:food/gouda"',
    ]:
        require(marker in log, marker)
    for crop in ("carrot", "cabbage"):
        require(
            any(
                line.startswith("climate " + crop + " ") and line.endswith("valid27=true valid28=false")
                for line in log.splitlines()
            ),
            "climate " + crop,
        )
    require("presence simulated=true" in log, "calendar fixture")
    cold = (ROOT / "evidence/first.txt").read_text()
    idle = (ROOT / "evidence/empty.txt").read_text()
    require("fuel rest=1 tfc:wood/log/oak light=false" in cold and "TIMEOUT" in cold, "slot control")
    require(
        "tick=2600 temperature=728.0 progress=-99 output=null" in idle and "TIMEOUT" in idle,
        "empty server control",
    )
    require(log.count("matches=true\nresult ") == 3, "barrel assembly")
    require(log.count("use tfc:stone/hoe/igneous_extrusive CONSUME damage=1") == 2, "hoe")
    require("use tfc:stone/knife/igneous_extrusive CONSUME damage=0" in log, "knife")
    require('repeat PASS cd=24000 uses=1 held={count:1,id:"tfc:wooden_bucket"}' in log, "repeat")
    require('creation_date:-4L}},count:1,id:"tfc:food/cabbage"' in log, "rotten cabbage")
    require(
        any(
            line.startswith("pour CONSUME") and 'amount:1000,id:"minecraft:milk"' in line
            for line in log.splitlines()
        ),
        "barrel milk",
    )
    verify_timers(log, op)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--pack", type=Path)
    parser.add_argument("--log", type=Path, default=ROOT / "evidence/observations.txt")
    args = parser.parse_args()
    data = read_json("operations.json")
    op = {s["id"]: s for s in data["operations"]}
    verify_graph(data, op)
    print("PASS operation graph, quantities, five negative cases (specification)")
    if args.pack:
        verify_sources(args.pack, read_json(data["profile"]), data, op)
        print("PASS snapshot, class paths, JAR resources and config")
    recorded = read_json(data["profile"])
    require(recorded["snapshot"] == data["local"]["snapshot"], "local snapshot")
    baseline = (ROOT / "evidence/baseline-seed.txt").read_text()
    require("kept 21511" in baseline, "baseline count")
    for jar in recorded["jars"]:
        if jar.startswith(
            (
                "TerraFirmaCraft-",
                "Firmalife-",
                "firmalifehardcore-",
                "TFC-Real-World-",
                "tfcr-fixes-",
                "kubejs",
            )
        ):
            require(jar in baseline and jar in (ROOT / data["local"]["startup"]).read_text(), jar)
    for recipe in (
        "tfc:barrel/milk_vinegar",
        "tfc:barrel/curdled_milk",
        "tfc:barrel/food/cheese",
        "firmalife:crafting/climate_station",
    ):
        require("Skipping recipe " + recipe + "," in baseline, recipe)
    print("PASS baseline archive comparison (JAR names and skipped IDs only)")
    startup = args.log.with_name(args.log.name.replace("observations.txt", "startup.txt"))
    if startup != args.log:
        for marker in (
            "Loaded 21510 recipes",
            "kept 21507",
            "interior=26 cellarReceivers=1",
            "All dimensions are saved",
        ):
            require(marker in startup.read_text(), marker)
    verify_log(args.log, op)
    print("PASS local probe evidence. No stand or NPC acceptance.")

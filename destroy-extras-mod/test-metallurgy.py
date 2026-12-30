"""Regenerate M13 in isolation so optional mod conditions survive the next generation."""
import json
from pathlib import Path
import shutil
import subprocess
import sys
from tempfile import TemporaryDirectory

addon = Path(__file__).resolve().parent
resources = Path("src/main/resources")
recipes = resources / "data/destroy_extras/recipe/metallurgy"

with TemporaryDirectory() as tmp:
    root = Path(tmp)
    (root / "art").mkdir()
    script = shutil.copy(addon / "art/generate_metallurgy.py", root / "art")
    lang = root / resources / "assets/destroy_extras/lang"
    lang.mkdir(parents=True)
    for locale in ("en_us", "ru_ru"):
        (lang / f"{locale}.json").write_text("{}")
    subprocess.run([sys.executable, script], cwd=root, check=True)
    generated = root / recipes
    digest = json.loads((generated / "bayer_digest.json").read_text())
    if {"type": "neoforge:mod_loaded", "modid": "tfc_ie_addon"} not in digest.get("neoforge:conditions", []):
        sys.exit("bayer_digest must require TFC-IE Crossover")
    def read(name):
        return json.loads((generated / f"{name}.json").read_text())

    normal = read("bayer_precipitation")
    seeded = read("bayer_precipitation_seeded")
    wash = read("red_mud_washing")["results"][1]
    feed = digest["results"][1]
    assert seeded["priority"] > normal["priority"]
    assert seeded["processing_time"] < normal["processing_time"]
    assert seeded["catalyst"] == normal["results"][0]["id"]
    for variant in (normal, seeded):
        assert variant["ingredients"] == [{
            "type": "neoforge:components", "fluids": [feed["id"]], "strict": True,
            "amount": feed["amount"], "components": feed["components"],
        }]
        recycle = variant["results"][1]
        assert recycle["components"] == wash["components"] != feed["components"]
        assert recycle["amount"] + wash["amount"] <= digest["ingredients"][1]["amount"]
    assert read("hall_heroult")["results"][0]["amount"] * 20 == 100
    # Yield is attached only to individual, non-recyclable ore IDs.
    grades = {"small": 10, "poor": 10, "normal": 20, "rich": 30}
    assert sorted(p.stem for p in generated.glob("bayer_digest*.json")) == sorted(
        ["bayer_digest"] + ["bayer_digest_" + g for g in grades])
    assert digest["ingredients"][0] == {"item": "tfc_ie_addon:powder/bauxite"}
    assert digest["ingredients"][1]["amount"] == feed["amount"] == 250
    unit = read("hall_heroult")["results"][0]["amount"]
    for grade, direct in grades.items():
        ore = read("bayer_digest_" + grade)
        batches = (direct + 5) // unit
        volume = 250 * batches
        assert ore == {**digest,
            "ingredients": [{"item": f"tfc_ie_addon:ore/{grade}_bauxite"},
                            {**digest["ingredients"][1], "amount": volume}],
            "results": [{**digest["results"][0], "count": batches}, {**feed, "amount": volume}],
            "processing_time": 300 * batches}
        assert batches * unit == direct + 5
        assert batches * (seeded["results"][1]["amount"] + wash["amount"]) == volume
        assert normal["results"][1]["amount"] - seeded["results"][1]["amount"] == -25
    for recipe in generated.glob("*.json"):
        if recipe.read_bytes() != (addon / recipes / recipe.name).read_bytes():
            sys.exit(f"Generated recipe differs from {recipe.name}")

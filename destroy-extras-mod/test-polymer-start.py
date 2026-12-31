"""Проверка игровой цены и раздельных выходов. Не заменяет серверный industrybatch."""
import json
from pathlib import Path

RECIPES = Path(__file__).parent / "src/main/resources/data/destroy_extras/recipe"


def recipe(path):
    return json.loads((RECIPES / (path + ".json")).read_text())


def quantities(stack):
    component = stack["components"]["destroy:mixture"]
    assert stack["id"] == "destroy:mixture" and not component.get("Results")
    contents = component["Contents"]
    result = {part["Molecule"]: part["Concentration"] * stack["amount"] for part in contents}
    assert len(result) == len(contents) and all(v > 0 for v in result.values())
    return result


batch = recipe("industry/polymer_start")
assert batch["type"] == "destroy_extras:metallurgy"
assert (batch["voltage"], batch["current"], batch["processing_time"]) == (600, 8, 300)
carbide, dust, main, north = batch["ingredients"]
assert carbide == {"item": recipe("industry/calcium_carbide")["results"][0]["id"]}
assert dust == {"item": "tfc:powder/saltpeter"}
assert north == {"type": "neoforge:single", "fluid": "minecraft:water", "amount": 250}
assert main == {"type": "destroy:mixture_with_molecule", "molecule": "destroy:ethene",
                "min_concentration": .18, "max_concentration": .20, "amount": 100}
feed = recipe("separation/crude_oil")["outputs"][4]
gas = quantities(feed)
assert feed["amount"] == 1000 and "destroy:aibn" not in gas
assert main["min_concentration"] <= gas[main["molecule"]] / feed["amount"] <= main["max_concentration"]
east, south = batch["results"]
assert (east["amount"], south["amount"]) == (250, 100)
assert quantities(east) == {"destroy:water": 13875, "destroy:aibn": 1}
assert quantities(south) == {"destroy:ethene": 10}
assert quantities(south)["destroy:ethene"] < main["amount"] * main["min_concentration"]
for output in batch["results"]:
    assert output["id"] != north["fluid"]
    assert quantities(output).get(main["molecule"], 0) / output["amount"] < main["min_concentration"]

processor = [json.loads(p.read_bytes()) for p in RECIPES.rglob("*.json")]
processor = [r for r in processor if r["type"] == batch["type"]]
assert len(processor) == 29 and sum("neoforge:conditions" not in r for r in processor) == 24
for other in processor:
    if other == batch:
        continue
    for result in other["results"]:
        if result.get("id") == "destroy:mixture":
            assert "destroy:aibn" not in quantities(result)
    assert carbide not in other["ingredients"] and dust not in other["ingredients"]
print("M13 29/24, 1000-100=900, ethene >=18 -> 10, AIBN 0 -> 1, два выхода без прямого возврата")

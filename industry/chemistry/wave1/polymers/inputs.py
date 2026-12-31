"""Verify the frozen column boundary without resubmitting RUN-20 or touching its world."""
import hashlib
import json
from pathlib import Path
import zipfile

CACHE = Path.home() / ".cache/tfc-plans"
RUN = CACHE / "stand-queue/20261230-085106-47c9"
PACK = CACHE / "pack"
DATA = PACK / "kubejs/data"
M9 = DATA / "tfc-plans-7IHNTyYMc046lNeC0anS.zip"
CREATE = PACK / "kubejs/server_scripts/recipes/create/create.js"


def expect(condition, message):
    if not condition:
        raise ValueError(message)


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def read_zip(path, member):
    with zipfile.ZipFile(path) as z:
        return json.loads(z.read(member))


def check_snapshot():
    snapshot = json.loads((RUN / "run-inputs.json").read_bytes())["snapshot"]
    expect(snapshot["id"] == "20261117-180033-6dff" and snapshot["sha256"] ==
           "283e8d5ce472bfddc661acf3f578a41609c4e33fc132500b810df41dc1fe3029", "snapshot")
    files = {f["path"]: f["sha256"] for f in snapshot["manifest"]["files"]}
    for path in [M9, CREATE, DATA / "tfc-plans-tcegd3kspq62oHuM3YmF.zip",
                 DATA / "tfc-plans-yyMKqD6lIHRQreNWHw6q.zip", *(
                     PACK / "mods" / (name + ".jar") for name in (
                         "destroy-1.21.1-0.4.6-eligibbs", "create-1.21.1-6.0.10",
                         "afc-2.1.3-1.21.1", "electroenergetics-1.21.1-1.1.2",
                         "kubejs-neoforge-2101.7.2-build.368"))]:
        expect(sha(path) == files[str(path.relative_to(PACK))], path)
    print("RUN-20", snapshot["id"], "9 file hashes OK")


def check_column():
    log = RUN / "rcon.json"
    expect(sha(log) == "0b16a7c75afdfea6a965ed357cea90f1f708684d4af98e1613a3fbbb5f19b7c8", log)
    records = json.loads(log.read_bytes())
    for stage, amounts in (("collect", (36, 96, 56, 212, 4000)), ("finish", (36, 46, 6, 212, 4000))):
        reply, = [r["reply"] for r in records if r["command"] == "industryline " + stage]
        expect(" ".join(f"t{i}={n}" for i, n in enumerate(amounts, 1)) in reply
               and "passed=1" in reply and "n=4 feed=0" in reply, reply)
        print(stage, amounts)
    expect("mixDone=PASS" in reply and "gasoline=100" in reply, reply)
    src = Path(__file__).resolve().parents[4] / "destroy-extras-mod/src/main/resources/data"
    feeds = src / "destroy_extras/recipe/separation"
    gas = json.loads((feeds / "crude_oil.json").read_bytes())["outputs"]
    expect([4 * r["amount"] for r in gas] == [36, 96, 56, 212, 4000], "oil yields")
    expect(all(r["id"] == "destroy:mixture" for r in gas), "raw fluid")
    contents = gas[-1]["components"]["destroy:mixture"]["Contents"]
    expect(len(contents) == 4 and {v["Molecule"]: v["Concentration"] for v in contents} == {
        "destroy:butadiene": .1256684, "destroy:propene": .1256684,
        "destroy:ethene": .1885026, "destroy:methane": .0628342}, contents)
    borax = json.loads((feeds / "borax.json").read_bytes())["outputs"][0]
    expect(borax["amount"] == 500 and borax["id"] == "destroy:mixture", borax)
    parts = borax["components"]["destroy:mixture"]["Contents"]
    expect({c["Molecule"] for c in parts} == {"destroy:" + s for s in (
        "boric_acid", "tetrahydroxyborate", "sodium_ion", "hydroxide", "proton",
        "tetrahydroxy_tetraborate", "water", "chloride")}, parts)
    print("raw feeds OK")


def check_wire():
    for path in [M9, DATA / "tfc-plans-tcegd3kspq62oHuM3YmF.zip"]:
        tag = read_zip(path, "data/tfc/tags/item/insulation.json")
        members = {v["id"] if isinstance(v, dict) else v for v in tag["values"]}
        expect(not tag["replace"] and {"destroy:polyethene", "afc:rubber_bar",
               "destroy:polystyrene_butadiene"} <= members, path)
    for name, grid, wire, n in [
        ("insulated_wire", ["www", "wkw", "www"], {"tag": "c:wires/copper"}, 8),
        ("heavily_insulated_wire", ["pwp", "wkw", "pwp"], {"item": "electroenergetics:insulated_wire"}, 4),
    ]:
        r = read_zip(M9, f"data/electroenergetics/recipe/crafting/{name}.json")
        key = {"k": {"tag": "tfc:insulation"}, "w": wire}
        if n == 4:
            key["p"] = {"item": "minecraft:paper"}
        expect(r["type"] == "minecraft:crafting_shaped" and r["pattern"] == grid and r["key"] == key
               and r["result"] == {"id": "electroenergetics:" + name, "count": n}, r)
        print("ZIP", name, grid, n)


if __name__ == "__main__":
    check_snapshot()
    check_column()
    check_wire()

"""Prepare the single-file KubeJS overlay in a fresh directory, without editing the pack."""
import argparse
from pathlib import Path
import subprocess
from inputs import CREATE, M9, PACK, check_snapshot, expect, read_zip, sha

OLD = """  event
    .shaped('create:hose_pulley', [' a ', 'bbb', ' c '], {
      a: 'create:copper_casing',
      b: 'afc:rubber_bar',
      c: 'create:copper_sheet',
    })
    .id('create:crafting/kinetics/hose_pulley');

  pressing('create:belt_connector', 'afc:rubber_bar').id('create:pressing/belt_connector');"""
NEW = """  // 7IHN supplies both recipes via #tfc:rubber. Also suppress the original Create IDs.
  event.remove({ id: 'create:crafting/kinetics/hose_pulley' });
  event.remove({ id: 'create:pressing/belt_connector' });"""
AFC = "afc:rubber_bar"
SBR = "destroy:polystyrene_butadiene"


def check_recipes():
    tag = read_zip(M9, "data/tfc/tags/item/rubber.json")
    expect(tag == {"replace": False, "values": [{"id": AFC, "required": False}, SBR]}, tag)
    press = read_zip(M9, "data/tfc_plans/recipe/create/belt_connector_pressing_rubber.json")
    expect(press == {"type": "create:pressing", "ingredients": [{"tag": "tfc:rubber"}],
                     "results": [{"id": "create:belt_connector"}]}, press)
    hose = read_zip(M9, "data/tfc_plans/recipe/create/hose_pulley_rubber.json")
    expect(hose["type"] == "minecraft:crafting_shaped" and hose["pattern"] == [" a ", "bbb", " c "]
           and hose["key"] == {"a": {"item": "create:copper_casing"}, "b": {"tag": "tfc:rubber"},
                               "c": {"item": "create:copper_sheet"}}
           and hose["result"] == {"id": "create:hose_pulley", "count": 1}, hose)
    manual = read_zip(M9, "data/create/recipe/crafting/kinetics/belt_connector.json")
    expect(manual["pattern"] == ["DDD", "DDD"] and manual["key"] == {"D": {"tag": "tfc:rubber"}}
           and manual["result"] == {"id": "create:belt_connector", "count": 1}, manual)


def candidate(source):
    check_recipes()
    expect(source.count(OLD) == 1, "unexpected AFC definitions")
    result = source.replace(OLD, NEW)
    for recipe in ("create:pressing/belt_connector", "create:crafting/kinetics/hose_pulley"):
        expect(result.count(recipe) == 1 and ".id('" + recipe + "')" not in result, recipe)
    for line in ("compacting([Fluid.of('afc:latex', 200), 'create:cardboard'], 'create:pulp')",
                 "mixing('afc:rubber_bar', ['tfc:powder/sulfur', Fluid.of('afc:latex', 200)])",
                 ".id('create:mixing/rubber_bar')", ".id('create:crafting/kinetics/elevator_pulley')"):
        expect(result.count(line) == 1, line)
    expect(result.replace(NEW, OLD) == source, "non-reversible patch")
    subprocess.run(["node", "--check"], input=result, text=True, check=True)
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, help="new, separate overlay root (optional)")
    out = parser.parse_args().out
    check_snapshot()
    expect(sha(CREATE) == "9df593bc75cfcb5ca8db8f797c5a6992617b17cce335094d480331d751f02e5d", CREATE)
    source = CREATE.read_bytes().decode()
    result = candidate(source)
    for bad in (source + OLD, result):
        try:
            candidate(bad)
        except ValueError:
            continue
        raise AssertionError("ambiguous or already patched input accepted")
    print("7IHN tag, press, manual, hose, AFC sources, reverse, node --check and two refusals OK")
    if out:
        expect(not out.resolve().is_relative_to(PACK.resolve()), "refusing pack directory")
        out.mkdir(parents=True, exist_ok=False)
        path = out / CREATE.relative_to(PACK)
        path.parent.mkdir(parents=True)
        with path.open("xb") as f:
            f.write(result.encode())
        print(sha(path), path)

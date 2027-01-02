"""Проверка последовательности, границы stop/load и итогов industrypcb."""
from pathlib import Path
import json
import re
import sys


def require(condition, label):
    if not condition:
        raise SystemExit('PCB FAIL ' + label)


def phase(root, name, commands):
    text = (root / f'{name}-results.txt').read_text(encoding="utf-8")
    require("PCB ERROR" not in text, name)
    require(re.findall(r"^PCB END (\w+) passed=1$", text, re.M) == commands.split(), name + ' commands')
    return text


def checkpoint(text):
    match = re.search(
        r"^PCB tick=(\d+) stageIndex=6\nPCB M2 [^\n]+\nPCB UV [^\n]+\n"
        r"PCB BASIC status=running run=IRON progress=(\d+) batches=0 a=100 b=400 output=0 gas=0 iron=2 ", text, re.M)
    require(match, 'missing checkpoint')
    return tuple(map(int, match.groups()))


def measurement(text, expression):
    matches = re.findall("^PCB " + expression, text, re.M)
    require(len(matches) == 1, f"expected one measurement for {expression}, got {len(matches)}")
    return matches[0]


def check_cases(name, columns, rows):
    path = Path(__file__).parent / "src/devtest/fixtures/pcb" / (name + ".json")
    expected = json.loads(path.read_text(encoding="utf-8"))
    require(expected["columns"] == columns.split(), name + " columns")
    require(len(expected["cases"]) == len(rows), name + " rows")
    for reference, observed in zip(expected["cases"], rows):
        require(reference == observed, f"{name} expected {reference}, observed {observed}")


def check_reactors(seed, loaded):
    # До отбора размер партии известен из загруженного рецепта. Здесь восстанавливаем
    # его из остатков и фактически распознанных проб, проверяя каждую позицию отдельно.
    final = loaded.split("> industrypcb result\n")[-1]
    h, cl, alkali = map(int, measurement(
        final, r"M2 batches=1 progress=0 raw=0 mix=0 gases=(\d+)/(\d+) catholyte=(\d+) membrane=63$"))
    feed = []
    for key, name, left in [("H2", "hydrogen", h), ("Cl2", "chlorine", cl)]:
        fluid = "destroy_extras:" + name
        sample = int(measurement(seed, rf"identified={fluid}@(\d+) componentsPreserved=1$"))
        feed.append([key, left + sample, sample, left, fluid])
    # checkM2 в devtest проверяет FluidStack и компоненты католита по RecipeManager.
    source = Path(__file__).parent / "src/main/resources/data/destroy_extras/recipe/electrolysis/salt_water.json"
    products = json.loads(source.read_text(encoding="utf-8"))["results"]
    feed.append(["NaOH", products[2]["amount"], 0, alkali, products[2]["id"]])
    require([row[1] for row in feed] == [product["amount"] for product in products], "electrolysis recipe")
    check_cases("1242-feed", "id produced sample left fluid", feed)

    h, cl = (row[2] for row in feed[:2])
    a, b, dark_output = map(int, measurement(
        seed, r"UV without cooler status=cooler run=UV progress=0 batches=0 a=(\d+) b=(\d+) output=(\d+) gas=0 iron=0 "))
    acid, volume = measurement(seed, r"acid=(\S+)@(\d+) HCl=")
    dust, water = map(int, measurement(seed, r"iron=(\d+)xdestroy_extras:iron_dust tag=c:dusts/iron water=(\d+)$"))
    raw, mixture = measurement(loaded, r"raw (\S+)@(\d+) FeIII=")
    etchant, total = measurement(loaded, r"identified=(\S+)@(\d+) componentsPreserved=1$")
    check_cases("1242-process", "stage a b dust out fluid", [
        ["DARK", h-a, cl-b, 0, dark_output, None],
        ["UV", a, b, 0, int(volume), acid],
        ["BASIC", int(volume), water, dust, int(mixture), raw],
        ["ANALYSE", int(mixture), 0, 0, int(total), etchant],
    ])
    require(abs(float(measurement(loaded, r"side H2=(\S+)$")) - 27) < .001, "hydrogen return")
    return etchant, int(total)


def check_boards(loaded, etchant, total):
    require("PCB blocked=1 consumed=0 recoveredWater=3900" in loaded, "blocked bath")
    require(f"fresh={etchant}@{total} spent=minecraft:water@3900 " in loaded, "blocker before release")
    initial = int(measurement(loaded, rf"bath=BLOCKED_OUTPUT .* progress=0 batches=0 fresh={etchant}@(\d+) spent=empty "))
    require(initial == total, "etchant before first board")
    # Остаток заготовок и масок относится ко всей партии, включая ещё не поданную пару.
    rows = [["BLOCK", initial, 0, 2, 2, 0, 0, 0]]
    iron = copper = 0.0
    for i, stage, command in [(1, "FIRST", "second"), (2, "SECOND", "result")]:
        phase_log = loaded.split(f"> industrypcb {command}\n")[-1].split("\n> ")[0]
        fresh = measurement(phase_log, rf"bath=IDLE .* progress=0 batches={i} fresh=(\S+) spent=empty ")
        require(fresh == "empty" or fresh.startswith(etchant + "@"), stage + " fresh")
        remaining = 0 if fresh == "empty" else int(fresh.split("@")[1])
        spent = int(measurement(phase_log, r"pump=128\.0 rpm tank=destroy:mixture@(\d+) internal=empty$"))
        require(remaining + spent == total, stage + " volume")
        f0, c0, f1, c1 = map(float, measurement(
            phase_log, rf"batch={i} fresh .*? FeII=(\S+) CuII=(\S+) .*? spent .*? FeII=(\S+) CuII=(\S+) "))
        iron += f1 - f0
        copper += c1 - c0
        boards = re.findall(r"^PCB slot=\d+ id=ee_extras:l1_board row=(\d+) validated=1 topologyHash=(-?\d+)$",
                            phase_log, re.M)
        require(len(boards) == i and len({row for row, _ in boards}) == i
                and len({value for _, value in boards}) == i, stage + " board designs")
        rows.append([stage, remaining, spent, 2-i, 2-i, len(boards), iron, copper])
    check_cases("1222-pair", "stage fresh spent blanks masks boards iron2 copper2", rows)
    f, c = map(float, measurement(loaded, r"boards=2 masksUsed=2 .* waste .* FeII=(\S+) CuII=(\S+) "))
    require(abs(f - iron) < .001 and abs(c - copper) < .001, "waste tank composition")


def verify(root):
    seed = phase(root, "seed", "build feed gases uv cool iron status")
    loaded = phase(root, "loaded", "status analyse load start status second result")
    inspect = phase(root, "inspect", "inspect gas ammonia")
    require(seed.count("> tick freeze") == 1, "missing or repeated freeze")
    t, progress = checkpoint(seed.split("> tick freeze")[-1])
    u, resumed = checkpoint(loaded)
    require(0 < progress <= resumed < 100 and 0 < u-t < resumed and resumed-progress <= u-t,
            f'progress {progress} -> {resumed}, elapsed {u-t}')
    require("Saved the game" in seed and "Stopping the server" in seed, 'save and stop')
    check_boards(loaded, *check_reactors(seed, loaded))
    require("PCB boards=2 masksUsed=2 recoveredWater=3900 sideH2=27 waste destroy:mixture@500" in loaded,
            'boards and waste')
    require("PCB air=5000 nitrogen=3905 oxygen=1095 blocked=1" in loaded, 'air')
    require("ETCHING ALL PASS" in inspect, 'legacy bath')
    rotations = re.findall(r"^PCB rotation=(\w+) uv=(\w+) formed=12 restored=11 tankDrop=1 coolerDrop=1$", inspect, re.M)
    require(len(rotations) == 8 and set(rotations) == {(d, uv) for d in ('north','south','east','west')
                                                      for uv in ('true','false')}, 'orientations')
    print(f"PCB PASS progress={progress}->{resumed} dt={u-t} boards=2 waste=500 rotations=8")


if __name__ == '__main__':
    verify(Path(sys.argv[1]))

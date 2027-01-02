"""Проверка сохранения игровых количеств Fe/Cu. Код 1 — дисбаланс, 2 — неполный протокол."""
from pathlib import Path
import json
import math
import re
import sys


def require(value, label):
    if not value:
        print("INCOMPLETE", label)
        raise SystemExit(2)


def snapshots(text):
    blocks = re.split(r"^REG tick=", text, flags=re.M)[1:]
    for block in blocks:
        head = re.match(r"(\d+) recipe=(\S+) batches=(\d+) progress=(\d+) volts=(\S+)", block)
        require(head, "tick")
        t, recipe, batches, progress, volts = head.groups()
        tanks = re.findall(r"^REG (\w+) mb=(\d+) FeIII=(\S+) FeII=(\S+) CuII=(\S+)$", block, re.M)
        require([row[0] for row in tanks] == ["input", "chlorine", "return", "side"], "tanks")
        amounts = [tuple(map(float, row[1:])) for row in tanks]
        require(all(math.isfinite(x) and x >= 0 for row in amounts for x in row), "quantities")
        yield int(t), recipe, int(batches), int(progress), float(volts), amounts


def metals(tanks):
    return sum(f3 + f2 for _, f3, f2, _ in tanks), sum(cu for _, _, _, cu in tanks)


def verify(text):
    phases = re.split(r"^REG feed=regen_(\w+) ", text, flags=re.M)
    require(phases[1::2] == ["l1", "control", "strong", "impure"], "feed order")
    failures = 0
    for name, section in zip(phases[1::2], phases[2::2]):
        states = list(snapshots(section))
        require(len(states) >= 2, name)
        first, last = states[0], states[-1]
        before, after = first[-1], last[-1]
        require(first[2:4] == (0, 0) and [r[0] for r in before] == [250, 50, 0, 0], name + " initial")
        require(last[0] - first[0] >= 40 and 540 <= last[4] <= 660, name + " timing/power")
        fe, cu = metals(before)
        if name == "impure":
            require((fe, cu) == (1500, 50) and last[0] - first[0] >= 300 and
                    all(s[1] == "null" and s[2:4] == (0, 0) and s[-1] == before for s in states), "impurity")
            print("impure REJECTED unchanged")
            continue
        expected = {"l1": (9, 3), "control": (1500, 0), "strong": (1500, 750)}[name]
        require(abs(fe-expected[0]) < .001 and abs(cu-expected[1]) < .001, name + " sample")
        if last[2] == 0:
            require(section.startswith("accepted=false chlorine=true") and last[1] == "null"
                    and last[3] == 0 and before == after, name + " idle")
            print(name, "REJECTED unchanged")
            failures += 1
            continue
        key = "destroy_extras:metallurgy/regenerate_etchant" + ("_l1" if name == "l1" else "")
        require(last[2:4] == (1, 0) and last[0]-first[0] >= 300 and last[1] == "null"
                and any(s[1] == key and 0 < s[3] < 300
                    and s[-1] == before for s in states), name + " recipe")
        out_fe, out_cu = metals(after)
        expected_tanks = [(0, 0, 0, 0), (47 if name == "l1" else 0, 0, 0, 0),
                          (200, 9 if name == "l1" else 100, 0 if name == "l1" else 1400, 0),
                          (50, 0, 0, cu)]
        ok = (abs(out_fe-fe) < .001 and abs(out_cu-cu) < .001 and
              all(abs(x-y) < .001 for actual, expected in zip(after, expected_tanks)
                  for x,y in zip(actual,expected)))
        print(name, "BALANCED" if ok else "FAIL", f"Fe={fe:g}->{out_fe:g} Cu={cu:g}->{out_cu:g}",
              f"output={after[2][0]:g}+{after[3][0]:g} mB")
        failures += not ok
    return int(failures > 0)


def baseline(text):
    """Старый JAR. Строка IF_RELAXED служит расчётом, старый L1 не завершался."""
    root = Path(__file__).parent / "src/devtest/fixtures/regeneration"
    def table(name, header):
        data = json.loads((root / f"1222-reg07-{name}.json").read_bytes())
        require(data["columns"] == header.split(), name)
        return data["cases"]
    feed = table("feed", "id mb fe3 fe2 cu2 test")
    products = table("output", "id mb fe cu")
    delta = table("delta", "id mode deltaFe deltaCu balanced")
    phases = re.split(r"^REG feed=regen_(\w+) ", text, flags=re.M)
    require(phases[1::2] == ["l1", "control", "strong"], "legacy samples")
    require(len(feed) == len(delta) == 2 and len(products) == 3, "legacy tables")
    for i, name in enumerate(["L1", "CONTROL"]):
        states = list(snapshots(phases[2*i+2]))
        require(len(states) >= 2, name)
        first, last = states[0], states[-1]
        before, after = first[-1], last[-1]
        require(feed[i] == [name, *map(round, before[0]), i == 1], "measured feed")
        if i == 0:
            require(before == after and last[2:4] == (0, 0), "legacy L1 refusal")
        else:
            require(last[2:4] == (1, 0) and after[0][0] == after[1][0] == 0, "legacy control")
            for j, role in enumerate(["RETURN", "SIDE"]):
                require(products[j] == [role, after[j+2][0], *metals([after[j+2]])], role)
            require(products[2] == ["TOTAL", sum(row[0] for row in after), *metals(after)], "legacy total")
        fe, cu = metals(before)
        require(delta[i] == [name, "JSON" if i else "IF_RELAXED", products[2][2]-round(fe),
                             products[2][3]-round(cu), False], "legacy delta")
    print("REG07 legacy L1 refused, control imbalance reproduced, 7 rows checked")
    return 0


if __name__ == "__main__":
    if len(sys.argv) == 3 and sys.argv[1] == "--baseline":
        sys.exit(baseline(Path(sys.argv[2]).read_text(encoding="utf-8")))
    require(len(sys.argv) == 2, "expected [--baseline] results.txt")
    sys.exit(verify(Path(sys.argv[1]).read_text(encoding="utf-8")))

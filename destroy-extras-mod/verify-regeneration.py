"""Проверка сохранения игровых количеств Fe/Cu. Код 1 — дисбаланс, 2 — неполный протокол."""
from pathlib import Path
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
    require(phases[1::2] == ["l1", "control", "strong"], "feed order")
    failures = 0
    for name, section in zip(phases[1::2], phases[2::2]):
        states = list(snapshots(section))
        require(len(states) >= 2, name)
        first, last = states[0], states[-1]
        before, after = first[-1], last[-1]
        require(first[2:4] == (0, 0) and [r[0] for r in before] == [250, 50, 0, 0], name + " initial")
        require(last[0] - first[0] >= 40 and 540 <= last[4] <= 660, name + " timing/power")
        fe, cu = metals(before)
        expected = {"l1": (9, 3), "control": (1500, 0), "strong": (1500, 750)}[name]
        require(abs(fe-expected[0]) < .001 and abs(cu-expected[1]) < .001, name + " sample")
        if last[2] == 0:
            require(section.startswith("accepted=false chlorine=true") and last[1] == "null"
                    and last[3] == 0 and before == after, name + " idle")
            print(name, "REJECTED unchanged")
            continue
        require(last[2:4] == (1, 0) and after[0][0] == after[1][0] == 0 and
                any(s[1] == "destroy_extras:metallurgy/regenerate_etchant" and s[3] > 0
                    and s[-1] == before for s in states), name + " recipe")
        out_fe, out_cu = metals(after)
        ok = abs(out_fe-fe) < .001 and abs(out_cu-cu) < .001
        print(name, "BALANCED" if ok else "FAIL", f"Fe={fe:g}->{out_fe:g} Cu={cu:g}->{out_cu:g}",
              f"output={after[2][0]:g}+{after[3][0]:g} mB")
        failures += not ok
    return int(failures > 0)


if __name__ == "__main__":
    sys.exit(verify(Path(sys.argv[1]).read_text(encoding="utf-8")))

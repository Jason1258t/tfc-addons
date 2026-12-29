"""Проверка последовательности, границы stop/load и итогов industrypcb."""
from pathlib import Path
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


def verify(root):
    seed = phase(root, "seed", "build feed gases uv cool iron status")
    loaded = phase(root, "loaded", "status analyse load start status second result")
    inspect = phase(root, "inspect", "inspect gas ammonia")
    t, progress = checkpoint(seed.split("> tick freeze")[-1])
    u, resumed = checkpoint(loaded)
    require(0 < progress <= resumed < 100 and 0 < u-t < resumed and resumed-progress <= u-t,
            f'progress {progress} -> {resumed}, elapsed {u-t}')
    require("Saved the game" in seed and "Stopping the server" in seed, 'save and stop')
    for amount in (250, 500):
        require(f"pump=128.0 rpm tank=destroy:mixture@{amount} internal=empty" in loaded, 'pump')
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

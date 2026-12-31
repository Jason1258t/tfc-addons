"""Матрица оборудования. Две фазы одного мира, 15 вариантов в четырёх ориентациях."""
from pathlib import Path
import json
import re
import sys


def require(condition, detail):
    if not condition:
        raise SystemExit(f"FAIL {detail}")


def check(run):
    fixtures = Path(__file__).parent / "src/devtest/fixtures/mounts"
    expected = []
    for face in ("south", "east", "north", "west"):
        for reactor, count in (("basic", 9), ("uv", 6)):
            data = json.loads((fixtures / f"1242-{reactor}-mounts.json").read_bytes())
            require(data["columns"] == ["left", "right", "kelvin", "volumePct", "visible"], reactor)
            require(len(data["cases"]) == count, reactor)
            for left, right, kelvin, pct, visible in data["cases"]:
                expected.append(f"PCB mount {face} {reactor} {left} {right} {visible} {kelvin} {pct}")
    require(len(set(expected)) == 60, "duplicate case")
    for stage in ("mounts", "remounts"):
        log = (run / f"{stage}-results.txt").read_text()
        require("PCB ERROR" not in log and f"PCB END {stage} passed=1" in log
                and "Stopping the server" in log, stage)
        actual = re.findall("^PCB mount .+$", log, re.M)
        require(len(actual) == len(expected), (stage, len(actual)))
        for got, want in zip(actual, expected):
            require(got == want, (stage, got, want))
    require((run/"mounts-manifest.txt").read_bytes() == (run/"remounts-manifest.txt").read_bytes(), "JAR drift")
    print("MOUNTS PASS 60 + 60 after restart")


if __name__ == "__main__":
    check(Path(sys.argv[1]))

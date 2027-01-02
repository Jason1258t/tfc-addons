"""Read one operator delivery and compare the route, recovery, load or payment decisions."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
from dairy_proof import BASE, inspect

SPEC = Path(__file__).with_name("WORKER-COURIER-02.md")
LOAD_SPEC = Path(__file__).with_name("WORKER-COURIER-04.md")
CASES = {"route-02": "HBW", "rescue-03": "YN", "bag-04": "YN", "cash-05": None}


def rows(case):
    spec = LOAD_SPEC if case in ("bag-04", "cash-05") else SPEC
    section = spec.read_text(encoding="utf-8").split("## frontier-courier18-" + case + "\n", 1)[1]
    inputs = section.split("```text\n", 1)[1].split("\n```", 1)[0].splitlines()
    pattern = {
        "route-02": r"(?:(?:-1|[0-9]+) ){4}[01]",
        "rescue-03": r"[a-z]+ [01] [01] [0-9]+ (?:-|[sx]+) (?:-|[sx]+)",
        "bag-04": r"(?:[0-9]+ ){4}[0-9]+",
        "cash-05": r"[0-9]+ [0-9]+ [GPX] [GPX]",
    }[case]
    if len(inputs) != (8 if case == "cash-05" else 12) or not all(re.fullmatch(pattern, line) for line in inputs):
        raise ValueError("Invalid courier input")
    return inputs


def validate(case, raw):
    if case == "cash-05":
        amounts = json.loads(raw.decode("ascii"))
        if not (isinstance(amounts, list) and len(amounts) == 8 and
                all(isinstance(pair, list) and len(pair) == 2 and
                    all(type(x) is int and 0 <= x <= 1000 for x in pair) for pair in amounts)):
            raise ValueError("Expected eight pairs of integer balances")
        return
    if not re.fullmatch(r'"[' + CASES[case] + r']{12}"\n?', raw.decode("ascii")):
        raise ValueError("Expected one JSON string with twelve decisions")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("case", choices=CASES)
    parser.add_argument("proof", type=Path)
    parser.add_argument("parent")
    parser.add_argument("commit")
    args = parser.parse_args()
    case = args.case
    artifact = f"frontier-mod/drafts/courier-{case}.json"
    raw = inspect(args.proof, args.parent, args.commit, artifact, lambda data: validate(case, data))
    pairs = list(zip(rows(case), json.loads(raw), strict=True))
    target = BASE / "build" / f"worker-courier-{case}-{args.commit}.txt"
    target.parent.mkdir(exist_ok=True, parents=True)
    with target.open("x", encoding="ascii") as out:
        for inputs, answer in pairs:
            print(inputs, *(answer if isinstance(answer, list) else [answer]), file=out)
    env = dict(os.environ, JAVA_HOME=str(Path.home() / ".gradle/local-tools/jdk21/Contents/Home"))
    subprocess.run(["./gradlew", "--offline", "--max-workers=1", "-I", "reports/k18/pizza-order.gradle",
                    "courierVectors", "-PcourierCase=" + case, "-PcourierPath=" + str(target)],
                   cwd=BASE, env=env, check=True)

"""Read the one delivered MAIL18 file from local proof.git and check it against the current mailbox."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
from dairy_proof import BASE, inspect

ARTIFACT = "frontier-mod/reports/wave18/drafts/mail-admission-01.json"
SPEC = Path(__file__).with_name("WORKER-MAIL-01.md")


def validate(raw):
    rows = json.loads(raw.decode("utf-8"))
    inputs = [list(map(int, row.split())) for row in SPEC.read_text(encoding="utf-8").splitlines()
              if re.fullmatch(r"[012] [012] [01] [01]", row)]
    if not isinstance(rows, list) or len(inputs) != 16 or len(rows) != len(inputs):
        raise ValueError("Expected 16 decisions")
    for n, (row, fields) in enumerate(zip(rows, inputs, strict=True), 1):
        if (not isinstance(row, list) or len(row) != 6 or row[:4] != fields
                or any(type(i) is not int for i in row) or any(i not in (0, 1) for i in row[4:])):
            raise ValueError(f"Changed input or malformed decision at row {n}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("proof", type=Path)
    parser.add_argument("parent")
    parser.add_argument("commit")
    args = parser.parse_args()
    data = inspect(args.proof, args.parent, args.commit, ARTIFACT, validate)
    target = BASE / "build" / ("worker-mail-" + args.commit + ".json")
    target.parent.mkdir(exist_ok=True)
    with target.open("xb") as out:
        out.write(data)
    env = dict(os.environ, JAVA_HOME=str(Path.home() / ".gradle/local-tools/jdk21/Contents/Home"))
    subprocess.run(["./gradlew", "--offline", "--max-workers=1", "-I", "reports/k18/pizza-order.gradle",
                    "mailVectors", "-PmailVectorsPath=" + str(target)], cwd=BASE, env=env, check=True)

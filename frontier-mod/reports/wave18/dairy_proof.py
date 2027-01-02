"""Verify one local DAIRY18 artifact against the operator-confirmed parent. No access to the queue."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess

BASE = Path(__file__).resolve().parents[2]
ARTIFACT = "frontier-mod/reports/wave18/drafts/dairy-priority-01.json"
SPEC = Path(__file__).with_name("WORKER-DAIRY-01.md")


def validate(raw):
    rows = json.loads(raw.decode("utf-8"))
    inputs = [[int(field) for field in line.split()] for line in SPEC.read_text(encoding="utf-8").splitlines()
              if re.fullmatch(r"[0-4]( [0-4]){4} [01] [01]", line)]
    if not isinstance(rows, list) or len(inputs) != 16 or len(rows) != len(inputs):
        raise ValueError("Expected 16 decisions")
    for n, (row, fields) in enumerate(zip(rows, inputs, strict=True), 1):
        if (not isinstance(row, list) or len(row) != 8 or row[:7] != fields
                or any(type(i) is not int for i in row[:7]) or type(row[-1]) is not str):
            raise ValueError(f"Changed input or malformed decision at row {n}")


def inspect(repo, parent, commit, artifact=ARTIFACT, validator=validate):
    def git(*args):
        return subprocess.check_output(["git", "--no-replace-objects", "--git-dir=" + str(repo), *args])

    if any(not re.fullmatch("[a-f0-9]{40}", value) for value in (parent, commit)):
        raise ValueError("Use full commit IDs from the operator")
    if git("show", "-s", "--format=%P", commit).decode().strip() != parent:
        raise ValueError("Unexpected parent")
    diff = git("diff-tree", "--no-commit-id", "-r", "--no-renames", "--name-status", "-z", parent, commit)
    if diff != b"A\0" + artifact.encode() + b"\0":
        raise ValueError("Expected one new file at the agreed path")
    entry = git("ls-tree", commit, "--", artifact)
    obj = commit + ":" + artifact
    if not entry.startswith(b"100644 blob ") or not 0 < int(git("cat-file", "-s", obj)) < 16384:
        raise ValueError("Expected a small regular file")
    raw = git("cat-file", "blob", obj)
    validator(raw)
    print("parent", parent, "commit", commit, "SHA256", hashlib.sha256(raw).hexdigest(), flush=True)
    return raw


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("proof", type=Path)
    parser.add_argument("parent")
    parser.add_argument("commit")
    args = parser.parse_args()
    data = inspect(args.proof, args.parent, args.commit)
    target = BASE / "build" / ("worker-dairy-" + args.commit + ".json")
    target.parent.mkdir(exist_ok=True)
    with target.open("xb") as out:
        out.write(data)
    env = dict(os.environ, JAVA_HOME=str(Path.home() / ".gradle/local-tools/jdk21/Contents/Home"))
    subprocess.run(["./gradlew", "--offline", "--max-workers=1", "-I", "reports/f18/cellar-journal.gradle",
                    "cellarJournalChecks", "-PpriorityVectors=" + str(target)], cwd=BASE, env=env, check=True)
    print("Local verification passed. Check the operator RUN and delivery separately.")

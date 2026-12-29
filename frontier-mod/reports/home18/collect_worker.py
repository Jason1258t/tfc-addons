"""Read the operator's proof locally. No network, queue changes, acceptance or worktree edits."""
from pathlib import Path
import argparse
import hashlib
import os
import subprocess
import time
from reload_faults import verify

base = Path(__file__).resolve().parents[2]
parent = "0a81b391de2eec61c169096d7ded8740e160d48e"
artifact = "frontier-mod/reports/home18/drafts/reload-faults-01.json"
jobs = ("20261229-125540-0cc9", "20261229-125545-3a20", "20261229-125551-0dff")


def inspect(repo, expected):
    def git(*args):
        return subprocess.check_output(["git", "--no-replace-objects", "--git-dir=" + str(repo), *args])

    if not repo.is_dir():
        return None
    ids = git("log", "--all", "--full-history", "--no-merges", "--format=%H", "--", artifact).decode().splitlines()
    if not ids:
        return None
    if len(ids) != 1 or git("show", "-s", "--format=%P", ids[0]).decode().strip() != expected:
        raise ValueError("Check delivery history and parent " + str(ids))
    commit = ids[0]
    changes = git("diff-tree", "--no-commit-id", "-r", "--no-renames", "--name-status", "-z", expected, commit)
    if changes != b"A\0" + artifact.encode() + b"\0":
        raise ValueError("Additional changes or wrong path " + str(changes))
    entry = git("ls-tree", commit, "--", artifact)
    if not entry.startswith(b"100644 blob "):
        raise ValueError("Expected new regular file")
    raw = git("cat-file", "blob", commit + ":" + artifact)
    print("Proof", expected, commit, entry.decode().strip(), "SHA256", hashlib.sha256(raw).hexdigest(), flush=True)
    verify(raw)
    return commit, raw


def replay(commit, raw):
    worlds = [Path.home() / ".cache/tfc-plans/stand-queue" / job / "world" for job in jobs]
    if not all((world / "data/frontier_territory.dat").is_file() for world in worlds):
        raise ValueError("Incomplete world set")
    # Keep one immutable copy per proof. A second collector must never launch a duplicate replay.
    target = base / "build" / ("worker-reload-" + commit + ".json")
    with target.open("xb") as f:
        f.write(raw)
    env = os.environ.copy()
    env["JAVA_HOME"] = str(Path.home() / ".gradle/local-tools/jdk21/Contents/Home")
    subprocess.run(["./gradlew", "--offline", "--max-workers=1", "-I", "reports/home18/book.gradle",
                    "homeDiskChecks", "-PhomeWorlds=" + ",".join(map(str, worlds)), "-PhomeFaults=" + str(target)],
                   check=True, cwd=base, env=env)
    print("PASS local replay. Check RUN, delivery and patch separately.", flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("proof", type=Path)
    parser.add_argument("--wait", type=int, default=0, help="seconds to watch for a local proof")
    args = parser.parse_args()
    until = time.monotonic() + args.wait
    print("Checking", args.proof, artifact, flush=True)
    while True:
        evidence = inspect(args.proof, parent)
        if evidence:
            replay(*evidence)
            break
        if time.monotonic() >= until:
            raise SystemExit("No local proof")
        time.sleep(30)

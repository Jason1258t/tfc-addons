"""Receive already queued jobs in order. Never enqueue, retry or change the submitted inputs."""
import json
from pathlib import Path
import subprocess
import time
import sys

from evidence import CACHE, RUNS

base = Path(__file__).resolve().parents[2]
# Collect a later batch without racing a reader that started with a smaller RUNS list.
batch = RUNS
if len(sys.argv)>1:
    batch=RUNS[RUNS.index(sys.argv[1]):]
for name in batch:
    folder = CACHE / "addon-stand" / name
    job = json.loads((folder / "candidate.json").read_text())["job"]
    if not job:
        raise ValueError(f"{name} has no submitted job")
    attempt = 0
    while attempt < 4:
        if (folder / "verdict.json").exists():
            break
        # Another session may be collecting this receipt. Leave it in charge while it is active.
        processes = subprocess.check_output(["ps", "-Ao", "command"], text=True).splitlines()
        if any("mcp-call.mjs tfc-pack addon_stand" in line and job in line for line in processes):
            time.sleep(120)
            continue
        attempt += 1
        print("Collecting", name, job, flush=True)
        subprocess.run(["bash", "reports/d1/reproduce.sh", "judge", job], cwd=base)
        if not (folder / "verdict.json").exists():
            time.sleep(60)
    if not (folder / "verdict.json").exists():
        print("Still pending", job, flush=True)

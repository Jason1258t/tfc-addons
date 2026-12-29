"""Collect only the existing, frozen jobs. No submissions or reruns."""
from pathlib import Path
import json
import subprocess
import time

base = Path(__file__).resolve().parents[2]
cache = Path.home() / ".cache/tfc-plans/addon-stand"
for name in ["frontier-home18-journey-20261229-125532-2f5a3062", "frontier-home18-book-20261229-125548-7a99abf1"]:
    folder = cache / name
    candidate = json.loads((folder / "candidate.json").read_text())
    job = candidate["job"]
    assert job and candidate["main"]["sha256"] == "f362a505ae1f03af4d37c27eb4e47c16981f86fb021e8b9707ee6cdbce8db013"
    assert candidate["devtest"]["sha256"] == "d1b621afc703163907f4be568762964460a9c30cdfdd604189b288071979f2d6"
    for attempt in range(6):
        if (folder / "verdict.json").exists():
            break
        commands = subprocess.check_output(["ps", "-Ao", "command"], text=True).splitlines()
        if any("mcp-call.mjs tfc-pack addon_stand" in line and job in line for line in commands):
            print("Already collecting", job, flush=True)
            break
        print("Collecting", job, flush=True)
        subprocess.run(["bash", "reports/home18/run.sh", "judge", job], cwd=base)
        if not (folder / "verdict.json").exists():
            time.sleep(120)

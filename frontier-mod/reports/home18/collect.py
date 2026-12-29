"""Read-only collection of existing jobs. Never submit or repeat a test."""
from pathlib import Path
import json
import os
import subprocess
import sys
import time

base = Path(__file__).resolve().parents[2]
cache = Path.home() / ".cache/tfc-plans"
original = ("f362a505ae1f03af4d37c27eb4e47c16981f86fb021e8b9707ee6cdbce8db013",
            "d1b621afc703163907f4be568762964460a9c30cdfdd604189b288071979f2d6")
glass = ("749097d7ef7ee9991e84b882ec0d282280b23806a5a0f4d020ca73818e42398d",
         "a9c9490a4c70fed9a4e225f3c64cc2c1ff8221e1ff25b6a566912de250004f45")
jobs = [
    ("journey-20261229-125532-2f5a3062", original, "20261229-125551-0dff",
     ["20261229-125540-0cc9", "20261229-125545-3a20", "20261229-125551-0dff"]),
    ("book-20261229-125548-7a99abf1", original, "20261229-125554-19d4", []),
    ("glass-20261229-142127-9423dae3", glass, "20261229-142149-99e5", ["20261229-142149-99e5"]),
    ("windows-20261229-142200-a29a1d43", glass, "20261229-142207-6065", []),
]

def verify(worlds):
    paths = [cache / "stand-queue" / job / "world" for job in worlds]
    if not all((p / "data/frontier_territory.dat").is_file() for p in paths):
        print("Saved world unavailable", worlds)
        return False
    env = os.environ.copy()
    env["JAVA_HOME"] = str(Path.home() / ".gradle/local-tools/jdk21/Contents/Home")
    run = subprocess.run(["./gradlew", "--offline", "--max-workers=1", "-I", "reports/home18/book.gradle",
                          "homeDiskChecks", "-PhomeWorlds=" + ",".join(map(str, paths))], cwd=base, env=env)
    return run.returncode == 0

def collect(name, hashes, job, worlds):
    folder = cache / "addon-stand" / ("frontier-home18-" + name)
    candidate = json.loads((folder / "candidate.json").read_text())
    if job != candidate["job"] or tuple(candidate[k]["sha256"] for k in ("main", "devtest")) != hashes:
        raise ValueError("Unexpected job or candidate " + name)
    verdict = folder / "verdict.json"
    if "--check" in sys.argv:
        print("Validated", job, "judged" if verdict.exists() else "pending")
        return True
    for _ in range(20 if "--move-layout" in sys.argv else 10):
        if verdict.exists():
            break
        commands = subprocess.check_output(["ps", "-Ao", "command"], text=True).splitlines()
        if any("mcp-call.mjs tfc-pack addon_stand" in line and job in line for line in commands):
            print("Already collecting", job)
            return False
        print("Collecting", job, flush=True)
        subprocess.run(["bash", "reports/home18/run.sh", "judge", job], cwd=base)
        if not verdict.exists():
            time.sleep(120)
    if not verdict.exists():
        print("No verdict", job)
        return False
    passed = json.loads(verdict.read_text()).get("ok") is True
    print("Stand", job, passed)
    if worlds:
        disk = verify(worlds)
        print("Disk", job, disk)
        return passed and disk
    return passed

if "--clear" in sys.argv:
    clear = ("book-20261229-163631-9907a51f",
             ("90a741d6141dbfec209b46737c7720801d38c54cd3fdc4234fb1a56596ca807b",
              "4daaa266936b8a33939e9e3d66c9c9e268947faa41125bb814ddc20891f293c0"),
             "20261229-163643-0915", [])
    if not collect(*clear):
        sys.exit(1)
    if "--check" not in sys.argv:
        java = Path.home() / ".gradle/local-tools/jdk21/Contents/Home/bin/java"
        evidence = cache / "addon-stand" / ("frontier-home18-" + clear[0]) / "evidence"
        subprocess.run([java, "-Djava.awt.headless=true", "reports/home18/HomeBookFrames.java", evidence],
                       cwd=base, check=True)
    sys.exit(0)

if "--move-layout" in sys.argv:
    corrected = ("move-20261229-193047-42a87890",
                 ("19cd7f00050fa51c3dfa10eb462a33788eb74bd86cd756aefa6327f2f7a9c5b0",
                  "57c834a794c4f6372268c967c21b14ebcd7909bcfbf93510e94398c4934a768c"),
                 "20261229-193054-08a6", [])
    sys.exit(0 if collect(*corrected) else 1)

if "--move" in sys.argv:
    move = ("move-20261229-160024-23439e21",
            ("1ccab1a1d12ca577671b28b5db1383ba7a7b449ce2b24b27c854a61f6b40447d",
             "f32ee945f27c510f27dd66f0dbc8027fb79dfd7bfc2e53c87f92ebe0968de809"),
            "20261229-160034-0501", [])
    sys.exit(0 if collect(*move) else 1)

if "--crew" in sys.argv:
    crew = ("crew-20261229-152201-4de7cf22",
            ("abed926ad6513063a63324cb44f9e542f9b9fc3db8a1392a5bf359f647944b61",
             "f35de0e810027a9f6957b6b0629693138e00e3cd2d99436a7c52351bd76bc0bc"),
            "20261229-152222-1e10", [])
    sys.exit(0 if collect(*crew) else 1)

if "--road" in sys.argv:
    road = ("road-20261229-144313-7143d920",
            ("df1d153883475897d5375d6d8c6b2743f7d50ea824f50f7a066a9561db7c15ba",
             "4bfa4336bf4ac5ba6c16c91ad5a19c38d547641e49e500f99f1875dc9c11734c"),
            "20261229-144327-086a", [])
    sys.exit(0 if collect(*road) else 1)

chosen = jobs[2:] if "--glass" in sys.argv else jobs
results = [collect(*entry) for entry in chosen]
if "--glass" in sys.argv and "--check" not in sys.argv:
    # The original collector predates disk verification. Reuse its downloads without polling those jobs.
    if (cache / "stand-queue" / jobs[0][2] / "world/data/frontier_territory.dat").is_file():
        results.append(verify(jobs[0][3]))
sys.exit(0 if all(results) else 1)

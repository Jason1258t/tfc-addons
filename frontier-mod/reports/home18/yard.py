"""Frozen D4 continuation or standalone builder handover. Resume collection with the same directory. Never retry a submission."""
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import time

base = Path(__file__).resolve().parents[2]
scripts = Path(os.getenv("TFC_SCRIPTS_DIR", Path.home() / "vscodeProjects/tfc-taskmanager"))
cache = Path.home() / ".cache/tfc-plans/stand-queue"
seed = "20261228-214431-baf1"
pause = "20261229-125540-0cc9"
glazed = "20261229-142149-99e5"
pattern = r"\d{8}-\d{6}-[0-9a-f]{4}"
os.environ["JAVA_HOME"] = str(Path.home() / ".gradle/local-tools/jdk21/Contents/Home")


def checksum(root):
    return {str(p.relative_to(root)): hashlib.sha256(p.read_bytes()).hexdigest()
            for folder in ("mods", "overlay/mods") for p in sorted((root / folder).glob("*.jar"))}


def freeze():
    if subprocess.check_output(["git", "status", "--porcelain"], cwd=base):
        raise SystemExit("Commit changes before freezing")
    head = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=base, text=True).strip()
    root = base / "build" / ("home18-yard-" + head)
    root.mkdir()
    (root / "mods").mkdir()
    shutil.copytree(base / "build/home18-overlay", root / "overlay")
    for jar in (base / "build/libs").glob("frontier-*.jar"):
        shutil.copy2(jar, root / "mods")
    sums = checksum(root)
    if len(list((root / "mods").glob("*.jar"))) != 2 or len(sums) != 5:
        raise SystemExit("Expected main, devtest, Easy NPC, config UI and Numismatics")
    (root / "sha256.json").write_text(json.dumps(sums, indent=2))
    print(root, sums, flush=True)


def mcp(tool, args, timeout):
    return subprocess.run(["node", "scripts/mcp-call.mjs", "tfc-pack", tool, json.dumps(args),
                           "--timeout", str(timeout)], cwd=scripts, text=True, stdout=subprocess.PIPE,
                          stderr=subprocess.STDOUT).stdout


def seed_from_cache(root, args):
    # The remote queue can expire D4 before the local copy. Only a pre-allocation rejection is recoverable.
    if "Нет исходного задания " + seed not in (root / "pair.submit").read_text():
        raise SystemExit("Ambiguous response. Recover the id instead")
    source = cache / seed
    snapshot = json.loads((source / "run-inputs.json").read_text())["snapshot"]
    if snapshot["id"] != "20261117-180033-6dff" or json.loads((source / "result.json").read_text())["verdict"] != "passed":
        raise SystemExit("Unexpected D4 seed")
    overlay = root / "seed"
    shutil.copytree(root / "overlay", overlay)
    shutil.copytree(source / "world", overlay / "world", ignore=shutil.ignore_patterns("session.lock"))
    files = {str(f.relative_to(overlay)): hashlib.sha256(f.read_bytes()).hexdigest()
             for f in sorted((overlay / "world").rglob("*")) if f.is_file()}
    if not {"world/level.dat", "world/data/frontier_territory.dat"}.issubset(files):
        raise SystemExit("Incomplete D4 seed")
    (root / "world.json").write_text(json.dumps(files, indent=2))
    args.pop("worldJob")
    args.pop("after")
    args.update(snapshot=snapshot["id"], overlay=str(overlay))


routes = {"relay": ("start", "change", "finish"), "freight": ("carry", "receive", "cancel")}


def submit(root, step, source, route=None):
    receipt = root / (step + ".id")
    if not receipt.exists():
        if checksum(root) != json.loads((root / "sha256.json").read_text()):
            raise SystemExit("Frozen inputs changed")
        args = dict(kind="server", worldJob=source, after=source, saveWorld=True, timeout=2200,
                    mods=[str(p) for p in sorted((root / "mods").glob("*.jar"))], overlay=str(root / "overlay"),
                    commands=["frontier-home18-yard " + step], untilFile="logs/latest.log",
                    untilLog="FRONTIER HOME18 YARD (" + step.upper() + " PASS|ASSERTFAIL)",
                    untilTimeout=1650 if step == "pair" else 200, failOn=["ASSERTFAIL"],
                    note="frontier-home18-yard " + step + " " + root.name[-40:-28])
        request = step
        if route:
            if source is None:
                args.pop("worldJob")
                args.pop("after")
                args["levelType"] = "minecraft:flat"
            command = "frontier-home18-" + route + " " + step
            args.update(timeout=1400, commands=[command], untilTimeout=900,
                        untilLog="FRONTIER HOME18 " + route.upper() + " (" + step.upper() + " PASS|.*ASSERTFAIL)",
                        note=command + " " + root.name[-40:-28])
        if step in ("admit", "enlist", "decree"):
            args.update(timeout=650, commands=["frontier-home18-test " + step],
                        untilLog="FRONTIER HOME18 (" + step.upper() + " PASS|ASSERTFAIL)", untilTimeout=200,
                        note="frontier-home18-" + step + " " + root.name[-40:-28])
        if step == "access":
            args.update(timeout=1050, commands=["frontier-home18-test continue"],
                        untilLog="FRONTIER HOME18 (MOVED|ASSERTFAIL)", untilTimeout=800,
                        note="frontier-home18-access " + root.name[-40:-28])
        if step == "restore":
            args.update(timeout=650, commands=["frontier-home18-restore start"],
                        untilLog="FRONTIER HOME18 RESTORE (PASS|ASSERTFAIL)", untilTimeout=200,
                        note="frontier-home18-restore " + root.name[-40:-28])
        if step == "shift":
            args.pop("worldJob")
            args.pop("after")
            args.update(levelType="minecraft:flat", timeout=1400, commands=["frontier-home18-shift start"],
                        untilLog="FRONTIER HOME18 SHIFT (PASS|ASSERTFAIL)", untilTimeout=900,
                        note="frontier-home18-shift " + root.name[-40:-28])
        if step == "pair" and (root / "pair.submit").exists():
            seed_from_cache(root, args)
            request = "local-seed"
        # Exclusive marker remains even on an interrupted or ambiguous network response.
        with (root / (request + ".request")).open("x") as f:
            json.dump(args, f, indent=2)
        reply = mcp("stand_submit", args, 420)
        (root / (request + ".submit")).write_text(reply)
        print(reply, flush=True)
        match = re.search("Задание (" + pattern + ") поставлено", reply)
        if not match:
            raise SystemExit("Check stand_jobs and recover the id. Do not resubmit")
        receipt.write_text(match[1])
    job = receipt.read_text().strip()
    if not re.fullmatch(pattern, job) or job in (source, seed):
        raise SystemExit("Invalid receipt")
    return job


def evidence_ready(folder):
    # rsync publishes result.json before world/. All HOME18 fixtures use region (3,3).
    verdict = folder / "result.json"
    if not verdict.is_file():
        return False
    if json.loads(verdict.read_text())["verdict"] != "passed":
        raise SystemExit("Inspect " + str(folder))
    files = ("latest.log", "world/level.dat", "world/entities/r.3.3.mca", "world/region/r.3.3.mca",
             "world/data/frontier_territory.dat", "world/data/frontier_settlement_journal.dat",
             "world/data/frontier_settlement_roster.dat", "world/data/frontier_settlement_payroll.dat")
    return all((folder / f).is_file() and (folder / f).stat().st_size > 0 for f in files)


def collect(root, step, job, route=None):
    folder = cache / job
    for _ in range(12):
        if evidence_ready(folder):
            break
        reply = mcp("stand_wait", dict(id=job, timeout=3500), 3600)
        with (root / (step + ".wait")).open("a") as f:
            print(reply, file=f)
        if not evidence_ready(folder):
            time.sleep(120)
    if not evidence_ready(folder):
        raise SystemExit("Incomplete local save, resume collection for " + job)
    result = json.loads((folder / "result.json").read_text())
    log = (folder / "latest.log").read_text(errors="replace")
    marker = "FRONTIER HOME18 YARD " + step.upper() + " PASS done=115+109 sales=17"
    if step == "shift":
        marker = "FRONTIER HOME18 SHIFT PASS done=106 paid=192 till=64 pausedAt=1 resumedAt=1 manualAt=2 autoAt=3 reason=NO_HOME"
    if step == "consent":
        marker = "FRONTIER HOME18 YARD CONSENT PASS municipal=2 private=1 swapped=denied longer=denied released=1 till=64"
    if step == "decree":
        marker = "FRONTIER HOME18 DECREE PASS active=denied stale=denied replay=denied retained=2 paid=64 till=128"
    if step == "enlist":
        marker = "FRONTIER HOME18 ENLIST PASS door=denied swap=denied replay=denied hired=artisan paid=0 till=128"
    if step == "admit":
        marker = "FRONTIER HOME18 ADMIT PASS invite=denied hire=denied hired=1 paid=0 till=128"
    if step == "access":
        marker = "FRONTIER HOME18 MOVED done=106 paid=64 till=64 damage=104"
        if log.count("FRONTIER HOME18 ACCESS PASS closed=denied outbound=clear return=denied stale=denied") != 1:
            raise SystemExit("Missing one-way route evidence " + job)
    if step == "restore":
        marker = "FRONTIER HOME18 RESTORE PASS done=3/106 rev=3 paid=64 till=128 damage=1 break=denied placement=survival"
    if route:
        marker = "FRONTIER HOME18 " + route.upper() + " " + step.upper() + " PASS "
    if result["verdict"] != "passed" or log.count(marker) != 1 or "ASSERTFAIL" in log:
        raise SystemExit("Inspect " + str(folder))
    return str(folder / "world")


def run(root, shift=False):
    previous = seed
    worlds = []
    mode = "shift" if shift else "pair"
    for step in (["shift"] if shift else ["pair", "reload"]):
        previous = submit(root, step, previous)
        worlds.append(collect(root, step, previous))
        subprocess.run(["./gradlew", "--offline", "--max-workers=1", "-I", "reports/home18/book.gradle",
                        "homeDiskChecks", "-PhomeWorlds=" + mode + "," + ",".join(worlds)], cwd=base, check=True)


def fields(text, marker):
    line, = [line for line in text.splitlines() if marker in line]
    return dict(re.findall(r"([a-zA-Z]+)=([a-zA-Z0-9-]+)", line.split(marker, 1)[1]))


def verify_step(root, route, step, job, world, prior):
    marker = "FRONTIER HOME18 " + route.upper() + " " + step.upper() + " PASS "
    live = fields((cache / job / "latest.log").read_text(errors="replace"), marker)
    report = root / (step + ".disk")
    with report.open("w") as out:
        subprocess.run(["./gradlew", "--offline", "--max-workers=1", "-I", "reports/home18/book.gradle",
                        "home" + route.title() + "Disk", "-PhomePhase=" + step, "-PyardData=" + world + "/data"],
                       cwd=base, stdout=out, stderr=subprocess.STDOUT, check=True)
    disk = fields(report.read_text(), "PASS " + route + " " + step + " ")
    if route == "freight":
        disk["id"] = disk.pop("order")
        match = ["id", "trip", "cargo", "stock", "done", "paid"]
        stable = ["id", "trip", "builder", "keeper", "canopy"]
    else:
        match = ["id", "source", "other", "signer", "second", "job", "day", "signedAt", "successor"]
        stable = match[:-1] + ["town", "firstJob"]
        if step == "finish":
            stable.append("successor")
    if any(disk[k] != live[k] for k in match):
        raise SystemExit("Server and disk disagree for " + job)
    current = {**live, **disk}
    if prior and any(current[k] != prior[k] for k in stable):
        raise SystemExit("Identity changed across reload for " + job)
    print("Verified", job, step, current, flush=True)
    return current


def pair_child(root, step):
    # On a cold restart, do not replay the accepted first phase. An SSH failure at
    # stand-queue runtime occurs before pushInputs/add. No other error permits submission.
    parent = "20261229-144412-817a"
    if step not in ("reload", "consent") or "PASS D4 pair loaded=false" not in (base / "build/pair-resume.log").read_text():
        raise SystemExit("Check PAIR disk verdict")
    if not evidence_ready(cache / parent):
        raise SystemExit("Check PAIR transfer")
    if step == "reload" and (root / "pair.id").read_text().strip() != parent:
        raise SystemExit("Wrong PAIR source")
    receipt = root / (step + ".id")
    request = root / (step + ".request")
    if not receipt.exists() and request.exists():
        response = (root / (step + ".submit")).read_text().strip()
        if not re.fullmatch(r"Ошибка: stand-queue runtime на [^:]+: ssh: connect to host [^ ]+ port 22: Operation timed out", response):
            raise SystemExit("Ambiguous result. Recover ID via stand_jobs")
        args = json.loads(request.read_text())
        if args.get("worldJob") != parent or args.get("after") != parent or args.get("commands") != ["frontier-home18-yard " + step]:
            raise SystemExit("Wrong child request")
        listing = mcp("stand_jobs", {}, 120)
        # A sibling referencing the same parent is legitimate. A match of this step requires review.
        if "Runtime очереди: актуален" not in listing or args["note"] in listing or any(
                parent in line and "frontier-home18-yard " + step in line for line in listing.splitlines()):
            raise SystemExit("Review queue before continuing: " + listing[:140])
        if checksum(root) != json.loads((root / "sha256.json").read_text()):
            raise SystemExit("Frozen inputs changed")
        # This marker precludes a second recovery even if the SSH response is lost.
        with (root / (step + ".preflight")).open("x") as f:
            f.write(listing)
        request.rename(root / (step + ".offline.request"))
        (root / (step + ".submit")).rename(root / (step + ".offline.submit"))
    job = submit(root, step, parent)
    if step == "reload":
        world = collect(root, step, job)
        worlds = "pair," + str(cache / parent / "world") + "," + world
        subprocess.run(["./gradlew", "--offline", "--max-workers=1", "-I", "reports/home18/book.gradle",
                        "homeDiskChecks", "-PhomeWorlds=" + worlds], cwd=base, check=True)
        return
    world = collect(root, "consent", job)
    disk = subprocess.check_output(["./gradlew", "--offline", "--max-workers=1", "-I", "reports/home18/book.gradle",
                                    "homeDiskChecks", "-PhomeWorlds=consent," + world], cwd=base, text=True)
    (root / "consent.disk").write_text(disk)
    npc = fields((cache / job / "latest.log").read_text(errors="replace"), "FRONTIER HOME18 YARD CONSENT PASS ")["npc"]
    if fields(disk, "PASS consent ")["private"] != npc:
        raise SystemExit("Private keeper identity differs")
    print("Verified", job, "consent", npc, flush=True)


def resume_build(root, step):
    source = glazed if step in ("admit", "enlist") else pause
    original = cache / source
    if json.loads((original / "result.json").read_text())["verdict"] != "passed" or not (original / "world/level.dat").is_file():
        raise SystemExit("Missing build world " + source)
    world = collect(root, step, submit(root, step, source))
    worlds = "move," + world if step == "access" else step + "," + str(original / "world") + "," + world
    subprocess.run(["./gradlew", "--offline", "--max-workers=1", "-I", "reports/home18/book.gradle",
                    "homeDiskChecks", "-PhomeWorlds=" + worlds], cwd=base, check=True)


def loss(root, carry):
    # The existing controller owns stand_wait, receive and cancel. Consume its local copy, never resubmit carry.
    parent = (carry / "carry.id").read_text().strip()
    if parent != "20261229-160245-308c" or carry == root or checksum(carry) != json.loads((carry / "sha256.json").read_text()):
        raise SystemExit("Unexpected carry parent")
    folder = cache / parent
    print("Waiting for local carry evidence", parent, flush=True)
    for _ in range(1440):
        if (folder / "result.json").exists():
            if json.loads((folder / "result.json").read_text())["verdict"] != "passed":
                raise SystemExit("Inspect carry " + parent)
            if (folder / "world/data/frontier_courier.dat").exists() and evidence_ready(folder):
                break
        time.sleep(60)
    else:
        raise SystemExit("Check local carry collector and resume with the same directories")
    world = collect(root, "carry", parent, "freight")
    prior = verify_step(root, "freight", "carry", parent, world, None)
    job = submit(root, "loss", parent, "freight")
    request = json.loads((root / "loss.request").read_text())
    if request.get("worldJob") != parent or request.get("after") != parent or request["commands"] != ["frontier-home18-freight loss"]:
        raise SystemExit("Wrong loss world or phase")
    result = verify_step(root, "freight", "loss", job, collect(root, "loss", job, "freight"), prior)
    expected = dict(phase="CANCELLED", source="0", cargo="0", stock="0", missing="4", done="0", paid="128", till="128")
    if any(result[key] != value for key, value in expected.items()):
        raise SystemExit("Wrong material or cash balance for loss")


def follow(root, route, previous=None):
    # Both freight branches start at exactly the same saved CARRYING state.
    if route == "freight":
        carry = "20261229-160245-308c"
        if (root / "carry.id").exists() and (root / "carry.id").read_text().strip() == carry:
            raise SystemExit("Superseded receiver. Use continue-freight NEW CARRY with the original carry folder last")
        if previous is not None and (previous == root or (root / "carry.request").exists()):
            raise SystemExit("Mixed freight roots")
    jobs, evidence = {}, {}
    failed = []
    for step in routes[route]:
        parent = {"change": "start", "finish": "change", "receive": "carry", "cancel": "carry"}.get(step)
        origin = previous if previous and step == "carry" else root
        if origin != root:
            if (origin / "carry.id").read_text().strip() != carry or checksum(origin) != json.loads((origin / "sha256.json").read_text()):
                raise SystemExit("Unexpected carry build")
            if any((origin / (branch + ".request")).exists() for branch in ("receive", "cancel")):
                raise SystemExit("A branch was already requested on the previous build")
        job = submit(origin, step, jobs.get(parent), route)
        if job in jobs.values():
            raise SystemExit("Duplicate job receipt")
        request = json.loads((origin / (step + ".request")).read_text())
        if request.get("worldJob") != jobs.get(parent) or request["commands"] != ["frontier-home18-" + route + " " + step]:
            raise SystemExit("Wrong world or phase")
        jobs[step] = job
        if step == "receive":
            # Queue the independent return even if the receipt branch fails.
            submit(root, "cancel", jobs["carry"], route)
        try:
            world = collect(root, step, job, route)
            evidence[step] = verify_step(root, route, step, job, world, evidence.get(parent))
        except (SystemExit, ValueError, KeyError, OSError, subprocess.CalledProcessError) as error:
            if step != "receive":
                raise
            failed.append((job, str(error)))
            print("Inspect receipt branch", failed, flush=True)
    if failed:
        raise SystemExit(str(failed))


if __name__ == "__main__":
    if sys.argv[1:] == ["freeze"]:
        freeze()
    elif len(sys.argv) == 3 and sys.argv[1] in ("consent", "reload"):
        pair_child(Path(sys.argv[2]).resolve(strict=True), sys.argv[1])
    elif len(sys.argv) == 3 and sys.argv[1] in ("restore", "access", "admit", "enlist", "decree"):
        resume_build(Path(sys.argv[2]).resolve(strict=True), sys.argv[1])
    elif len(sys.argv) == 4 and sys.argv[1] == "loss":
        loss(Path(sys.argv[2]).resolve(strict=True), Path(sys.argv[3]).resolve(strict=True))
    elif len(sys.argv) == 4 and sys.argv[1] == "continue-freight":
        follow(Path(sys.argv[2]).resolve(strict=True), "freight", Path(sys.argv[3]).resolve(strict=True))
    elif len(sys.argv) == 3 and sys.argv[1] in routes:
        follow(Path(sys.argv[2]).resolve(strict=True), sys.argv[1])
    elif len(sys.argv) == 3 and sys.argv[1] in ("run", "shift"):
        run(Path(sys.argv[2]).resolve(strict=True), sys.argv[1] == "shift")
    else:
        raise SystemExit("yard.py freeze | yard.py run|reload|consent|shift|restore|access|admit|enlist|decree|relay|freight build/home18-yard-<sha> | yard.py continue-freight|loss NEW CARRY")

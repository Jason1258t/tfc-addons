"""One standalone continuation after an explicit pre-launch cancellation for an expired parent."""
import hashlib
import json
from pathlib import Path
import re
import shutil
import sys

import yard

pair = "20261229-144412-817a"
parents = {yard.pause: "PAUSED sales=5 earned=64 paid=64 done=2", yard.glazed: "GLAZED sold=7 earned=88 purchase=24",
           pair: "YARD PAIR PASS done=115+109 sales=17"}
steps = {
    "restore": ("20261229-162604-5a35", yard.pause, "restore start"),
    "access": ("20261229-163642-69eb", yard.pause, "test continue"),
    "decree": ("20261229-174829-a5e0", yard.pause, "test decree"),
    "admit": ("20261229-170842-f8ed", yard.glazed, "test admit"),
    "enlist": ("20261229-173940-2fbb", yard.glazed, "test enlist"),
    "reload": ("20261229-184451-42fe", pair, "yard reload"),
    "consent": ("20261229-184508-6c66", pair, "yard consent"),
}


def read(path):
    return json.loads(path.read_bytes())


def world_hashes(world):
    files = {}
    for p in sorted(world.rglob("*")):
        if p.is_symlink():
            raise SystemExit("Unexpected world link")
        if p.is_file() and p.name != "session.lock":
            files[str(p.relative_to(world))] = hashlib.sha256(p.read_bytes()).hexdigest()
    return files


def prepare(step):
    old, source, cmd = steps[step]
    receipts = [p for p in (yard.base / "build").glob("home18-yard-*/" + step + ".id") if p.read_text().strip() == old]
    if len(receipts) != 1:
        raise SystemExit("Cannot identify cancelled job")
    root = receipts[0].parent
    original = yard.cache / old
    result = read(original / "result.json")
    passport = read(original / "passport.json")
    req = read(root / (step + ".request"))
    if (result["runId"] != old or passport["runId"] != old or result["verdict"] != "failed"
            or result["process"] != {"status": "cancelled", "exitCode": None, "signal": None}
            or result.get("error") != "предыдущего шага " + source + " нет"
            or any((original / f).exists() for f in ("world", "latest.log", "stand.log"))
            or req.get("worldJob") != source or req.get("after") != source
            or req["commands"] != ["frontier-home18-" + cmd] or req["commands"][0] not in passport["args"]):
        raise SystemExit("No confirmed pre-launch cancellation for " + old)
    jars = yard.checksum(root)
    if (jars != read(root / "sha256.json") or sorted(jars.values()) != sorted(f["sha256"] for f in passport["candidate"]["files"])
            or req["overlay"] != str(root / "overlay") or req["mods"] != sorted(map(str, (root / "mods").glob("*.jar")))):
        raise SystemExit("Frozen inputs differ")
    parent = yard.cache / source
    snap = read(parent / "run-inputs.json")["snapshot"]
    if (snap["id"] != "20261117-180033-6dff" or {k: snap[k] for k in ("id", "sha256")} != passport["basePack"]
            or not yard.evidence_ready(parent) or (parent / "latest.log").read_text(errors="replace").count(
                "FRONTIER HOME18 " + parents[source]) != 1):
        raise SystemExit("Invalid saved world")
    files = world_hashes(parent / "world")
    print("Cancelled before launch", old, "parent", source, len(files), "files", flush=True)
    return root, req, snap["id"], files


def run(step):
    old, source, _ = steps[step]
    root, req, snapshot, files = prepare(step)
    dest = root / ("saved-" + step)
    if not (dest / "receipt.id").exists():
        # mkdir is exclusive. Never repeat an ambiguous upload.
        dest.mkdir()
        overlay = dest / "overlay"
        shutil.copytree(root / "overlay", overlay)
        shutil.copytree(yard.cache / source / "world", overlay / "world", ignore=shutil.ignore_patterns("session.lock"))
        if files != world_hashes(overlay / "world"):
            raise SystemExit("World changed during copy")
        (dest / "world.json").write_text(json.dumps(files, indent=2))
        req.pop("after")
        req.pop("worldJob")
        req.update(overlay=str(overlay), snapshot=snapshot, note=req["note"] + " saved " + source + " cancelled " + old)
        (dest / "request.json").write_text(json.dumps(req, indent=2))
        reply = yard.mcp("stand_submit", req, 420)
        (dest / "submit.txt").write_text(reply)
        print(reply, flush=True)
        match = re.search("Задание (" + yard.pattern + ") поставлено", reply)
        if not match or match[1] in (old, source):
            raise SystemExit("Reconcile stand_jobs, do not repeat submission")
        (dest / "receipt.id").write_text(match[1])
    if source == pair:
        yard.pair_child(root, step)
    else:
        yard.resume_build(root, step)


if __name__ == "__main__":
    if len(sys.argv) != 3 or sys.argv[1] not in ("check", "recover") or sys.argv[2] not in steps:
        raise SystemExit("saved_parent.py check|recover STEP")
    (prepare if sys.argv[1] == "check" else run)(sys.argv[2])

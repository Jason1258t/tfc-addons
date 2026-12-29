"""Read-only cross-check of frozen addon_stand jobs against locally returned stand receipts."""
import hashlib
import json
from pathlib import Path
import subprocess

CACHE = Path.home() / ".cache/tfc-plans"
RUNS = """
frontier-k15-20261229-094737-5699268e
frontier-w18-20261229-094951-fb722a42
frontier-f18-20261229-095003-a21b24f5
frontier-t18-20261229-095122-63bde2a5
frontier-k17-20261229-095224-6cd89b25
frontier-w18-sow-20261229-095517-0c232ab9
frontier-f18-pump-20261229-095530-9fa3402a
frontier-k18-20261229-095542-41ee9c4b
frontier-w17-20261229-095548-ad1c7c0d
frontier-t17-20261229-100028-ed129db3
frontier-t18-care-20261229-100219-ebef0553
frontier-w18-20261229-100554-e73af937
frontier-w18-pipe-20261229-101141-9bf5b9e4
frontier-k18-fire-20261229-101250-03e0d22c
frontier-w18-sow-20261229-101410-bca70722
frontier-f46-20261229-101429-585f6830
frontier-k18-water-20261229-101807-2ef5be4a
frontier-mixed18-20261229-102623-87421113
frontier-t18-plant-20261229-103353-f800f795
frontier-multi18-20261229-104328-6daad94e
frontier-barley-20261229-104346-606d8b3b
frontier-t18-layout-20261229-104658-db1f36f0
frontier-t17-20261229-105204-6541eb91
frontier-f18-pump-20261229-105215-bddefac8
frontier-barley-drill-20261229-105224-eb475c5c
frontier-grain18-20261229-105734-a048fda0
frontier-drill-book18-20261229-105918-3624157c
frontier-irrigation-build18-20261229-110518-5c894da0
frontier-irrigation-delivery18-20261229-111348-7f4efd2e
frontier-irrigation-resume18-20261229-111359-2eb24d19
frontier-t18-layout-20261229-111420-a13c7aa2
frontier-surplus18-20261229-112659-35790661
frontier-kitchen-purchase18-20261229-112711-99c66b7b
frontier-kitchen-purchase-resume18-20261229-112843-e8cb563f
frontier-purchase-ui18-20261229-113053-053a3de3
frontier-kitchen-auto18-20261229-114619-89f36e4c
frontier-target-ui18-20261229-114634-058d8138
frontier-kitchen-pair18-20261229-115538-5ecab1a6
frontier-lots-ui18-20261229-115551-56fca48e
frontier-f46-base-20261229-115558-075c790f
frontier-tomato18-20261229-120356-120de790
frontier-pumpkin18-20261229-120402-82a4680a
frontier-t17-20261229-120408-4694af11
frontier-t18-care-20261229-120414-a3d4b6af
frontier-tomato18-20261229-123352-506bd417
frontier-pumpkin18-20261229-123410-87a246ae
frontier-dead18-20261229-123419-7793bafa
frontier-weather18-20261229-123501-53ba830c
frontier-t18-layout-20261229-123721-f19f18df
frontier-cheese18-20261229-125153-0cd8aca4
frontier-dairy-staff18-20261229-125512-60e04521
frontier-kitchen-harvest18-20261229-125519-866debfe
frontier-curd18-20261229-130217-7431579f
frontier-cheese-worker18-20261229-130230-4e8f7332
frontier-grain18-20261229-130820-5b852d9c
frontier-herd18-20261229-142602-57ace6b6
frontier-dairy-book18-20261229-142611-661e1399
frontier-irrigation-delivery18-20261229-142621-8aa8fed4
frontier-irrigation-resume18-20261229-142632-72db4f57
frontier-vat18-20261229-144021-8330259f
frontier-herd-vat18-20261229-144144-294c1d49
frontier-herd-mixed18-20261229-144154-5e95b73c
frontier-wheel18-20261229-144223-8c878d99
frontier-cheese-gouda18-20261229-144248-b08c22df
frontier-pen-ui18-20261229-144259-a584968e
frontier-kitchen-pair18-20261229-144615-32a1bd5e
frontier-carrier18-20261229-160716-c6196eaf
frontier-milk-run18-20261229-160733-7c6ba0db
frontier-milk-cart18-20261229-160742-cac8d6ab
frontier-t17-20261229-160750-26ddcdd4
frontier-dead18-20261229-160757-d3b881fd
frontier-tomato18-20261229-160805-2e146aac
frontier-dairy-staff18-20261229-160812-99cb1939
frontier-milk-cart-book18-20261229-160913-71f01580
frontier-milk-cart-ui18-20261229-160922-ff17e44a
frontier-t18-layout-20261229-161356-f07b1119
frontier-kitchen-harvest18-20261229-161532-a2312f94
frontier-cheese18-20261229-161801-9d5a5e51
frontier-milk-cart-book18-20261229-163608-85e16530
frontier-cellar18-20261229-164009-fe52f2ab
frontier-curd18-20261229-164324-6074a679
frontier-cellar-book18-20261229-164339-53815a80
frontier-cheese-service18-20261229-170246-3c1ef9b4
frontier-cheese-priority18-20261229-170341-b8459b79
frontier-cheese-manual18-20261229-171331-9975b4ff
frontier-gouda-menu18-20261229-171904-189b6564
frontier-dairy-book18-20261229-172012-e1396dd1
frontier-pizza18-20261229-174223-352a0c07
frontier-prep18-20261229-175051-801f4478
frontier-pizza-order18-20261229-183036-2c75c43e
""".split()


def read(path):
    return json.loads(path.read_text())


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def check(condition, message):
    if not condition:
        raise ValueError(message)


def verify(name):
    folder = CACHE / "addon-stand" / name
    candidate = read(folder / "candidate.json")
    commit = candidate["git"]["commit"]
    check(candidate["git"]["dirty"] == 0, name + " dirty source")
    subprocess.run(["git", "merge-base", "--is-ancestor", commit, "HEAD"], check=True)
    verdict = read(folder / "verdict.json") if (folder / "verdict.json").exists() else None
    status = "pending" if verdict is None else "accepted" if verdict["ok"] else "rejected"
    print(name, commit, "addon_stand=" + status)
    jars = {}
    for kind in ("main", "devtest"):
        jar = candidate[kind]
        digest = sha(folder / jar["file"])
        check(digest == jar["sha256"], name + " frozen " + kind)
        if verdict and kind in verdict:
            check(verdict[kind]["sha256"] == digest, name + " verdict " + kind)
        jars["mods/" + jar["file"]] = digest
        print(" ", kind, digest)
    jobs = candidate.get("jobs") or [dict(job=candidate["job"], step="client")]
    by_name = {step["step"]: step["job"] for step in jobs}
    for spec, step in zip(candidate.get("steps") or [{}], jobs, strict=True):
        job = step["job"]
        source = step.get("worldJob")
        check(source == by_name.get(spec.get("world")), job + " unexpected world")
        dest = CACHE / "stand-queue" / job
        print(" ", job, step["step"], "from", source or "new", end=" ")
        if not (dest / "result.json").exists():
            check(status != "accepted", job + " missing receipt")
            print("no local result")
            continue
        result = read(dest / "result.json")
        if status=="pending" and "tfcJob" not in result:
            print("receipt still downloading")
            continue
        # A dependent step cancelled before launch has a runId and a passport only.
        if status=="rejected" and "tfcJob" not in result and result.get("process",{}).get("status")=="cancelled":
            passport = read(dest / "passport.json")
            check(result["runId"] == passport["runId"] == job and result["verdict"]=="failed", job + " cancellation")
            args = passport["args"]
            check(source and source in result["error"] and args[args.index("--world-job")+1]==source,
                  job + " cancelled dependency")
            print("cancelled before launch, source failed")
            continue
        check(result["tfcJob"] == job, job + " identity")
        print(result["verdict"], end=" ")
        if not (dest / "candidate-manifest.json").exists() and status != "accepted":
            print("no manifest")
            continue
        files = {f["path"]: f["sha256"] for f in read(dest / "candidate-manifest.json")["files"]}
        check(jars.items() <= files.items(), job + " installed jar mismatch")
        inputs = read(dest / "run-inputs.json")
        args = inputs["args"]
        actual = args[args.index("--world-job") + 1] if "--world-job" in args else None
        check(actual == source, job + " loaded different world")
        print("jars=verified", inputs["snapshot"]["id"])
        if status == "accepted":
            check(result["verdict"] == "passed", job + " failed process")
            if spec.get("save"):
                check((dest / "world/level.dat").is_file(), job + " missing world")
        rcon = dest / "rcon.txt"
        if rcon.exists():
            print("    rcon", sha(rcon))
            for line in rcon.read_text().splitlines():
                if line.startswith("FRONTIER ") and " report" not in line:
                    print("   ", line[:600])
        elif step["step"] == "client":
            for shot in sorted(dest.rglob("*.png")):
                print("   ", shot.relative_to(dest), sha(shot))


if __name__ == "__main__":
    for index, run in enumerate(RUNS):
        if index:
            print()
        verify(run)

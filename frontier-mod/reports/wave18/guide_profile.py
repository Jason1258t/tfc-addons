"""Verify the frozen GUIDE01 inputs locally. Output is a preview, never a queue request."""
import argparse
import hashlib
import json
from pathlib import Path
import tempfile
import subprocess
from zipfile import ZipFile

from candidate import ROOT, git, inventory, require, sha
from window import read

QUESTS = Path("config/ftbquests/quests")
ASSEMBLE = ROOT / "docs/first-settlement/ftb/assemble.mjs"


def files(root, subtree=Path(".")):
    paths = list((root / subtree).rglob("*"))
    require(not any(p.is_symlink() for p in paths), f"link in {root / subtree}")
    return {p.relative_to(root).as_posix(): sha(p) for p in paths if p.is_file()}


def book_sha(table):
    lines = "".join(f"{table[name]}  {name}\n" for name in sorted(table))
    return hashlib.sha256(lines.encode()).hexdigest()


def verify_book(guide, base, toolkit):
    old = files(base, QUESTS)
    require(len(old) == guide["filesBefore"] and book_sha(old) == guide["bookBeforeSha256"],
            "different base book")
    require(old[str(QUESTS / "lang/ru_ru.snbt")] == guide["ruBeforeSha256"], "base Russian text changed")
    with tempfile.TemporaryDirectory(prefix="guide01-", dir=ROOT / "build") as directory:
        target = Path(directory) / "preview"
        subprocess.run(["node", ASSEMBLE, base / QUESTS, toolkit, target], check=True, stdout=subprocess.PIPE)
        additions = files(target)
        require(additions == guide["overlay"], "rebuilt guide differs from release overlay")
    merged = {**old, **additions}
    require(len(merged) == guide["filesAfter"] and book_sha(merged) == guide["bookAfterSha256"],
            "different resulting book")


def preview(record, base, toolkit):
    frozen = read(record)
    code = frozen["commit"]
    require(frozen == inventory(code), "frozen pair changed")
    require(not git("diff", "--name-only", code, "--", "src", "build.gradle", "gradle.properties",
                    "docs/first-settlement/ftb", "reports/guide01/simulation.json"), "inputs changed since build")
    guide = frozen["guide"]
    verify_book(guide, base, toolkit)
    jars = Path("build/wave18") / code[:8]
    overlay = Path("build/wave18/guide01-6dff")
    deps = Path("build/d1-overlay/mods")
    require(files(ROOT / deps) == frozen["dependencies"] and len(frozen["dependencies"]) == 3,
            "unexpected dependencies")
    common = {str(deps / name): value for name, value in frozen["dependencies"].items()}
    common.update({str(jars / name): value for name, value in frozen["main"].items()})
    require(len(common) == 4 and all("devtest" not in p for p in common), "unexpected player profile")
    service = {**common, **{str(jars / name): value for name, value in frozen["devtest"].items()}}
    cases = read(ROOT / "reports/guide01/simulation.json")
    start, resume = cases["frontier-guidepair18"]["steps"]
    require(start["save"] and start["name"] == resume["world"] and "world" not in start, "invalid parent")
    with ZipFile(ROOT / jars / next(iter(frozen["devtest"]))) as jar:
        def bytecode(name):
            return jar.read("frontier/devtest/" + name + ".class")
        server = bytecode("GuidePair18")
        bytecode("GuideBook18")
        client = bytecode("GuideScene18")
        for key in ("frontier-guide01", "frontier-guide-look18"):
            require(cases[key]["scene"].encode() in client, "scene missing " + key)
        require(start["expect"][0].encode() in bytecode("FirstStepsTest"), "recipe command missing")
        for step in (start, resume):
            require(step["expect"][-1].removeprefix("FRONTIER GUIDEPAIR ").encode() in server
                    and "ASSERTFAIL" in step["failOn"], "missing marker")
    return dict(previewOnly=True, commit=code, guide=guide, overlay=str(overlay),
                playerMods=common, simulationMods=service, simulation=cases)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("inventory", type=Path)
    parser.add_argument("--base", type=Path, default=Path.home() / ".cache/tfc-plans/pack")
    parser.add_argument("--toolkit", type=Path, default=Path.home() /
                        "vscodeProjects/tfc-taskmanager/node_modules/@jason1258t/ftb-quests-toolkit/dist")
    args = parser.parse_args()
    print(json.dumps(preview(args.inventory, args.base, args.toolkit), indent=2))

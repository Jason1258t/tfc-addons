"""Read-only inventory of a frozen Frontier pair and the separate GUIDE01 overlay. No stand calls."""
import hashlib
import json
from pathlib import Path
import subprocess
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[2]


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT)


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def require(ok, label):
    if not ok:
        raise ValueError(label)


def fragments(commit):
    paths = ["reports/f18/cellar-gate.json", "reports/k18/mail-journey.json", "reports/k18/mail-bag.json"]
    rescue = "reports/k18/mail-rescue.json"
    if git("ls-tree", "--name-only", commit, "--", rescue):
        paths.append(rescue)
    return paths


def inventory(head):
    commit = git("rev-parse", "--verify", head + "^{commit}").decode().strip()
    folder = ROOT / "build" / "wave18" / commit[:8]
    pair = list(folder.glob("*.jar"))
    require(len(pair) == 2, "one main and one devtest JAR required")
    main, dev = sorted(pair, key=lambda p: p.name.endswith("-devtest.jar"))
    require(dev.name == main.stem + "-devtest.jar", "different release versions")

    def read(rel):
        return git("show", f"{commit}:frontier-mod/{rel}")

    with zipfile.ZipFile(main) as mod, zipfile.ZipFile(dev) as tests:
        for archive in (mod, tests):
            require(not archive.testzip() and len(set(archive.namelist())) == len(archive.namelist()), archive.filename)
        require(not any("/devtest/" in name for name in mod.namelist()), "devtest included in main")
        for clazz in ("MailJourneyT18", "MailBagT18", "CellarGateT18", "PizzaStorageT18", "FirstStepsTest",
                      "CheeseWorkerT18", "MilkCartT18", "PizzaCounterT18"):
            require(f"frontier/devtest/{clazz}.class" in tests.namelist(), clazz)
        commands = tests.read("frontier/devtest/PizzaCounterT18.class")
        mail = {name: tests.read(name) for name in tests.namelist()
                if name.startswith("frontier/devtest/Mail") and name.endswith("T18.class")}
        resources = "src/main/resources/"
        paths = git("ls-tree", "-r", "--name-only", commit, "--", resources).decode().splitlines()
        for path in paths:
            rel = path.removeprefix(resources)
            if rel.startswith(("assets/frontier/textures/entity/", "data/frontier/easy_npc/preset/")):
                require(mod.read(rel) == read(path), rel)
        faces = json.loads(read("art/release18/people/faces.json"))
        require(len(faces) == 19 and mod.read("frontier-faces.txt").decode().splitlines() == sorted(faces), "faces")
        roles = {r["id"] for r in json.loads(mod.read("data/frontier/settlement/roles.json"))["roles"]}
        require(len(roles) == 8 and {"warehouse_keeper", "courier"} <= roles, "jobs")
        root = "assets/frontier/textures/entity/humanoid/wardrobe/"
        targets = {root + face + "/" + role + ".png" for face in faces for role in roles | {"applicant", "farmer"}}
        require(targets == {name for name in mod.namelist() if name.startswith(root) and name.endswith(".png")}, "outfits")
        for key in ("factoria_frame", "factoria_core", "market_planner", "mailbox"):
            recipe = f"data/frontier/recipe/{key}.json"
            require(mod.read(recipe) == read(resources + recipe), recipe)
    overlay = ROOT / "build" / "d1-overlay" / "mods"
    guide = json.loads(read("reports/guide01/overlay-6dff.json"))
    chapter = ROOT / "build" / "wave18" / "guide01-6dff"
    require({p.relative_to(chapter).as_posix(): sha(p) for p in chapter.rglob("*") if p.is_file()}
            == guide["overlay"], "GUIDE01 files changed")
    pinned = json.loads(read("stand.json"))["chains"]
    extra = {}
    for path in fragments(commit):
        for name, spec in json.loads(read(path)).items():
            if name.startswith("frontier-mail-"):
                case = name.removeprefix("frontier-mail-").removesuffix("18")
                test = "frontier/devtest/Mail" + ("Rescue" if case == "danger" else case.title()) + "T18.class"
                require(test in mail, name)
                for step in spec["steps"]:
                    mode = step["name"]
                    require(step["cmd"][0] == "frontier-counter18-test " + mode
                            and step["cmd"][-1] == "frontier-counter18-test report"
                            and mode.encode() in commands, "mail command " + mode)
                    for marker in step["expect"]:
                        require(marker.startswith("FRONTIER COUNTER18 ")
                                and marker.removeprefix("FRONTIER COUNTER18 ").encode() in mail[test], marker)
            if name in pinned:
                require(spec == pinned[name], "descriptor drift " + name)
            else:
                extra[name] = hashlib.sha256(read(path)).hexdigest()
            previous = set()
            for step in spec["steps"]:
                require("ASSERTFAIL" in step["failOn"] and step["expect"], step["name"])
                require("world" not in step or step["world"] in previous, "missing parent " + step["name"])
                if step["save"]:
                    previous.add(step["name"])
    return dict(commit=commit, main={main.name: sha(main)}, devtest={dev.name: sha(dev)},
                dependencies={p.name: sha(p) for p in sorted(overlay.glob("*.jar"))},
                guide=guide, standSha256=hashlib.sha256(read("stand.json")).hexdigest(), unregistered=extra)


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("candidate.py <frozen commit or recorded inventory.json>")
    ref = sys.argv[1]
    if ref.endswith(".json"):
        expected = json.loads(Path(ref).read_text())
        require(inventory(expected["commit"]) == expected, "candidate differs from inventory")
        print("PASS inventory", expected["commit"])
    else:
        print(json.dumps(inventory(ref), indent=2))

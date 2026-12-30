"""Review a proposed second Frontier window locally. This command never submits jobs."""
import argparse
import json
from pathlib import Path
from candidate import ROOT, fragments, git, inventory, require, sha

# Already accepted in the 14679cbd window. Check its declaration but never offer it again.
ACCEPTED = {"frontier-cellar-gate18": "20261230-120300-19da"}
PENDING = ("frontier-milk-cart-book18", "frontier-kitchen-pair18", "frontier-cold18")
INDUSTRY = Path.home() / ".local/share/forge-spirits/industry-handoff-20261229/industry-column-tfc"
COLD = {
    "destroy_bridge": ("a16cf929/destroy-bridge-0.2.1.jar", "0b201969c79e7a7531cd8f3691345c1ba440a0546ad8bd7f8ecc4a69083c7de2"),
    "destroy_extras": ("pages-27/destroy-extras-0.13.2.jar", "c86504852140e4da1cb54a4c048873ee26bb27c7c7992e8d5298591ad4d518f2"),
}


def read(path):
    def unique(pairs):
        table = dict(pairs)
        require(len(table) == len(pairs), f"duplicate key in {path}")
        return table
    return json.loads(path.read_text(), object_pairs_hook=unique)


def cold_inputs(guide, directory):
    peer = read(directory / "common-779513c4.json")
    require(peer["gameCommit"] == "779513c4fef33129e12053430c80737a028ce781", "Industry revision changed")
    require((peer["snapshot"], peer["manifest"]) == (guide["snapshot"], guide["manifestSha256"]),
            "different Industry snapshot")
    extras = {}
    for mod, (name, expected) in COLD.items():
        artifact = peer["artifacts"][mod]
        path = directory / name
        require(artifact["path"] == name and sha(path) == expected == artifact["sha256"],
                f"Industry artifact changed: {name}")
        extras[str(path)] = expected
    return extras


def review(record, industry):
    frozen = read(record)
    require(frozen == inventory(frozen["commit"]), "candidate differs from inventory")
    state = ROOT / "stand.json"
    chains = read(state)["chains"]
    extra = {}
    for path in fragments(frozen["commit"]):
        fragment = ROOT / path
        for name, spec in read(fragment).items():
            require(name not in extra, "duplicate declaration " + name)
            if name in frozen["unregistered"]:
                require(sha(fragment) == frozen["unregistered"][name], "changed fragment " + name)
            else:
                require(name in chains and chains[name] == spec, "unverified chain " + name)
            extra[name] = spec
    require(frozen["unregistered"].keys() <= extra.keys(), "missing declaration")
    # Only the reviewed fragments may be added to the operator's previous manifest.
    original = json.loads(git("show", frozen["commit"] + ":frontier-mod/stand.json"))
    combined = read(state)
    for name in frozen["unregistered"]:
        if name in combined["chains"]:
            require(combined["chains"].pop(name) == extra[name], "registered version differs " + name)
    require(combined == original, "other stand inputs changed")
    require(not (extra.keys() & set(PENDING)), "pending chain declared twice")
    industry_mods = cold_inputs(frozen["guide"], industry) if industry else None
    plan = {}
    for name, spec in {**extra, **{key: chains[key] for key in PENDING}}.items():
        if name in ACCEPTED:
            continue
        if name == "frontier-cold18" and not industry_mods:
            continue
        parents = set()
        steps = []
        for step in spec["steps"]:
            key = step["name"]
            require(step["kind"] == "server" and "ASSERTFAIL" in step["failOn"] and step["expect"], key)
            require(key not in steps and step["cmd"] and step["timeout"] > 0, key)
            if "world" in step:
                require(step["world"] in parents and "levelType" not in step, key)
            else:
                require(not steps and step["levelType"] == "minecraft:flat", key)
            if step["save"]:
                parents.add(key)
            steps.append(key)
        plan[name] = dict(registered=name in chains, steps=steps,
                          extraMods=industry_mods if name == "frontier-cold18" else {})
    return dict(previewOnly=True, commit=frozen["commit"], manifest=sha(state), chains=plan)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("inventory", type=Path)
    parser.add_argument("--industry", type=Path, nargs="?", const=INDUSTRY, help="also review the separate cold profile")
    args = parser.parse_args()
    print(json.dumps(review(args.inventory, args.industry), indent=2))

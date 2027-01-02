"""Read-only, pinned sources. Variant selectors do not enumerate hidden state properties."""

import hashlib
import json
import os
from pathlib import Path
from zipfile import ZipFile

from check import require
from design import ROOT, P, state

HOME = Path.home()
TFC = HOME / ".cache/tfc-plans/pack/mods/TerraFirmaCraft-NeoForge-1.21.1-4.2.9.jar"
MC = HOME / ".gradle/caches/neoformruntime/artifacts/minecraft_1.21.1_client.jar"
MOD = ROOT.parents[1] / "src/main"


def pinned(env, default, digest):
    path = Path(os.environ.get(env, default))
    require(hashlib.sha256(path.read_bytes()).hexdigest() == digest, "jar digest", path)
    return ZipFile(path)


JARS = {
    "tfc": pinned("TFC_JAR", TFC, "46582bee3ad7f9086abc648970a0d0acb62993bfa30cdaa68a7195f6daae08e3"),
    "minecraft": pinned(
        "MC_JAR", MC, "499f6897d1837516680f3114072d8106e11c9adcd933fe5cf051b551089b0c99"
    ),
}


def raw(ns, path):
    return JARS[ns].read(path) if ns in JARS else (MOD / "resources" / path).read_bytes()


def recipe(ns, path):
    return json.loads(raw(ns, f"data/{ns}/recipe/{path}.json"))


def verify():
    require(
        'BLOCKS.register("factoria_core",' in (MOD / "java/frontier/Frontier.java").read_text(),
        "core registration",
    )
    ids = set()
    for entry in P.values():
        ns, name = entry["id"].split(":")
        ids.add(entry["id"])
        source = json.loads(raw(ns, f"assets/{ns}/blockstates/{name}.json"))
        raw(ns, f"assets/{ns}/models/item/{name}.json")
        for turn in range(4):
            actual = state(entry, turn)
            if "variants" in source:
                require(
                    any(
                        all(
                            prop in actual.replace("[", ",").replace("]", ",").split(",")
                            for prop in key.split(",")
                            if prop
                        )
                        for key in source["variants"]
                    ),
                    "variant",
                    actual,
                )
            else:
                require(
                    "multipart" in source
                    and "bookshelf" in name
                    and all(k in str(source) for k in entry["state"]),
                    "multipart",
                    name,
                )
    rod = recipe("tfc", "anvil/metal/rod/wrought_iron")
    require(
        rod["ingredient"] == {"tag": "c:ingots/wrought_iron"}
        and rod["tier"] == 3
        and rod["result"] == {"count": 2, "id": "tfc:metal/rod/wrought_iron"},
        "rod",
    )
    for name, n, boards in [("factoria_frame", 4, 6), ("factoria_core", 1, 5)]:
        r = recipe("frontier", name)
        keys = [r["key"][s] for s in "".join(r["pattern"]) if s != " "]
        require(
            r["result"]["count"] == n
            and keys.count({"item": rod["result"]["id"]}) == 2
            and keys.count({"tag": "minecraft:planks"}) == boards,
            "core recipe",
        )
    print(f"PASS {len(ids)} IDs, {len(P)} symbols × 4 rotations, JAR hashes and iron recipes")


if __name__ == "__main__":
    verify()

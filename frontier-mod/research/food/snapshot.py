"""Inventory of F0 inputs. Prints JSON. Never writes to the pack."""

import hashlib
import json
import re
import sys
import zipfile
from pathlib import Path


def sha(path):
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def group(root, paths):
    entries = {p.relative_to(root).as_posix(): sha(p) for p in paths if p.is_file()}
    return {
        "count": len(entries),
        "sha256": hashlib.sha256(json.dumps(entries, sort_keys=True).encode()).hexdigest(),
    }


def snapshot(root):
    meta = json.loads((root / ".tfc-fetch.json").read_text())
    mods = sorted((root / "mods").glob("*.jar"))
    selected = re.compile(
        r"^(TerraFirmaCraft-|Firmalife-|firmalifehardcore-|TFC-Real-World-|"
        r"tfcr-fixes-|kubejs[_-]|tfctrough-|cuisinetfc-|ktfcc-|farmerstfc-|"
        r"kaleidoscope|FarmersDelight-)",
        re.IGNORECASE,
    )
    layers = [
        "kubejs/startup_scripts",
        "kubejs/server_scripts",
        "kubejs/data",
        "world/datapacks",
        "resourcepacks",
        "global_packs",
        "datapacks",
    ]
    configs = ["tfc-server", "tfc-common", "firmalife-server", "firmalifehardcore-server", "global_packs"]
    files = [root / "config" / (s + ".toml") for s in configs] + [root / "world/data/tfc_calendar.dat"]
    paths = re.compile(
        r"data/(?:tfc|firmalife|c)/(?:recipe/.*(?:milk_vinegar|curdled_milk|food/cheese|"
        r"food/milk_curd|soup_[345]|gouda_wheel|cheesecloth|climate_station)|"
        r"tags/(?:item/(?:bowls|soup_bowls|usable_in_soup|high_quality_cloth|tools/knife|foods/vegetable|cow_food)|"
        r"fluid/(?:usable_in_wooden_bucket|ingredients|hydrating|milks)|entity_type/drops_.*rennet)|"
        r"tfc/(?:climate_range/crop|food)/(?:carrot|cabbage|milk_curd|soup)|"
        r"loot_table/blocks/(?:wild_)?crop/(?:carrot|cabbage))\.json"
    )
    hits = {}
    for p in mods + sorted((root / "resourcepacks").glob("*.zip")):
        with zipfile.ZipFile(p) as z:
            for n in z.namelist():
                if paths.fullmatch(n):
                    hits.setdefault(n, []).append(p.name)
    for p in (root / "kubejs/data").rglob("*.json"):
        n = p.relative_to(root / "kubejs").as_posix()
        if paths.fullmatch(n):
            hits.setdefault(n, []).append("kubejs")
    return {
        "snapshot": meta["snapshot"],
        "mc": meta["mc"],
        "loader": meta["loader"],
        "mods": group(root, mods),
        "jars": {p.name: sha(p) for p in mods if selected.search(p.name)},
        "layers": {s: group(root, (root / s).rglob("*")) for s in layers},
        "config": {p.relative_to(root).as_posix(): sha(p) for p in files},
        "resourceProviders": hits,
    }


if __name__ == "__main__":
    print(json.dumps(snapshot(Path(sys.argv[1])), indent=2, sort_keys=True))

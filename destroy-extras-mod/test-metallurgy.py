"""Regenerate M13 in isolation so optional mod conditions survive the next generation."""
import json
from pathlib import Path
import shutil
import subprocess
import sys
from tempfile import TemporaryDirectory

addon = Path(__file__).resolve().parent
resources = Path("src/main/resources")
recipes = resources / "data/destroy_extras/recipe/metallurgy"

with TemporaryDirectory() as tmp:
    root = Path(tmp)
    (root / "art").mkdir()
    script = shutil.copy(addon / "art/generate_metallurgy.py", root / "art")
    lang = root / resources / "assets/destroy_extras/lang"
    lang.mkdir(parents=True)
    for locale in ("en_us", "ru_ru"):
        (lang / f"{locale}.json").write_text("{}")
    subprocess.run([sys.executable, script], cwd=root, check=True)
    generated = root / recipes
    digest = json.loads((generated / "bayer_digest.json").read_text())
    if {"type": "neoforge:mod_loaded", "modid": "tfc_ie_addon"} not in digest.get("neoforge:conditions", []):
        sys.exit("bayer_digest must require TFC-IE Crossover")
    for recipe in generated.glob("*.json"):
        if recipe.read_bytes() != (addon / recipes / recipe.name).read_bytes():
            sys.exit(f"Generated recipe differs from {recipe.name}")

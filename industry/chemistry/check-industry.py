"""Verify the frozen 6dff delta and rehearse a file rollback without editing the input pack."""
import argparse
import hashlib
import json
from pathlib import Path
import shutil
import tempfile
import tomllib
import zipfile

LOCK = json.loads(Path(__file__).with_name("industry-6dff.json").read_bytes())
FILES = LOCK["files"]
BEFORE = {f["rollback"]["path"]: f["rollback"]["sha256"] for f in FILES.values()}
AFTER = {path: f["sha256"] for path, f in FILES.items()}
MODS = {"destroy_bridge", "destroy_extras", "ee_extras"}


def verify(directory, expected, *, exact=False):
    if exact:
        actual = {p.relative_to(directory).as_posix() for p in directory.rglob("*") if p.is_file()}
        if actual != expected.keys():
            raise ValueError(f"Unexpected or missing files: {actual ^ expected.keys()}")
    for path, digest in expected.items():
        src = directory / path
        if not src.is_file() or hashlib.sha256(src.read_bytes()).hexdigest() != digest:
            raise ValueError(f"Wrong or missing input: {src}")
    # A renamed duplicate can also register the same modId.
    found = {}
    for jar in (directory / "mods").glob("*.jar"):
        with zipfile.ZipFile(jar) as archive:
            try:
                meta = archive.read("META-INF/neoforge.mods.toml")
            except KeyError:
                continue
            for mod in tomllib.loads(meta.decode("utf-8-sig")).get("mods", []):
                name = mod["modId"]
                if name in MODS:
                    if name in found or "mods/" + jar.name not in expected:
                        raise ValueError(f"Unexpected {name} in {jar}")
                    found[name] = jar.name
    if found.keys() != MODS:
        raise ValueError(f"Missing modIds: {MODS - found.keys()}")


def copy_set(src, dst, paths):
    for path in paths:
        (dst / path).parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(src / path, dst / path)


def rehearse(base, delta):
    verify(base, BEFORE)
    verify(delta, AFTER, exact=True)
    with tempfile.TemporaryDirectory() as tmp:
        stage = Path(tmp) / "stage"
        backup = Path(tmp) / "backup"
        copy_set(base, stage, BEFORE)
        copy_set(stage, backup, BEFORE)
        verify(backup, BEFORE, exact=True)
        for previous in BEFORE.keys() - AFTER.keys():
            (stage / previous).unlink()
        copy_set(delta, stage, AFTER)
        verify(stage, AFTER, exact=True)
        for replacement in AFTER.keys() - BEFORE.keys():
            (stage / replacement).unlink()
        copy_set(backup, stage, BEFORE)
        verify(stage, BEFORE, exact=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("delta", type=Path, help="directory with only mods/ and kubejs/ from the candidate")
    parser.add_argument("--base", type=Path, help="optional pack directory with the original five files")
    args = parser.parse_args()
    if args.base:
        rehearse(args.base, args.delta)
        print("6dff: five base files -> five replacements -> five originals, SHA-256 OK")
    else:
        verify(args.delta, AFTER, exact=True)
        print("6dff: three mods and two scripts, SHA-256 OK")

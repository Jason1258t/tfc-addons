"""Run packaged jars in isolated worlds on an installed NeoForge server (JDK 21, Unix)."""
import hashlib
import json
import os
from pathlib import Path
import subprocess
import time
from tempfile import TemporaryDirectory
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
CACHE = Path.home() / ".cache/tfc-plans"
MODS = Path(os.getenv("MODS", CACHE / "pack/mods")).resolve()
SERVER = Path(os.getenv("NEOFORGE_SERVER", CACHE / "stand/neoforge-21.1.251")).resolve()
ARGS = "libraries/net/neoforged/neoforge/21.1.251/unix_args.txt"


def addons(name):
    folder = ROOT / (name + "-tools-mod")
    card = json.loads((folder / "addon.json").read_text())
    old = MODS / card["jar"]
    if hashlib.sha256(old.read_bytes()).hexdigest() != card["sha256"]:
        raise ValueError(f"Unexpected release: {old}")
    new, = (folder / "build/libs").glob(f"{name}-tools-*.jar")
    with ZipFile(old) as release, ZipFile(new) as candidate:
        if f"{name}/tools/belt/BeltItem.class" not in candidate.namelist():
            raise ValueError(f"Missing private belt core: {new}")
        for path in release.namelist():
            if path.startswith(("assets/", "data/")) and release.read(path) != candidate.read(path):
                raise ValueError(f"Changed resource: {path}")
    return old, new


def run(world, jars, items, write):
    mods = world / "mods"
    mods.mkdir(exist_ok=True)
    for link in mods.glob("*.jar"):
        link.unlink()
    for jar in jars:
        (mods / jar.name).symlink_to(jar)
    commands = ["forceload add 0 0"]
    if write:
        commands.append("setblock 0 80 0 minecraft:barrel")
        for slot, item in enumerate(items):
            commands.append(f"item replace block 0 80 0 container.{slot} with {item}")
    commands.append("data get block 0 80 0 Items")
    for slot, item in enumerate(items):
        commands.append(f"execute if items block 0 80 0 container.{slot} {item} run say VERIFIED-{slot}")
    commands.append("stop")
    # Console commands queued before Done have no level in their command source.
    log = world / "console.log"
    with log.open("w") as output, subprocess.Popen(
        ["java", "-Xmx1536m", "@" + ARGS, "nogui"], cwd=world,
        stdin=subprocess.PIPE, stdout=output, stderr=subprocess.STDOUT, text=True
    ) as server:
        try:
            for _ in range(600):
                if server.poll() is not None:
                    break
                if "Done (" in log.read_text():
                    server.communicate("\n".join(commands) + "\n", timeout=60)
                    break
                time.sleep(0.2)
        finally:
            if server.poll() is None:
                server.kill()
    console = log.read_text()
    if server.returncode or any(f"[Server] VERIFIED-{i}" not in console for i in range(len(items))):
        raise RuntimeError(console[-5000:])
    print("PASS", "write" if write else "read", *(jar.name for jar in jars), flush=True)


def check(before, after, items):
    with TemporaryDirectory(prefix="belt-check-") as tmp:
        world = Path(tmp)
        (world / "libraries").symlink_to(SERVER / "libraries", target_is_directory=True)
        (world / "eula.txt").write_text("eula=true\n")
        (world / "server.properties").write_text(
            "server-ip=127.0.0.1\nserver-port=0\nonline-mode=false\nlevel-type=minecraft:flat\n"
            'generator-settings={"layers":[{"block":"minecraft:bedrock","height":1}],"biome":"minecraft:plains"}\n'
            "view-distance=3\nsimulation-distance=3\ngenerate-structures=false\n")
        run(world, before, items, True)
        if after:
            run(world, after, items, False)


if __name__ == "__main__":
    old_builder, builder = addons("builder")
    old_miner, miner = addons("miner")
    curios, = MODS.glob("curios-neoforge-*.jar")
    gecko, = MODS.glob("geckolib-neoforge-*.jar")
    samples = ["dirt", "gravel", "sand", "coal", "stone", "clay", "flint", "gold_ingot", "iron_ingot"]
    contents = json.dumps([{"slot": i, "item": {"id": "minecraft:" + name, "count": 1}}
                           for i, name in enumerate(samples)], separators=(",", ":"))
    builder_items = ["builder_tools:builder_belt[builder_tools:enabled=false]"]
    miner_items = [
        f"miner_tools:miner_belt[miner_tools:filter={contents},miner_tools:belt_settings=33,miner_tools:enabled=false]",
        f"miner_tools:miner_belt[miner_tools:filter={contents},miner_tools:any_variant=false]",
        "miner_tools:miner_helmet[miner_tools:energy=54321,miner_tools:lamp_on=true,miner_tools:lit=true,minecraft:damage=17]",
    ]
    check([old_builder, old_miner, curios, gecko], [builder, miner, curios, gecko], builder_items + miner_items)
    check([builder, curios], None, builder_items)
    check([miner, gecko], None, miner_items)

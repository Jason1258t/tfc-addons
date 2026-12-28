"""Re-read the class index through the local tfc-pack server. No source dumps in Git."""

import json
import os
import subprocess
import sys
from pathlib import Path

tools = Path(os.environ.get("TOOLS", Path.home() / "vscodeProjects/tfc-taskmanager"))
classes = json.loads((Path(__file__).parent / "evidence/mcp.json").read_text())


def call(tool, args):
    return subprocess.check_output(
        ["node", str(tools / "scripts/mcp-call.mjs"), "tfc-pack", tool, json.dumps(args)], text=True
    )


unknown = set(sys.argv[1:]) - {name.split(".")[-1] for name in classes}
if unknown:
    raise ValueError(f"Unknown classes: {sorted(unknown)}")
for name, details in classes.items():
    if len(sys.argv) > 1 and name.split(".")[-1] not in sys.argv[1:]:
        continue
    text = call("decompile", {"class": name, "limit": 2000})
    header = text.splitlines()[0]
    if not header.startswith(name + " — " + details["jar"]) or f"{details['lines']} строк" not in header:
        raise ValueError(header)
    print(header, flush=True)
    if "directMixins" in details:
        first = call("mixins", {"target": name}).splitlines()[0]
        if first != f"{name} — миксинов: {details['directMixins']}":
            raise ValueError(first)
        print(first)

"""Print a small log extract. Exclude machine-local paths and unrelated messages."""

import re
import sys
from pathlib import Path

path = Path(sys.argv[1])
log = path if path.is_file() else path / "logs/latest.log"
lines = log.read_text(errors="replace").splitlines()
markers = re.compile(
    r'Found mod file "(?:frontier-|foodprobe|Firmalife-|firmalifehardcore-|TerraFirmaCraft-|TFC-Real-World|'
    r"tfcr-fixes-|easy_npc|CreateNumismatics|kubejs[_-])|"
    r"Added [0-9]+ recipes|Loaded [0-9]+ recipes|Starting Minecraft server on|Done \(|Removed 3 recipes|"
    r"Skipping recipe (?:tfc:barrel/(?:food/cheese|milk_vinegar|curdled_milk)|firmalife:crafting/climate_station)|"
    r"Stopping server$|All dimensions are saved|CellarTracker.*Discovered new space"
)
for line in lines:
    if markers.search(line):
        print(line.split(" [locator:")[0])
print("RecipeManager parse errors:", sum("Error parsing recipe " in line for line in lines))
if path.is_file():
    sys.exit(0)
for line in (path / "logs/kubejs/server.log").read_text(errors="replace").splitlines():
    if "Error in '" in line:
        print(line[:220].rstrip())

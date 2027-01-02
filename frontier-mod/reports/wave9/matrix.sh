#!/bin/bash
# Run only with the W9 build or its successor and the three pinned overlay jars.
set -euo pipefail
cd "$(dirname "$0")/../.."
A="${FRONTIER_BUILD:-$PWD}"
O="$PWD/build/d1-overlay"
T="${TFC_SCRIPTS_DIR:-$HOME/vscodeProjects/tfc-taskmanager}"
shasum -a 256 "$A"/build/libs/*.jar "$O"/mods/*.jar
args=$(node - "$A" "$O" <<'JS'
const [a,overlay]=process.argv.slice(2);
const job="20261228-153124-dbf0";
const mods=["","-devtest"].map(s=>a+"/build/libs/frontier-0.1.0-beta.1"+s+".jar");
console.log(JSON.stringify({kind:"server",worldJob:job,after:job,mods,overlay,
  commands:["frontier-matrix start","sleep 20","frontier-matrix report"],failOn:["ASSERTFAIL"],
  timeout:1800,note:"Frontier T3 · две площадки, паузы 0/1/40 тиков и контроль"}));
JS
)
cd "$T"
node scripts/mcp-call.mjs tfc-pack stand_submit "$args" --timeout 340

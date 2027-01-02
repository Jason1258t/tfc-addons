#!/bin/bash
# Submit once per candidate. Record the id before collecting. Never retry a submission on a timeout.
set -euo pipefail
cd "$(dirname "$0")/../.."
A="$PWD"
T="${TFC_SCRIPTS_DIR:-$HOME/vscodeProjects/tfc-taskmanager}"
export JAVA_HOME="$HOME/.gradle/local-tools/jdk21/Contents/Home"
export PATH="$JAVA_HOME/bin:$PATH"
export TFC_PLATFORM_JAR="$A/build/moddev/artifacts/neoforge-21.1.251.jar"
case "$1" in
  judge) exec bash reports/d1/reproduce.sh judge "$2";;
  journey|glass) kind=chain;;
  book|windows|road|crew|move) kind=scene;;
  *) echo "Use journey, glass, book, windows, road, crew, move or judge JOB";exit 1;;
esac
J="$T/.cache/mcp/candidates"
O="$A/build/home18-overlay"
mkdir -p "$O/mods"
cp "$J/easy_npc-neoforge-1.21.1-7.20.0.jar" "$J/easy_npc_config_ui-neoforge-1.21.1-7.20.0.jar" \
   "$J/CreateNumismatics-1.1.0+neoforge-mc1.21.1.jar" "$O/mods/"
git rev-parse HEAD
shasum -a 256 build/libs/*.jar "$O"/mods/*.jar
cd "$T"
node scripts/mcp-call.mjs tfc-pack addon_stand \
  "{\"addon\":\"$A\",\"$kind\":\"frontier-home18-$1\",\"overlay\":\"$O\",\"build\":false}" --timeout 420

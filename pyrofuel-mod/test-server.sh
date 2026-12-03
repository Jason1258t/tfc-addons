#!/usr/bin/env bash
# Проверка аддона на сервере разработки (NeoForge + TFC, Patchouli, IE из libs/, плоский мир, RCON 25604).
# Без аргументов — сценарий из README («Что проверено»); с аргументами — эти команды. KEEP=1 — не стирать мир.
set -euo pipefail
cd "$(dirname "$0")"
RCON_PORT="${RCON_PORT:-25604}"
SERVER_PORT="${SERVER_PORT:-25605}"
python3 ../check-test-ports.py "$RCON_PORT" "$SERVER_PORT"
export JAVA_HOME="${JAVA_HOME:-$HOME/.gradle/local-tools/jdk21/Contents/Home}"
[ -d libs ] || ./libs.sh
if [ -z "${KEEP:-}" ]; then rm -rf run; fi
mkdir -p run/mods
rm -f run/mods/*.jar
cp libs/*.jar run/mods/
echo 'eula=true' > run/eula.txt
cat > run/server.properties <<P
level-type=minecraft\\:flat
online-mode=false
spawn-protection=0
generate-structures=false
enable-rcon=true
rcon.port=${RCON_PORT}
rcon.password=check
server-port=${SERVER_PORT}
P
if [ $# -eq 0 ]; then
  set -- 'pyrotest setup' 'sleep 4' 'pyrotest report' 'pyrotest empty' 'sleep 2' 'pyrotest stopped'
fi
./gradlew runServer --console=plain > run/check.log 2>&1 &
GRADLE=$!
SERVER_PID=$GRADLE python3 rcon.py "$RCON_PORT" check 'forceload add -16 -16 16 16' "$@" 'stop' | tee run/results.txt
wait $GRADLE
grep -E "PYROTEST|ERROR|Exception|Caused by" run/check.log | head -40 || true

if grep -E 'PYROTEST FAIL|unexpected error|No value present' run/results.txt; then exit 1; fi

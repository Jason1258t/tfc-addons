#!/usr/bin/env bash
# Проверка регистрации и установки блоков на отдельном сервере NeoForge. KEEP=1 сохраняет мир.
set -euo pipefail
cd "$(dirname "$0")"
RCON_PORT="${RCON_PORT:-25614}"
SERVER_PORT="${SERVER_PORT:-25615}"
python3 ../check-test-ports.py "$RCON_PORT" "$SERVER_PORT"
export JAVA_HOME="${JAVA_HOME:-$HOME/.gradle/local-tools/jdk21/Contents/Home}"
if [ -z "${KEEP:-}" ]; then rm -rf run; fi
mkdir -p run/mods
rm -f run/mods/*.jar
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
  set -- 'setblock 0 4 0 frontier:factoria_core[facing=north,formed=true]' \
    'setblock 1 4 0 frontier:factoria_frame[formed=true]' \
    'setblock 2 4 0 frontier:factoria_roof[formed=true]' \
    'setblock 3 4 0 frontier:market_stall[facing=east]'
fi
./gradlew runServer --console=plain > run/check.log 2>&1 &
GRADLE=$!
SERVER_PID=$GRADLE python3 rcon.py "$RCON_PORT" check 'forceload add -16 -16 48 48' "$@" 'stop' || true
wait $GRADLE || true
grep -E "ERROR|Exception|Caused by|frontier" run/check.log | grep -v "^\s*at " | head -30 || true

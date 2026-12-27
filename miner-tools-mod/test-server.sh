#!/usr/bin/env bash
# Проверка мода на настоящем сервере (среда разработки NeoForge + Curios, GeckoLib и Immersive Engineering из jar
# сборки): плоский мир, через RCON команды проверочного мода (src/devtest): /belttest — подбор с поясом, слот Curios,
# окно фильтра; /helmettest — каска (заряд, фонарь, свет, урон), с зарядной станцией IE и наковальнями. Потом сервер
# останавливается. С аргументами — выполняет их вместо этого. PORT — порт RCON (по умолчанию 25610), игры — PORT + 100.
set -euo pipefail
cd "$(dirname "$0")"
# PORT — прежнее имя RCON_PORT; игровой порт по умолчанию на 100 больше.
RCON_PORT="${RCON_PORT:-${PORT:-25610}}"
SERVER_PORT="${SERVER_PORT:-$((RCON_PORT + 100))}"
python3 ../check-test-ports.py "$RCON_PORT" "$SERVER_PORT"
export JAVA_HOME="${JAVA_HOME:-$HOME/.gradle/local-tools/jdk21/Contents/Home}"
[ -d libs ] || ./libs.sh
rm -rf run
mkdir -p run/mods
cp libs/geckolib-neoforge-*.jar run/mods/
if [ "${NO_CURIOS:-0}" != 1 ]; then cp libs/curios-neoforge-*.jar run/mods/; fi
# IE — для проверки зарядной станции (каске для работы не нужен)
MODS="${MODS:-${TFC_MODS_DIR:-${TFC_PACK_CACHE:-$HOME/.cache/tfc-plans/pack}/mods}}"
cp "$MODS"/ImmersiveEngineering-*.jar run/mods/
echo 'eula=true' > run/eula.txt
cat > run/server.properties <<P
level-type=minecraft\\:flat
online-mode=false
server-port=${SERVER_PORT}
spawn-protection=0
generator-settings={"layers":[{"block":"minecraft:bedrock","height":1},{"block":"minecraft:dirt","height":2},{"block":"minecraft:grass_block","height":1}],"biome":"minecraft:plains"}
generate-structures=false
enable-rcon=true
rcon.port=${RCON_PORT}
rcon.password=check
P
./gradlew runServer --console=plain > run/check.log 2>&1 &
GRADLE=$!
if [ $# -eq 0 ]; then
  set -- 'belttest' 'helmettest' 'helmettest charge' 'sleep 7' 'helmettest chargereport' \
    'helmettest anvil' 'sleep 4' 'helmettest anvilreport'
fi
SERVER_PID=$GRADLE python3 rcon.py "$RCON_PORT" check 'forceload add 0 0' "$@" 'stop' | tee run/rcon.log
wait "$GRADLE"
if grep -q '^FAIL ' run/rcon.log; then exit 1; fi
grep -E "ERROR|Exception|Caused by|miner_tools" run/check.log | grep -v "^\s*at " | head -30 || true

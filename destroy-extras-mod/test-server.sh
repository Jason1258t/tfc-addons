#!/usr/bin/env bash
# Воспроизводимый dedicated server M2. Сервер останавливается после RCON-сценария; FAIL даёт ненулевой код.
set -euo pipefail
cd "$(dirname "$0")"
RCON_PORT="${RCON_PORT:-25606}"
SERVER_PORT="${SERVER_PORT:-25607}"
python3 ../check-test-ports.py "$RCON_PORT" "$SERVER_PORT"
export JAVA_HOME="${JAVA_HOME:-$HOME/.gradle/local-tools/jdk21/Contents/Home}"
PROFILE="${PROFILE:-minimal}"
case "$PROFILE" in minimal|bare|thermal|sable|separation) ;; *) echo "Неизвестный PROFILE=$PROFILE" >&2; exit 2 ;; esac
RUN_DIR="${RUN_DIR:-run}"
export RUN_DIR
if [ -z "${SKIP_LIBS:-}" ]; then
  ./libs.sh
fi
./gradlew jar bridgeJar --console=plain
if [ -z "${KEEP:-}" ]; then rm -rf "$RUN_DIR"; fi
mkdir -p "$RUN_DIR/mods"
rm -f "$RUN_DIR/mods"/*.jar
for jar in ImmersiveEngineering-1.21.1-12.4.2-194.jar create-1.21.1-6.0.10.jar electroenergetics-1.21.1-1.1.2.jar TerraFirmaCraft-NeoForge-1.21.1-4.2.9.jar Patchouli-1.21.1-93-NEOFORGE.jar destroy-1.21.1-0.4.6-eligibbs.jar petrolpark-1.21.1-1.5.11.jar; do
  cp "libs/$jar" "$RUN_DIR/mods/"
done
MODS="${MODS:-${TFC_MODS_DIR:-${TFC_PACK_CACHE:-$HOME/.cache/tfc-plans/pack}/mods}}"
if [ "$PROFILE" != bare ]; then
  cp "$MODS/Firmalife-NeoForge-1.21.1-3.0.14.jar" libs/ee-extras-*.jar "$RUN_DIR/mods/"
fi
if [ "$PROFILE" = separation ]; then
  cp "$MODS/createdieselgenerators-1.21.1-1.3.8.jar" "$RUN_DIR/mods/"
fi
if [ "$PROFILE" = thermal ]; then
  cp "$MODS/woodencog-1.2.18-1.21.1-TFCR.jar" \
    "$MODS/TFC-IE-Crossover-NeoForge-1.21.1-2.1.3.jar" "$RUN_DIR/mods/"
  cp libs/ie-extras-*.jar "$RUN_DIR/mods/"
fi
if [ "$PROFILE" = sable ]; then cp "$MODS/sable-neoforge-1.21.1-2.0.5.jar" "$RUN_DIR/mods/"; fi
BRIDGE_VERSION=$(sed -n 's/^mod_version=//p' ../destroy-bridge-mod/gradle.properties)
VERSION=$(sed -n 's/^mod_version=//p' gradle.properties)
cp "${BRIDGE_JAR:-build/bridge/destroy-bridge-$BRIDGE_VERSION.jar}" "$RUN_DIR/mods/"
cp "${OLD_JAR:-build/libs/destroy-extras-$VERSION.jar}" "$RUN_DIR/mods/"
{
  echo "profile=$PROFILE"
  shasum -a 256 "$RUN_DIR/mods"/*.jar
} > "$RUN_DIR/manifest.txt"
echo 'eula=true' > "$RUN_DIR/eula.txt"
cat > "$RUN_DIR/server.properties" <<P
level-type=minecraft\\:flat
server-ip=127.0.0.1
online-mode=false
spawn-protection=0
generate-structures=false
enable-rcon=true
rcon.port=${RCON_PORT}
server-port=${SERVER_PORT}
rcon.password=check
sync-chunk-writes=true
P
if [ $# -eq 0 ]; then
  set -- 'destroytest environment' 'destroyextratest environment' 'destroyextratest dependencies'
fi
./gradlew runServer --console=plain > "$RUN_DIR/check.log" 2>&1 &
GRADLE=$!
cleanup() {
  if kill -0 "$GRADLE" 2>/dev/null; then
    SERVER_PID="$GRADLE" python3 rcon.py "$RCON_PORT" check stop >/dev/null 2>&1 || kill "$GRADLE" 2>/dev/null || true
  fi
}
trap cleanup EXIT
set +e
SERVER_PID=$GRADLE python3 rcon.py "$RCON_PORT" check 'forceload add -16 -16 16 16' "$@" 'stop' 2>&1 | tee "$RUN_DIR/results.txt"
RCON_STATUS=${PIPESTATUS[0]}
wait "$GRADLE"
SERVER_STATUS=$?
set -e
trap - EXIT
grep -E 'DESTROYEXTRATEST|ERROR|FATAL|Exception|Caused by' "$RUN_DIR/check.log" | head -100 || true
STATUS=0
if [ "$RCON_STATUS" -ne 0 ] || [ "$SERVER_STATUS" -ne 0 ]; then STATUS=1; fi
if grep -E 'DESTROYTEST FAIL|DESTROYEXTRATEST FAIL|Failed to load datapack reaction|ETCHING FAIL|FLUIDINTERFACE FAIL|Unknown (or incomplete )?command|No value present' "$RUN_DIR/results.txt" "$RUN_DIR/check.log"; then STATUS=1; fi
if [ -z "${OLD_JAR:-}" ] && grep -E 'Parsing error loading recipe destroy_extras:' "$RUN_DIR/check.log"; then STATUS=1; fi
if [ "$PROFILE" = bare ] && grep -E 'Parsing error loading recipe|\((ee_extras|ie_extras|jei|emi|firmalife|tfc_ie_addon)\)$' "$RUN_DIR/check.log"; then STATUS=1; fi
if grep -E 'FATAL|Failed to start the minecraft server|Mod loading has failed' "$RUN_DIR/check.log"; then STATUS=1; fi
case " $* " in *' destroyextratest assert '*|*' destroyextratest environment '*|*' destroyextratest dependencies '*) grep -q 'DESTROYEXTRATEST PASS' "$RUN_DIR/results.txt" || STATUS=1 ;; esac
case " $* " in *' etchingtest '*) grep -q 'ETCHING ALL PASS' "$RUN_DIR/results.txt" || STATUS=1 ;; esac
case " $* " in *' destroytest environment '*|*' destroytest assert '*) grep -q 'DESTROYTEST PASS' "$RUN_DIR/results.txt" || STATUS=1 ;; esac
exit "$STATUS"

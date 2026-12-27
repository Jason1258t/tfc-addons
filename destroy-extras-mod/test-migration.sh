#!/usr/bin/env bash
# Два настоящих JAR до и после остановки. Не использует мир игрока.
set -euo pipefail
cd "$(dirname "$0")"
MODS="${MODS:-${TFC_MODS_DIR:-${TFC_PACK_CACHE:-$HOME/.cache/tfc-plans/pack}/mods}}"
old_bridge="${BRIDGE_JAR:-$MODS/destroy-bridge-0.2.0.jar}"
old_extras="${OLD_JAR:-$MODS/destroy-extras-0.11.1.jar}"
for jar in "$old_bridge" "$old_extras"; do
  [ -f "$jar" ] || { echo "Не найден старый JAR: $jar (задайте BRIDGE_JAR и OLD_JAR)" >&2; exit 1; }
done
unset KEEP BRIDGE_JAR OLD_JAR
RUN_DIR=$(mktemp -d run-migration.XXXXXX)
export RUN_DIR
export PROFILE=minimal
echo "Стенд: $RUN_DIR"
# EE может сделать ещё один тик после отключения. Фиксируем уже остановленную машину.
KEEP=1 OLD_JAR="$old_extras" BRIDGE_JAR="$old_bridge" ./test-server.sh \
  'destroyextratest environment' 'destroyextratest build' 'destroyextratest power 300' \
  'sleep 4' 'destroyextratest power 0' 'sleep 1' 'destroyextratest restartcase' \
  'destroyextratest report' 'save-all flush'
grep -q 'DESTROYEXTRATEST PASS 1/1' "$RUN_DIR/results.txt"
grep -q 'WAITING_FOR_POWER progress=[1-9]' "$RUN_DIR/results.txt"
mkdir "$RUN_DIR/before"
cp "$RUN_DIR"/{results.txt,check.log,manifest.txt,world/data/simulated_devices.dat} "$RUN_DIR/before/"
KEEP=1 SKIP_LIBS=1 ./test-server.sh 'destroytest environment' 'destroyextratest dependencies' \
  'destroyextratest environment' 'sleep 2' 'destroyextratest report' 'destroyextratest assert persisted' \
  'destroyextratest power 300' 'sleep 10' 'destroyextratest report' 'destroyextratest assert normal'
grep -q 'DESTROYEXTRATEST PASS 5/5' "$RUN_DIR/results.txt"
grep -q 'DESTROYEXTRATEST PASS 7/7' "$RUN_DIR/results.txt"
grep -q 'DESTROYEXTRATEST PASS 13/13' "$RUN_DIR/results.txt"
python3 - "$RUN_DIR" <<'PY'
import gzip, pathlib, sys
root = pathlib.Path(sys.argv[1])
def digest(stage, name):
    lines = (stage / 'manifest.txt').read_text().splitlines()
    [sha] = [line.split()[0] for line in lines if f'/mods/destroy-{name}-' in line]
    return sha

for name in ('bridge', 'extras'):
    if digest(root / 'before', name) == digest(root, name):
        sys.exit(f'JAR destroy-{name} не был заменён')
key = b'destroy_bridge:process_power'
counts = [gzip.decompress((root / path / 'simulated_devices.dat').read_bytes()).count(key)
          for path in ('before', 'world/data')]
if counts[0] == 0 or counts[0] != counts[1]:
    sys.exit(f'Изменилось число записей EE {key}: {counts}')
print(f'Сохранено записей EE {key.decode()}: {counts[0]}')
PY

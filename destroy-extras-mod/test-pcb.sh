#!/usr/bin/env bash
# Одноразовый мир. Фиксируем промежуточную партию и проверяем её после обычного stop.
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p build
export RUN_DIR="$(mktemp -d "$PWD/build/pcb-XXXXXXXX")"
export PROFILE=minimal RCON_PORT="${RCON_PORT:-25746}" SERVER_PORT="${SERVER_PORT:-25747}"
echo "PCB $RUN_DIR"
capture_phase() {
    local phase="$1"
    shift
    ./test-server.sh "$@"
    for file in results.txt manifest.txt check.log; do
        cp "$RUN_DIR/$file" "$RUN_DIR/$phase-$file"
    done
    if grep 'PCB ERROR' "$RUN_DIR/results.txt"; then exit 1; fi
}
capture_phase seed 'forceload add 0 0 47 47' 'sleep 2' 'industrypcb build' 'sleep 5' \
    'industrypcb feed' 'sleep 14' 'industrypcb gases' 'sleep 4' 'industrypcb uv' 'sleep 3' \
    'industrypcb cool' 'sleep 8' 'industrypcb iron' 'sleep 2' 'tick freeze' 'industrypcb status' 'save-all flush'
grep -q 'PCB END iron passed=1' "$RUN_DIR/results.txt"
export KEEP=1 SKIP_LIBS=1
capture_phase loaded 'tick unfreeze' 'sleep 1' 'industrypcb status' 'sleep 7' 'industrypcb analyse' \
    'sleep 4' 'industrypcb load' 'sleep 3' 'industrypcb start' 'sleep 7' 'industrypcb status' \
    'sleep 18' 'industrypcb second' 'sleep 25' 'industrypcb result'
grep -q 'PCB END result passed=1' "$RUN_DIR/results.txt"
capture_phase inspect 'sleep 2' 'industrypcb inspect' 'industrypcb gas' 'sleep 8' 'industrypcb ammonia' 'etchingtest'
cmp "$RUN_DIR/seed-manifest.txt" "$RUN_DIR/loaded-manifest.txt"
cmp "$RUN_DIR/seed-manifest.txt" "$RUN_DIR/inspect-manifest.txt"
python3 verify-pcb.py "$RUN_DIR"

#!/usr/bin/env bash
# Работать только на новой одноразовой копии мира после test-pcb.sh.
set -euo pipefail
cd "$(dirname "$0")"
: "${RUN_DIR:?Укажите отдельную копию мира PCB}"
test -f "$RUN_DIR/world/level.dat" && test ! -e "$RUN_DIR/manifest.txt" || exit 2
export KEEP=1 PROFILE=minimal
capture_phase() {
    local phase="$1"
    shift
    ./test-server.sh "$@"
    for file in results.txt manifest.txt check.log; do
        cp "$RUN_DIR/$file" "$RUN_DIR/$phase-$file"
    done
    if grep 'PCB ERROR' "$RUN_DIR/results.txt"; then exit 1; fi
}
capture_phase active 'sleep 2' 'destroyextratest m13build' 'sleep 2' 'destroyextratest m13power 600' \
    'industrypcb supply' 'sleep 5' 'industrypcb charge' 'sleep 5' 'industrypcb recover' 'sleep 2' \
    'industrypcb releaseMain' 'sleep 2' 'industrypcb releaseSide' 'sleep 6' 'tick freeze' \
    'destroyextratest m13balance' 'industrypcb checkpoint' 'save-all flush'
grep -q 'PCB END checkpoint passed=1' "$RUN_DIR/results.txt"
export SKIP_LIBS=1
capture_phase continued 'tick unfreeze' 'sleep 1' 'destroyextratest m13balance' 'industrypcb resumed' 'sleep 12' 'industrypcb refill' \
    'sleep 17' 'industrypcb reuse' 'sleep 2' 'industrypcb makeup' 'sleep 25' 'industrypcb third' \
    'industrypcb loop' 'sleep 24' 'industrypcb dose' 'sleep 28' 'industrypcb fourth'
grep -q 'PCB END fourth passed=1' "$RUN_DIR/results.txt"
cmp "$RUN_DIR/active-manifest.txt" "$RUN_DIR/continued-manifest.txt"

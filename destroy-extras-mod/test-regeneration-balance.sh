#!/usr/bin/env bash
# Пробы без опустошения исходного бака. Только на свежей копии мира после двух плат.
set -euo pipefail
cd "$(dirname "$0")"
: "${RUN_DIR:?Укажите отдельную копию мира PCB}"
test -f "$RUN_DIR/world/level.dat" && test ! -e "$RUN_DIR/manifest.txt" || exit 2
export KEEP=1 PROFILE=minimal
commands=('sleep 2' 'destroyextratest m13environment' 'destroyextratest m13build' 'sleep 2')
for sample in l1 control strong impure; do
    commands+=("destroyextratest m13load regen_$sample" 'sleep 4' 'destroyextratest m13balance' 'sleep 14' 'destroyextratest m13balance')
done
./test-server.sh "${commands[@]}"
python3 -B verify-regeneration.py "$RUN_DIR/results.txt"

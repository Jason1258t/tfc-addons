#!/usr/bin/env bash
# Одноразовый мир. В каждом из 60 настоящих контроллеров остаётся свой комплект.
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p build
export RUN_DIR="$(mktemp -d "$PWD/build/mounts-XXXXXXXX")"
export PROFILE=minimal RCON_PORT="${RCON_PORT:-25776}" SERVER_PORT="${SERVER_PORT:-25777}"
echo "MOUNTS $RUN_DIR"
for stage in mounts remounts; do
    ./test-server.sh 'forceload add 0 0 47 47' 'sleep 2' "industrypcb $stage" 'sleep 2' 'save-all flush'
    for f in results.txt manifest.txt check.log; do
        cp "$RUN_DIR/$f" "$RUN_DIR/$stage-$f"
    done
    grep -q "PCB END $stage passed=1" "$RUN_DIR/results.txt"
    export KEEP=1 SKIP_LIBS=1
done
python3 -B verify-mounts.py "$RUN_DIR"

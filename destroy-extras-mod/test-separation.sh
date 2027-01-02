#!/usr/bin/env bash
# Тест только на выделенном одноразовом мире. Из пакета берём ровно рецепт смешивания CDG.
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p build
export RUN_DIR="$(mktemp -d "$PWD/build/sep-XXXXXXXX")" PROFILE=separation KEEP=1
export RCON_PORT="${RCON_PORT:-25826}" SERVER_PORT="${SERVER_PORT:-25827}"
echo "$RUN_DIR"
pack="${TFC_PACK_CACHE:-$HOME/.cache/tfc-plans/pack}/kubejs/data/tfc-plans-7IHNTyYMc046lNeC0anS.zip"
test "$(shasum -a 256 "$pack" | awk '{print $1}')" = 43138d9ea97dd7c46d7bcc4ada7b1e5e456d9b8f5cffc75a5397b234b04c3be9
dest="$RUN_DIR/world/datapacks/cdg"
path=data/tfc_plans/recipe/create/gasoline_from_destroy_aromatics.json
mkdir -p "$dest/$(dirname "$path")"
unzip -p "$pack" "$path" > "$dest/$path"
echo '{"pack":{"pack_format":48,"description":"CDG mixing test"}}' > "$dest/pack.mcmeta"
phase() {
  local name=$1
  shift
  ./test-server.sh "$@" 'save-all flush'
  for f in results.txt manifest.txt check.log; do cp "$RUN_DIR/$f" "$RUN_DIR/$name-$f"; done
  ! grep -q 'SEP FAIL' "$RUN_DIR/results.txt" || exit 1
}
phase init 'forceload add 0 0 47 47' 'sleep 2' 'industrysep setup' 'sleep 3' 'industrysep start' 'sleep 2.4' 'industrysep pause' 'sleep 2' 'industrysep save'
export SKIP_LIBS=1
phase loaded 'sleep 3' 'industrysep resume' 'sleep 9' 'industrysep check' 'sleep 6' 'industrysep second' 'sleep 6' 'industrysep third' 'sleep 6' 'industrysep fourth' 'sleep 9' 'industrysep finish'
python3 -B verify-separation.py "$RUN_DIR"

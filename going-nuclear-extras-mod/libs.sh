#!/usr/bin/env bash
# Только локальные, уже разрешённые JAR. Не скачивает и не публикует сторонние файлы.
set -euo pipefail
cd "$(dirname "$0")"
: "${EE_LABEL_API_JAR:?Укажите отдельный собранный EE Extras candidate с публичным API v1}"
: "${EE_LABEL_API_SHA256:?Укажите проверенный SHA256 конкретного EE candidate}"
: "${GOING_NUCLEAR_JAR:?Укажите уже имеющийся разрешённый goingnuclear-0.512-5-1.jar}"
CREATE_JAR="${CREATE_JAR:-${MODS:-${TFC_MODS_DIR:-${TFC_PACK_CACHE:-$HOME/.cache/tfc-plans/pack}/mods}}/create-1.21.1-6.0.10.jar}"
sha256() {
  if command -v sha256sum >/dev/null 2>&1; then sha256sum "$1" | awk '{print $1}'; else shasum -a 256 "$1" | awk '{print $1}'; fi
}
[[ -f "$GOING_NUCLEAR_JAR" && -f "$CREATE_JAR" && -f "$EE_LABEL_API_JAR" ]]
[[ "$EE_LABEL_API_SHA256" =~ ^[0-9a-f]{64}$ && "$(sha256 "$EE_LABEL_API_JAR")" == "$EE_LABEL_API_SHA256" ]]
# Compiled candidate only; shipped EE without new API is not a valid compile dependency.
[[ "$(unzip -Z1 "$EE_LABEL_API_JAR" | grep -c "^ee/extras/api/ExternalGameLabels.class$")" == 1 ]]
[[ "$(sha256 "$GOING_NUCLEAR_JAR")" == aa645231f9ebece38aaa64c9692b0a0c06a2a76da66835c6af9242ec0ce27961 ]]
[[ "$(sha256 "$CREATE_JAR")" == ef87fe5709f1ba1f5b8bb20a2925b5afb4669e178fd6d8bf10c167759eefe37a ]]
[[ ! -e libs ]] || { echo 'libs уже существует: сначала подтвердите, что старые временные библиотеки не используются.' >&2; exit 1; }
tmp=$(mktemp -d .libs-candidate.XXXXXXXX)
trap 'rm -rf -- "$tmp"' EXIT
cp -- "$GOING_NUCLEAR_JAR" "$tmp/goingnuclear-0.512-5-1.jar"
cp -- "$CREATE_JAR" "$tmp/create-1.21.1-6.0.10.jar"
cp -- "$EE_LABEL_API_JAR" "$tmp/ee-extras-label-api-candidate.jar"
unzip -qq -j "$CREATE_JAR" 'META-INF/jarjar/*.jar' -d "$tmp"
mv -- "$tmp" libs
# Trap проверяет только свою уже перемещённую временную папку.

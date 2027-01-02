#!/usr/bin/env bash
# Exact already-authorized local inputs only. No download or publication. This prepares test-only dependencies.
set -euo pipefail
cd "$(dirname "$0")"
: "${GOING_EXTRAS_CANDIDATE_JAR:?Official CI run 52973852171 Going candidate}"
: "${EE_LABEL_API_JAR:?Official CI run 52973852171 EE candidate}"
: "${ELECTRO_ENERGETICS_JAR:?Exact 6dff Electro Energetics input}"
: "${GOING_NUCLEAR_JAR:?Exact authorized author Going Nuclear JAR}"
: "${CREATE_JAR:?Exact 6dff Create JAR}"
sha() { if command -v sha256sum >/dev/null 2>&1; then sha256sum "$1" | awk '{print $1}'; else shasum -a 256 "$1" | awk '{print $1}'; fi; }
check() { [[ -f $1 && $(sha "$1") == "$2" ]] || { echo "Fixture pin mismatch: $(basename "$1")" >&2; exit 1; }; }
check "$GOING_EXTRAS_CANDIDATE_JAR" 564474883f3f6575af76e147ba1748a087cefafbc3ae65c2299d82d465a70d4d
check "$EE_LABEL_API_JAR" 324ad4275a7d9407ff757ddbb79ed8a1b4293aa204755bf7261d75ce25e50e50
check "$ELECTRO_ENERGETICS_JAR" 6789d11eb8e6bb00aa24c192a5ea471d3b710fffc9c45a03e79bc1979f48c233
check "$GOING_NUCLEAR_JAR" aa645231f9ebece38aaa64c9692b0a0c06a2a76da66835c6af9242ec0ce27961
check "$CREATE_JAR" ef87fe5709f1ba1f5b8bb20a2925b5afb4669e178fd6d8bf10c167759eefe37a
[[ ! -e libs && ! -e test-libs ]] || { echo 'Existing generated libraries: use isolated clean staging or confirm cleanup first' >&2; exit 1; }
EE_LABEL_API_SHA256=324ad4275a7d9407ff757ddbb79ed8a1b4293aa204755bf7261d75ce25e50e50 ./libs.sh
tmp=$(mktemp -d .fixture-libs.XXXXXXXX)
trap 'rm -rf -- "$tmp"' EXIT
cp -- "$GOING_EXTRAS_CANDIDATE_JAR" "$tmp/going-nuclear-extras-official.jar"
cp -- "$ELECTRO_ENERGETICS_JAR" "$tmp/electroenergetics-1.21.1-1.1.2.jar"
unzip -qq -j "$ELECTRO_ENERGETICS_JAR" 'META-INF/jarjar/*.jar' -d "$tmp" 2>/dev/null || true
mv -- "$tmp" test-libs

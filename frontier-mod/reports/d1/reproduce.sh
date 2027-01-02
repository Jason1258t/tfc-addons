#!/bin/bash
# From an already built checkout. Submit exactly one isolated scene or judge one existing job.
set -euo pipefail
cd "$(dirname "$0")/../.."
A="$PWD"
T="${TFC_SCRIPTS_DIR:-$HOME/vscodeProjects/tfc-taskmanager}"
export JAVA_HOME="${JAVA_HOME:-$HOME/.gradle/local-tools/jdk21/Contents/Home}"
export PATH="$JAVA_HOME/bin:$PATH"
export TFC_PLATFORM_JAR="$A/build/moddev/artifacts/neoforge-21.1.251.jar"
case "${1:-}" in
  k18|t18|t18-care|t18-plant|milk-cart-ui18|pen-ui18|lots-ui18|target-ui18|purchase-ui18|t18-layout|canopy|canopy-layout|finding-map|field-hands|land-book|routes|post|print|f5|l3|k2|water|t1|f6|f6-tools|k3|wave8|t2|t3|l4|d2|t4|l5|d3|k4|t5|a1|k6|k7|k8|k9|k10|k15|f16|t16|w18|w18-sow|w18-pipe|mixed18|barley|barley-drill|drill-book18|irrigation-build18|irrigation-delivery18|irrigation-resume18|surplus18|kitchen-purchase18|kitchen-purchase-resume18|kitchen-pair18|kitchen-auto18|tomato18|pumpkin18|dead18|weather18|cheese18|kitchen-harvest18|dairy-staff18|curd18|cheese-worker18|dairy-book18|herd18|cheese-gouda18|herd-mixed18|herd-vat18|wheel18|vat18|milk-run18|milk-cart18|carrier18|milk-cart-book18|cellar18|cellar-book18|cheese-service18|cheese-priority18|cheese-manual18|gouda-menu18|pizza18|prep18|pizza-order18|grain18|multi18|k18-fire|k18-water|f46|f46-base|f18|f18-pump|w17|t17|f17|k17|k15-choice|t13|t11|t12|f11|f12|f13|f14|f10|t9|f9|t8)
    name="frontier-d1-$1"
    kind=scene
    case "$1" in f5|l3|k2|water|t1|f6|f6-tools|k3|wave8|t2|t3|l4|d2|t4|l5|d3|k4|t5|a1|k6|k7|k8|k9|k10|k15|f16|t16|w18|w18-sow|w18-pipe|mixed18|barley|barley-drill|drill-book18|irrigation-build18|irrigation-delivery18|irrigation-resume18|surplus18|kitchen-purchase18|kitchen-purchase-resume18|kitchen-pair18|kitchen-auto18|tomato18|pumpkin18|dead18|weather18|cheese18|kitchen-harvest18|dairy-staff18|curd18|cheese-worker18|dairy-book18|herd18|cheese-gouda18|herd-mixed18|herd-vat18|wheel18|vat18|milk-run18|milk-cart18|carrier18|milk-cart-book18|cellar18|cellar-book18|cheese-service18|cheese-priority18|cheese-manual18|gouda-menu18|pizza18|prep18|pizza-order18|grain18|multi18|k18-fire|k18-water|f46|f46-base|f18|f18-pump|w17|t17|f17|k17|k15-choice|t13|t11|t12|f11|f12|f13|f14|f10|t9|f9|t8) name="frontier-$1"; kind=chain;; esac
    if [[ $1 == k18 || $1 == t18 || $1 == t18-care || $1 == t18-plant || $1 == milk-cart-ui18 || $1 == pen-ui18 || $1 == lots-ui18 || $1 == target-ui18 || $1 == purchase-ui18 || $1 == t18-layout || $1 == land-book || $1 == field-hands || $1 == canopy || $1 == canopy-layout || $1 == finding-map ]]; then name="frontier-$1"; fi
    if [[ $1 == post ]]; then kind=chain; fi
    J="$T/.cache/mcp/candidates"
    O="$A/build/d1-overlay"
    mkdir -p "$O/mods"
    cp "$J/easy_npc-neoforge-1.21.1-7.20.0.jar" "$J/easy_npc_config_ui-neoforge-1.21.1-7.20.0.jar" \
      "$J/CreateNumismatics-1.1.0+neoforge-mc1.21.1.jar" "$O/mods/"
    shasum -a 256 build/libs/*.jar "$O"/mods/*.jar
    cd "$T"
    node scripts/mcp-call.mjs tfc-pack addon_stand \
      "{\"addon\":\"$A\",\"$kind\":\"$name\",\"overlay\":\"$O\",\"build\":false}" --timeout 420
    ;;
  judge)
    [[ "$2" =~ ^[0-9]{8}-[0-9]{6}-[0-9a-f]{4}$ ]]
    cd "$T"
    node scripts/mcp-call.mjs tfc-pack addon_stand "{\"job\":\"$2\",\"timeout\":2500}" --timeout 2600
    ;;
  *) echo "Use k18, t18, t18-care, t18-plant, milk-cart-ui18, pen-ui18, lots-ui18, target-ui18, purchase-ui18, t18-layout, post, print, routes, f5, l3, k2, water, t1, f6, f6-tools, k3, wave8, t2, t3, l4, d2, t4, l5, d3, k4, t5, a1, k6, k7, k8, k9, k10, k15, f16, t16, w18, w18-sow, w18-pipe, mixed18, barley, barley-drill, drill-book18, irrigation-build18, irrigation-delivery18, irrigation-resume18, surplus18, kitchen-purchase18, kitchen-purchase-resume18, kitchen-pair18, kitchen-auto18, tomato18, pumpkin18, dead18, weather18, cheese18, kitchen-harvest18, dairy-staff18, curd18, cheese-worker18, dairy-book18, herd18, cheese-gouda18, herd-mixed18, herd-vat18, wheel18, vat18, milk-run18, milk-cart18, carrier18, milk-cart-book18, cellar18, cellar-book18, cheese-service18, cheese-priority18, cheese-manual18, gouda-menu18, pizza18, prep18, pizza-order18, grain18, multi18, k18-fire, k18-water, f46, f46-base, f18, f18-pump, w17, t17, f17, k17, k15-choice, t13, t11, t12, f11, f12, f13, f14, f10, t9, f9, t8, canopy, canopy-layout, finding-map, field-hands, land-book or judge JOB"; exit 1;;
esac

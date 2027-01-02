#!/usr/bin/env bash
# Run in frontier-mod of C1. The source worlds and the A jar are read-only.
set -euo pipefail
export JAVA_HOME="${JAVA_HOME:-$HOME/.gradle/local-tools/jdk21/Contents/Home}"
export PATH="$JAVA_HOME/bin:$PATH"
J="$HOME/vscodeProjects/tfc-taskmanager/.cache/mcp/candidates"
D="$PWD/build/c1"
A="$HOME/.cache/tfc-plans/addon-stand"
mkdir -p "$D"
case "${1:-}" in
  regression)
    ./libs.sh
    ./gradlew --offline --max-workers=2 -Dorg.gradle.jvmargs=-Xmx768m build devtestJar \
      foundationSelfTest visitorSelfTest tradeAccountingSelfTest marketCatalogSelfTest \
      settlementRosterSelfTest settlementPayrollSelfTest residentRoutineSelfTest easyNpcContractTest \
      -PeasyNpcJar="$J/easy_npc-neoforge-1.21.1-7.20.0.jar" \
      -PnumismaticsJar="$J/CreateNumismatics-1.1.0+neoforge-mc1.21.1.jar"
    shasum -a 256 build/libs/*.jar
    ;;
  seed)
    old="${A_JAR:-$HOME/vscodeProjects/Frontier-baseline/frontier-mod/build/libs/frontier-0.1.0-beta.1.jar}"
    test "$(shasum -a 256 "$old" | cut -d' ' -f1)" = 160b205b3d427ab7af01eae4383d87c85d7104e445b29dc4c524a7fd850ef0ad
    mkdir -p "$D/original"
    cp "$old" "$D/original/frontier-0.1.0-beta.1.jar"
    cp build/libs/*-devtest.jar "$D/original/"
    python3 reports/c1/local.py seed
    ;;
  expand|first|second|broken)
    python3 reports/c1/local.py "$1"
    ;;
  worlds)
    if [[ ! -d "$D/legacy" ]]; then
      cp -R "$A/frontier-settlement-payroll-20261226-140323-e77f0dab/evidence/seed/world" "$D/legacy"
    fi
    if [[ ! -d "$D/combined" ]]; then
      cp -R "$A/frontier-baseline-20261227-190321-79086c38/evidence/restart/world" "$D/combined"
    fi
    for f in "$D"/seed/data/frontier*.dat; do
      name=$(basename "$f" .dat)
      cmp "$f" "$D"/expand/data/"$name".v0-*.bak
      echo "$name backup PASS"
    done
    ./gradlew --offline --max-workers=2 -Dorg.gradle.jvmargs=-Xmx512m -I reports/c1/worlds.gradle c1Worlds
    ;;
  *) echo 'check.sh regression|seed|expand|first|second|broken|worlds' >&2; exit 2 ;;
esac

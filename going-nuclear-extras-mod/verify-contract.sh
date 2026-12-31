#!/usr/bin/env bash
# Только четыре независимых класса и тест; не Gradle, не Minecraft, не загрузка зависимостей.
set -euo pipefail
cd "$(dirname "$0")"
if [[ -n "${JAVA_HOME:-}" ]]; then JAVAC="$JAVA_HOME/bin/javac"; JAVA="$JAVA_HOME/bin/java"; else JAVAC=javac; JAVA=java; fi
tmp=$(mktemp -d "${TMPDIR:-/tmp}/going-nuclear-game-contract.XXXXXXXX")
trap 'rm -rf -- "$tmp"' EXIT
p=src/main/java/tfcstudio/goingnuclearextras
"$JAVAC" -J-Xmx128m -J-XX:ActiveProcessorCount=1 --release 21 -encoding UTF-8 -d "$tmp" "$p/GameMaterialTable.java" "$p/DeskStatus.java" "$p/DeskLabelTokens.java" src/contractTest/java/tfcstudio/goingnuclearextras/ProposedL3SnapshotView.java \
  src/contractTest/java/tfcstudio/goingnuclearextras/GameReadContractTest.java
"$JAVA" -Xmx64m -XX:ActiveProcessorCount=1 -cp "$tmp" tfcstudio.goingnuclearextras.GameReadContractTest "$@"

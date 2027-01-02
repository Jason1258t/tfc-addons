#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
JAVAC="${JAVA_HOME:+$JAVA_HOME/bin/}javac"; JAVA="${JAVA_HOME:+$JAVA_HOME/bin/}java"
tmp=$(mktemp -d "${TMPDIR:-/tmp}/ee-game-label-contract.XXXXXXXX")
trap 'rm -rf -- "$tmp"' EXIT
"$JAVAC" -J-Xmx128m -J-XX:ActiveProcessorCount=1 --release 21 -encoding UTF-8 -d "$tmp" \
 src/main/java/ee/extras/pcb/lang/*.java src/main/java/ee/extras/api/GameLabelRegistry.java src/contractTest/java/ee/extras/api/GameLabelRegistryCheck.java
"$JAVA" -Xmx64m -XX:ActiveProcessorCount=1 -cp "$tmp" ee.extras.api.GameLabelRegistryCheck

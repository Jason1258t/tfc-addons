#!/usr/bin/env bash
# Reuse the C1 offline verifier. Never write into source saves or existing evidence.
set -euo pipefail
export JAVA_HOME="$HOME/.gradle/local-tools/jdk21/Contents/Home"
export PATH="$JAVA_HOME/bin:$PATH"
source_dir="${C1_SAVES:-../../Frontier-c1/frontier-mod/build/c1}"
mkdir -p build/c1
test -z "$(ls -A build/c1)"
for step in legacy combined seed; do
  cp -R "$source_dir/$step" build/c1/
done
for step in expand first second; do
  test -f "build/c2/servers/$step/complete"
  cp -R "build/c2/servers/$step/world" "build/c1/$step"
  cmp build/c1/expand/data/frontier_settlement_journal.dat "build/c1/$step/data/frontier_settlement_journal.dat"
  shasum -a 256 "build/c1/$step/data/frontier_settlement_journal.dat"
done
bash reports/c1/check.sh worlds

#!/usr/bin/env bash
# Called only through the wave3 heavy.py lock, from frontier-mod.
set -euo pipefail
export JAVA_HOME="$HOME/.gradle/local-tools/jdk21/Contents/Home"
export PATH="$JAVA_HOME/bin:$PATH"
mkdir -p build/c2
result=0
for step in "$@"; do
  echo "Starting $step"
  test ! -e "build/c2/$step.log" || { echo "existing log $step"; exit 1; }
  python3 -u reports/c2/server.py "$step" 2>&1 | tee "build/c2/$step.log" | grep -E 'C[12] |SIGKILL|DONE|Restoring settlement|HELD|locked:|sha256|Error|Exception' || { tail -30 "build/c2/$step.log"; result=1; }
done
exit "$result"

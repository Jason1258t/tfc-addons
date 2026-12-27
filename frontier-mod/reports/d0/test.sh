#!/bin/bash
set -eu
cd "$(dirname "$0")/../.."
export JAVA_HOME="${JAVA_HOME:-$HOME/.gradle/local-tools/jdk21/Contents/Home}"
GSON=$(find "$HOME/.gradle/caches/modules-2/files-2.1/com.google.code.gson/gson/2.10.1" -name 'gson-*.jar' | head -1)
mkdir -p build/d0-test
cp="build/d0-test:src/main/resources:src/devtest/resources:$GSON"
for f in I II III palette; do cmp "art/tradehouse/$f.json" "src/devtest/resources/d0/$f.json"; done
"$JAVA_HOME/bin/javac" -cp "$cp" -d build/d0-test src/main/java/frontier/materials/Materials.java \
    src/devtest/java/frontier/devtest/{D0Project,D0MaterialsTest}.java reports/d0/Variants.java
"$JAVA_HOME/bin/java" -cp "$cp" frontier.devtest.D0MaterialsTest
"${JAVA_HOME}/bin/java" -Xmx192m -cp "$cp" frontier.devtest.Variants

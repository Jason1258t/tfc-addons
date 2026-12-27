#!/usr/bin/env bash
# Клиент разработки: настоящие JEI, EMI/Jemi и Ponder, русские ресурсы и скриншоты экранов.
set -euo pipefail
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-$HOME/.gradle/local-tools/jdk21/Contents/Home}"
./libs.sh
rm -rf run-client
mkdir -p run-client/mods
for jar in create-1.21.1-6.0.10.jar electroenergetics-1.21.1-1.1.2.jar TerraFirmaCraft-NeoForge-1.21.1-4.2.9.jar Patchouli-1.21.1-93-NEOFORGE.jar destroy-1.21.1-0.4.6-eligibbs.jar petrolpark-1.21.1-1.5.11.jar emi-1.1.24+1.21.1+neoforge.jar; do
  cp "libs/$jar" run-client/mods/
done
MODS="${MODS:-${TFC_MODS_DIR:-${TFC_PACK_CACHE:-$HOME/.cache/tfc-plans/pack}/mods}}"
cp "$MODS/Firmalife-NeoForge-1.21.1-3.0.14.jar" run-client/mods/
# NeoForge подключает оба source set из общего проекта.
cp libs/jei-*.jar libs/ee-extras-*.jar libs/ImmersiveEngineering-*.jar run-client/mods/
printf 'lang:ru_ru\nonboardAccessibility:false\ntutorialStep:none\npauseOnLostFocus:false\nenableVsync:false\nmaxFps:60\n' > run-client/options.txt
set +e
./gradlew runClient --console=plain > run-client/check.log 2>&1
STATUS=$?
set -e
perl -ne 'print if /DESTROYEXTRACLIENT|SCENE |ERROR|Exception|Caused by|Mod loading has failed/' run-client/check.log > run-client/results.txt
head -120 run-client/results.txt
if [ "$STATUS" -ne 0 ] || ! grep -q 'SCENE END PASS' run-client/check.log || grep -q 'SCENE FAIL' run-client/check.log || grep -q 'Failed to read ponder schematic' run-client/check.log; then
  exit 1
fi

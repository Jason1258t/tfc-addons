#!/usr/bin/env bash
# Source-only CLF provenance and raw ABI fingerprint tests. No Minecraft/Gradle/network.
set -euo pipefail
cd "$(dirname "$0")"
[[ $# == 3 ]] || { echo 'Usage: test-clf-provenance.sh CREATE_JAR WOODENCOG_JAR CLF3_JAR' >&2; exit 2; }
tmp=$(mktemp -d "${TMPDIR:-/tmp}/ie-clf-provenance.XXXXXXXX")
trap 'rm -rf -- "$tmp"' EXIT
javac --release 21 -d "$tmp" src/main/java/ie/extras/basin/LiquidHeatProvenance.java \
  src/main/java/ie/extras/basin/ClfCompatibilityFingerprint.java \
  src/test/java/ie/extras/basin/LiquidHeatProvenanceTest.java
java -cp "$tmp" ie.extras.basin.LiquidHeatProvenanceTest "$@"
# Exact injection point: one successful shrink in CLF tick and one merged WoodenCog return.
clf=$(javap -p -c -classpath "$3" com.forsteri.createliquidfuel.core.BurnerStomachHandler | sed -n '/public static void tick(/,/public static void tryUpdateFuel/p')
[[ $(grep -c 'FluidStack.shrink:(I)V' <<< "$clf") == 1 ]]
[[ $(grep -c 'createliquidfuel\$setRemainingBurnTime:(I)V' <<< "$clf") == 1 ]]
[[ $(grep -n 'createliquidfuel\$setRemainingBurnTime:(I)V' <<< "$clf" | cut -d: -f1) -lt $(grep -n 'FluidStack.shrink:(I)V' <<< "$clf" | cut -d: -f1) ]]
wood=$(javap -p -c -classpath "$2" net.chauvedev.woodencog.mixin.heat.MixinBlazeBurnerBlockEntity | sed -n '/public float getTemperature()/,/public void tick/p')
[[ $(grep -c 'freturn' <<< "$wood") == 1 ]]
echo 'PASS actual CLF hook ordering and WoodenCog single RETURN bytecode ABI'

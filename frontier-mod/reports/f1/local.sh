#!/bin/bash
# Invoke via wave3 heavy.py only. Each run creates a private server. Dairy uses three JVMs, the farm two, the printer one.
set -euo pipefail
cd "$(dirname "$0")/../.."
export JAVA_HOME="$HOME/.gradle/local-tools/jdk21/Contents/Home"
export PATH="$JAVA_HOME/bin:$PATH"
P="$HOME/.cache/tfc-plans/pack"
S="$HOME/.cache/tfc-plans/stand"
T="$HOME/vscodeProjects/tfc-taskmanager"
java -version
grep -q '^eula=true' "$S/run/eula.txt"
python3 research/food/snapshot.py "$P" | cmp - research/food/evidence/snapshot.json
mkdir -p build/f1
D=$(mktemp -d "$PWD/build/f1/server.XXXXXX")
echo "$D"
mkdir "$D/mods"
node --input-type=module - "$T" "$P" "$D" <<'END'
import fs from 'node:fs'
import path from 'node:path'
const [t,p,d] = process.argv.slice(2)
const {selectMods} = await import(t+'/scripts/pack-stand.mjs')
const {use,skipped} = selectMods({modsDir:p+'/mods'})
console.log(use.length, 'server jars, skipped', skipped.map(m=>path.basename(m.file)))
if(use.length!==235) throw Error('server selection changed')
for(const m of use) fs.symlinkSync(m.file,d+'/mods/'+path.basename(m.file))
const {targetProfile} = JSON.parse(fs.readFileSync('isolated-profile.json'))
for(const m of targetProfile.mods){
  const file=t+'/.cache/mcp/candidates/'+m.file
  const hash=(await import('node:crypto')).createHash('sha256').update(fs.readFileSync(file)).digest('hex')
  if(hash!==m.sha256) throw Error(m.file)
  fs.copyFileSync(file,d+'/mods/'+m.file)
}
END
if [[ "${FRONTIER_WAVE3_KEEP:-}" == 1 ]]; then
    cp build/libs/frontier-0.1.0-beta.1.jar build/wave3/printer/*-devtest.jar "$D/mods/"
    mkdir -p "$D/schematics/uploaded/frontier_d1"
    cp reports/d1/keep.nbt "$D/schematics/uploaded/frontier_d1/"
    cp reports/d1/keep.json "$D/"
elif [[ "${FRONTIER_CART_PROBE:-}" == 1 ]]; then
    cp build/libs/frontier-0.1.0-beta.1.jar build/cart-probe/*-devtest.jar "$D/mods/"
else
    cp build/libs/frontier-0.1.0-beta.1{,-devtest}.jar "$D/mods/"
fi
cp -R "$P/config" "$P/kubejs" "$P/world" "$P/resourcepacks" "$D/"
cp "$S/run/eula.txt" "$D/"
cd "$D"
ln -s "$S/neoforge-21.1.251/libraries" libraries
cat >server.properties <<'END'
server-ip=127.0.0.1
server-port=0
enable-rcon=false
enable-query=false
white-list=true
enforce-whitelist=true
view-distance=3
simulation-distance=3
level-type=minecraft:flat
generate-structures=false
level-seed=314159
spawn-protection=0
END
shasum -a 256 mods/frontier-*.jar > evidence.txt
if [[ "${FRONTIER_CART_PROBE:-}" == 1 ]]; then
    java -Dfrontier.cartProbe=true -Xms384m -Xmx2500m -XX:ActiveProcessorCount=3 \
        @libraries/net/neoforged/neoforge/21.1.251/unix_args.txt nogui > cart.log 2>&1 || { tail -30 cart.log; exit 1; }
    grep 'FarmII ' cart.log | tee -a evidence.txt
    grep -q 'FarmII COMPLETE' cart.log
    grep -q 'All dimensions are saved' cart.log
    exit 0
fi
if [[ "${FRONTIER_WAVE6:-}" == 1 ]]; then
    for step in provision serve; do
        java -Dfrontier.wave6="$step" -Xms384m -Xmx2700m -XX:ActiveProcessorCount=3 \
            @libraries/net/neoforged/neoforge/21.1.251/unix_args.txt nogui > "$step.log" 2>&1 || { tail -30 "$step.log"; exit 1; }
        grep 'Wave6 ' "$step.log" | tee -a evidence.txt
        grep -q "Wave6 PASS $step " "$step.log"
        grep -q 'All dimensions are saved' "$step.log"
        mkdir -p "$step-snapshot/world/"{data,region}
        cp world/data/frontier_*.dat "$step-snapshot/world/data/"
        cp world/region/r.3.3.mca "$step-snapshot/world/region/"
    done
    exit 0
fi
if [[ "${FRONTIER_WAVE5:-}" == 1 ]]; then
    for step in pickup delivery; do
        java -Dfrontier.wave5="$step" -Xms384m -Xmx2700m -XX:ActiveProcessorCount=3 \
            @libraries/net/neoforged/neoforge/21.1.251/unix_args.txt nogui > "$step.log" 2>&1 || { tail -30 "$step.log"; exit 1; }
        grep 'Wave5 ' "$step.log" | tee -a evidence.txt
        grep -q "Wave5 PASS $step " "$step.log"
        grep -q 'All dimensions are saved' "$step.log"
        if [[ "$step" == pickup ]]; then
            mkdir -p pickup-check/world/{data,region}
            cp world/data/frontier_{courier,fields,settlement_roster}.dat pickup-check/world/data/
            cp world/region/r.3.3.mca pickup-check/world/region/
            cp evidence.txt pickup-check/
        fi
    done
    exit 0
fi
if [[ "${FRONTIER_WAVE4_FARM:-}" == 1 ]]; then
    for step in sale reload; do
        java -Dfrontier.wave4.farm="$step" -Xms512m -Xmx3G -XX:ActiveProcessorCount=4 \
            @libraries/net/neoforged/neoforge/21.1.251/unix_args.txt nogui > "$step.log" 2>&1 || { tail -30 "$step.log"; exit 1; }
        grep 'Wave4 ' "$step.log" | tee -a evidence.txt
        grep -q "Wave4 PASS $step " "$step.log"
        grep -q 'All dimensions are saved' "$step.log"
    done
    exit 0
fi
if [[ "${FRONTIER_WAVE3_KEEP:-}" == 1 ]]; then
    shasum -a 256 schematics/uploaded/frontier_d1/keep.nbt keep.json >>evidence.txt
    java -Dfrontier.wave3.keep=true -Xms512m -Xmx3G -XX:ActiveProcessorCount=4 \
        @libraries/net/neoforged/neoforge/21.1.251/unix_args.txt nogui >keep.log 2>&1 || { tail -30 keep.log; exit 1; }
    grep 'Wave3 keep' keep.log | tee -a evidence.txt
    grep -q 'Wave3 keep PRINT PASS' keep.log
    grep -q 'Wave3 keep ARRIVAL PASS' keep.log
    grep -q 'All dimensions are saved' keep.log
    exit 0
fi
post=false
if [[ "${FRONTIER_WAVE3_POST:-}" == 1 ]]; then post=true; fi
for step in milk pour return; do
    java -Dfrontier.wave3.post="$post" -Dfrontier.f1.disposable="$step" -Xms512m -Xmx3G -XX:ActiveProcessorCount=4 \
        @libraries/net/neoforged/neoforge/21.1.251/unix_args.txt nogui > "$step.log" 2>&1 || { tail -50 "$step.log"; exit 1; }
    if [[ "$post" == true ]]; then
        grep 'Wave3 ' "$step.log" | tee -a evidence.txt
        grep -q 'Wave3 PASS post=' "$step.log"
    fi
    grep 'F1 ' "$step.log" | tee -a evidence.txt
    grep -q "F1 PASS $step " "$step.log"
    grep -q 'All dimensions are saved' "$step.log"
    shasum -a 256 world/data/frontier_dairy.dat >> evidence.txt
    cp world/data/frontier_dairy.dat "$step.dat"
done

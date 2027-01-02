#!/bin/bash
# New, disposable local server only. Never invoke pack-stand run or submit a job.
set -euo pipefail
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-$HOME/.gradle/local-tools/jdk21/Contents/Home}"
export PATH="$JAVA_HOME/bin:$PATH"
P="${PACK:-$HOME/.cache/tfc-plans/pack}"
S="${STAND:-$HOME/.cache/tfc-plans/stand}"
T="${TOOLS:-$HOME/vscodeProjects/tfc-taskmanager}"
A="${BASE:-$HOME/vscodeProjects/Frontier-baseline/frontier-mod}"
J="$A/build/libs/frontier-0.1.0-beta.1.jar"
echo "160b205b3d427ab7af01eae4383d87c85d7104e445b29dc4c524a7fd850ef0ad  $J" | shasum -a 256 -c -
python3 snapshot.py "$P" | cmp - evidence/snapshot.json
grep -q '^eula=true' "$S/run/eula.txt"
java -version
javac -version | grep -E '^javac 21[.]'
mkdir -p .scratch
D=$(mktemp -d "$PWD/.scratch/instance.XXXXXX")
echo "$D"
# Keep only the two reports after a normal stop. A failed launch retains its logs.
mkdir -p "$D/classes/META-INF" "$D/mods"
LIB="$S/neoforge-21.1.251/libraries"
cp="$A/build/moddev/artifacts/neoforge-21.1.251.jar:$(find "$LIB" -name '*.jar' | paste -sd : -):$P/mods/TerraFirmaCraft-NeoForge-1.21.1-4.2.9.jar"
javac --release 21 -proc:none -cp "$cp" -d "$D/classes" FoodProbe.java
cat > "$D/classes/META-INF/neoforge.mods.toml" <<'END'
modLoader="javafml"
loaderVersion="[4,)"
license="All Rights Reserved"
[[mods]]
modId="foodprobe"
version="1.0"
displayName="F0 disposable server probe"
END
jar cf "$D/mods/foodprobe.jar" -C "$D/classes" .
node --input-type=module - "$T" "$P" "$D" <<'END'
import fs from 'node:fs'
import path from 'node:path'
const [t,p,d] = process.argv.slice(2)
const {selectMods} = await import(t+'/scripts/pack-stand.mjs')
const {use,skipped} = selectMods({modsDir:p+'/mods'})
console.log(use.length, 'server jars, skipped', skipped.map(m=>path.basename(m.file)))
if(use.length!==235) throw Error('server selection changed')
for(const m of use) fs.symlinkSync(m.file,d+'/mods/'+path.basename(m.file))
const {targetProfile} = JSON.parse(fs.readFileSync('../../isolated-profile.json'))
for(const m of targetProfile.mods){
  const file=t+'/.cache/mcp/candidates/'+m.file
  const hash=(await import('node:crypto')).createHash('sha256').update(fs.readFileSync(file)).digest('hex')
  if(hash!==m.sha256) throw Error(m.file)
  fs.copyFileSync(file,d+'/mods/'+m.file)
}
END
cp "$J" "$D/mods/"
cp -R "$P/config" "$P/kubejs" "$P/world" "$P/resourcepacks" "$D/"
cp "$S/run/eula.txt" "$D/"
cd "$D"
ln -s "$LIB" libraries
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
java -Dfrontier.f0.disposable=true -Dfrontier.f0.empty="${EMPTY:-false}" -Xms512m -Xmx3G -XX:ActiveProcessorCount=4 @libraries/net/neoforged/neoforge/21.1.251/unix_args.txt nogui >console.txt 2>&1 || { tail -30 console.txt; exit 1; }
cat observations.txt
python3 ../../extract.py . > startup.txt
if [[ "${EMPTY:-false}" == true ]]; then
    grep -q 'progress=-99 output=null' observations.txt
    grep -q '^TIMEOUT' observations.txt
else
    python3 ../../validate.py --log observations.txt
fi
cd ../..
python3 - "$D" <<'END'
from pathlib import Path
import shutil
import sys
instance = Path(sys.argv[1])
assert instance.parent == Path.cwd()/".scratch" and instance.name.startswith("instance.")
for name in ("observations.txt","startup.txt"):
    shutil.copyfile(instance/name,instance.parent/(instance.name+"-"+name))
shutil.rmtree(instance)
END

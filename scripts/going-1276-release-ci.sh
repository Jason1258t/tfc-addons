#!/usr/bin/env bash
# One paired stable-version source candidate build plus test-only fixture against .256. Not a game test, publication or release.
set -euo pipefail
[[ ${GITHUB_ACTIONS:-} == true && -n ${RUNNER_TEMP:-} && -n ${JAVA_HOME:-} ]]
cd "$(dirname "$0")/.."
ROOT="$PWD"
INPUTS="$RUNNER_TEMP/going-1080-inputs"
OUT="$RUNNER_TEMP/going-1080-output"
[[ -d "$INPUTS" && ! -e "$OUT" && ! -e ee-extras-mod/libs && ! -e going-nuclear-extras-mod/libs ]]
mkdir -m 700 "$OUT"
# This step receives no secrets, only exact files. Never package third-party jars.
[[ -z ${TFC_PACK_TOKEN:-} && -z ${TFC_PACK_URL:-} ]]
export GRADLE_USER_HOME="$RUNNER_TEMP/going-1080-gradle"
[[ ! -e "$GRADLE_USER_HOME" ]]
mkdir -m 700 "$GRADLE_USER_HOME"
sha() { sha256sum "$1" | awk '{print $1}'; }
check() { [[ $(sha "$1") == "$2" ]] || { echo "PIN mismatch: $(basename "$1")" >&2; exit 1; }; }
# Actual wrapper identity and official release BIN checksum; both separate existing projects share version.
for sub in ee-extras-mod going-nuclear-extras-mod; do
  check "$sub/gradle/wrapper/gradle-wrapper.jar" 7d3a4ac4de1c32b59bc6a4eb8ecb8e612ccd0cf1ae1e99f66902da64df296172
  grep -Fxq 'distributionSha256Sum=bd71102213493060956ec229d946beee57158dbd89d0e62b91bca0fa2c5f3531' "$sub/gradle/wrapper/gradle-wrapper.properties"
done
check "$INPUTS/ImmersiveEngineering-1.21.1-12.4.2-194.jar" 45942985a4a4aebf265b8e22a0c54a96208637471f36f2532ff5d4911322debc
check "$INPUTS/TerraFirmaCraft-NeoForge-1.21.1-4.2.9.jar" 46582bee3ad7f9086abc648970a0d0acb62993bfa30cdaa68a7195f6daae08e3
check "$INPUTS/cc-tweaked-1.21.1-forge-1.120.2.jar" e8651fe24b384e925e563c9ad077644744474e2e7c0adb8e6d5b4757598dce9f
check "$INPUTS/create-1.21.1-6.0.10.jar" ef87fe5709f1ba1f5b8bb20a2925b5afb4669e178fd6d8bf10c167759eefe37a
check "$INPUTS/electroenergetics-1.21.1-1.1.2.jar" 6789d11eb8e6bb00aa24c192a5ea471d3b710fffc9c45a03e79bc1979f48c233
check "$INPUTS/goingnuclear-0.512-5-1.jar" aa645231f9ebece38aaa64c9692b0a0c06a2a76da66835c6af9242ec0ce27961
printf 'SOURCE %s\n' "$(git rev-parse HEAD)"
PYTHONDONTWRITEBYTECODE=1 python3 scripts/test-going-1080-toolchain.py
# setup-java's exact SemVer cache key 21.0.13+2 identifies the security-patched
# runner JDK observed in run 52971282121. Check actual vendor + patch + build.
java_version=$("$JAVA_HOME/bin/java" -version 2>&1)
printf '%s\n' "$java_version"
"$JAVA_HOME/bin/javac" -version
[[ $("$JAVA_HOME/bin/javac" -version 2>&1) == 'javac 21.0.13.1' ]]
grep -Fxq 'OpenJDK Runtime Environment Temurin-21.0.13.1+2 (build 21.0.13.1+2-LTS)' <<< "$java_version"
java_settings=$("$JAVA_HOME/bin/java" -XshowSettings:properties -version 2>&1)
[[ $(awk -F ' = ' '/^[[:space:]]*java.vendor = / {print $2}' <<< "$java_settings") == 'Eclipse Adoptium' ]]
[[ $(awk -F ' = ' '/^[[:space:]]*java.runtime.version = / {print $2}' <<< "$java_settings") == '21.0.13.1+2-LTS' ]]
args=(--no-daemon --max-workers=2 --console=plain -Pneo_version=21.1.256 -Dorg.gradle.java.installations.auto-detect=false -Dorg.gradle.java.installations.auto-download=false -Dorg.gradle.java.installations.paths="$JAVA_HOME")
(cd ee-extras-mod; MODS="$INPUTS" ./libs.sh; ./verify-game-label-registry.sh; ./gradlew "${args[@]}" build)
# Verify exact dependencies actually consumed by the resolved NFR manifest, embedded
# userdev config, and the actual binary-mapped .256 compiler JAR. No speculative
# requirement for separately downloaded moddev-config or source-recompiled output.
MAPPED_JSON=$(python3 scripts/going-1080-toolchain.py "$GRADLE_USER_HOME" "$ROOT/ee-extras-mod")
printf 'MAPPED EE .256 %s\n' "$MAPPED_JSON"
EE_JAR="$ROOT/ee-extras-mod/build/libs/ee-extras-2.32.0.jar"
[[ -f $EE_JAR ]]; EE_SHA=$(sha "$EE_JAR")
(cd going-nuclear-extras-mod; EE_LABEL_API_JAR="$EE_JAR" EE_LABEL_API_SHA256="$EE_SHA" GOING_NUCLEAR_JAR="$INPUTS/goingnuclear-0.512-5-1.jar" CREATE_JAR="$INPUTS/create-1.21.1-6.0.10.jar" ./libs.sh; ./verify-contract.sh; ./gradlew "${args[@]}" build)
GOING_MAPPED_JSON=$(python3 scripts/going-1080-toolchain.py "$GRADLE_USER_HOME" "$ROOT/going-nuclear-extras-mod")
python3 - "$MAPPED_JSON" "$GOING_MAPPED_JSON" <<'PYMAPMATCH'
import json,sys
x,y=map(json.loads,sys.argv[1:]);keys=('neoforge','mode','name','size','sha256','metadataSha256','embeddedConfigSha256','officialPins')
assert all(x[k]==y[k] for k in keys),'paired projects resolved different mapped .256 compiler artifacts'
PYMAPMATCH
printf 'MAPPED Going .256 %s\n' "$GOING_MAPPED_JSON"
GOING_JAR="$ROOT/going-nuclear-extras-mod/build/libs/going-nuclear-extras-0.1.0.jar"
[[ -f $GOING_JAR ]]
# Archive integrity and provenance. Never include dependency jars or third-party classes in candidate.
python3 - "$EE_JAR" "$GOING_JAR" "$EE_SHA" <<'PY'
import sys,hashlib,zipfile,tomllib,pathlib
for path,mod,cls in ((sys.argv[1],'ee_extras','ee/extras/api/ExternalGameLabels.class'),(sys.argv[2],'going_nuclear_extras','tfcstudio/goingnuclearextras/OptionalEeLabelBridge.class')):
 p=pathlib.Path(path);b=p.read_bytes();sha=hashlib.sha256(b).hexdigest()
 with zipfile.ZipFile(p) as z:
  names=z.namelist();assert z.testzip() is None and len(names)==len(set(names)) and cls in names
  assert not any(n.lower().endswith('.jar') or n.startswith(('com/example/goingnuclear/','com/simibubi/create/')) for n in names)
  d=tomllib.loads(z.read('META-INF/neoforge.mods.toml').decode());assert [x['modId'] for x in d['mods']]==[mod]
  assert d['mods'][0]['version']=={'ee_extras':'2.32.0','going_nuclear_extras':'0.1.0'}[mod]
 if mod=='ee_extras': assert sha==sys.argv[3]
 print('CANDIDATE',mod,p.stat().st_size,sha,len(names))
PY
GOING_SHA=$(sha "$GOING_JAR")
(
 cd going-nuclear-extras-mod
 # Production build above supplied exact libs from the same run. Never substitute old release/candidate.
 check "$EE_JAR" "$EE_SHA"; check "$GOING_JAR" "$GOING_SHA"
 check libs/ee-extras-label-api-candidate.jar "$EE_SHA"
 [[ ! -e test-libs ]]
 mkdir -m 700 test-libs
 cp -- "$GOING_JAR" test-libs/going-nuclear-extras-official.jar
 cp -- "$INPUTS/electroenergetics-1.21.1-1.1.2.jar" test-libs/
 unzip -qq -j "$INPUTS/electroenergetics-1.21.1-1.1.2.jar" 'META-INF/jarjar/*.jar' -d test-libs 2>/dev/null || true
 graph=$(./gradlew "${args[@]}" --dry-run devtestJar)
 printf '%s\n' "$graph"
 grep -q '^:compileDevtestJava SKIPPED$' <<<"$graph"
 grep -q '^:devtestJar SKIPPED$' <<<"$graph"
 if grep -Eq '^:(compileJava|processResources|classes|jar|build|check|test|ee-extras[^:]*):? ' <<<"$graph"; then echo "Unexpected production graph" >&2; exit 1; fi
 ./gradlew "${args[@]}" devtestJar
 check "$EE_JAR" "$EE_SHA"; check "$GOING_JAR" "$GOING_SHA"
)
FIXTURE="$ROOT/going-nuclear-extras-mod/build/libs/going-nuclear-extras-0.1.0-devtest.jar"
python3 - "$FIXTURE" <<'PYFIX'
import sys,zipfile,tomllib
with zipfile.ZipFile(sys.argv[1]) as z:
 names=z.namelist();assert z.testzip() is None and len(names)==len(set(names))
 for c in ('GoingLabelDevtest.class','PcbWorldLabelProbe.class'):
  assert 'tfcstudio/goingnuclearextras/devtest/'+c in names
 assert all(n.endswith('/') or n in ('META-INF/MANIFEST.MF','META-INF/neoforge.mods.toml') or (n.startswith('tfcstudio/goingnuclearextras/devtest/') and n.endswith('.class')) for n in names)
 d=tomllib.loads(z.read('META-INF/neoforge.mods.toml').decode());assert [m['modId'] for m in d['mods']]==['going_nuclear_extras_devtest']
 assert any(dep['modId']=='going_nuclear_extras' and dep['versionRange']=='[0.1.0]' for dep in d['dependencies']['going_nuclear_extras_devtest'])
PYFIX
cp -- "$EE_JAR" "$GOING_JAR" "$FIXTURE" "$OUT/"
( cd "$OUT"; sha256sum ./*.jar > SHA256SUMS; cat SHA256SUMS )
# Compact provenance only: no environment dump, secrets, source paths or dependency JARs.
python3 - "$OUT" "$MAPPED_JSON" "$GOING_MAPPED_JSON" "$(git rev-parse HEAD)" <<'PYRECEIPT'
import sys,os,pathlib,json,hashlib
out=pathlib.Path(sys.argv[1]); mapped=json.loads(sys.argv[2]); going_mapped=json.loads(sys.argv[3]); head=sys.argv[4]
names=['ee-extras-2.32.0.jar','going-nuclear-extras-0.1.0.jar','going-nuclear-extras-0.1.0-devtest.jar']
assert set(p.name for p in out.iterdir())==set(names+['SHA256SUMS'])
receipt={'status':'PASS_SOURCE_BUILD_ONLY','sourceCommit':head,'githubRunId':os.getenv('GITHUB_RUN_ID',''),'githubRunAttempt':os.getenv('GITHUB_RUN_ATTEMPT',''),'neoforge':'21.1.256','java':'Temurin 21.0.13.1+2-LTS','javaSetupSemVer':'21.0.13+2','gradle':'8.14.3','mappedArtifact':mapped,'goingMappedArtifact':going_mapped,'inputSnapshot':'20261117-180033-6dff','inputSnapshotSha256':'283e8d5ce472bfddc661acf3f578a41609c4e33fc132500b810df41dc1fe3029','goingInputSha256':'aa645231f9ebece38aaa64c9692b0a0c06a2a76da66835c6af9242ec0ce27961','checks':['EE Gradle build/check .256','EE pure registry fixture','Going Gradle build/check .256','Going pure contract stable exact version guard','candidate ZIP identity/no embedded third-party JARs','devtest fixture only against this exact paired build, no production recompile'],'jars':[{'name':n,'size':(out/n).stat().st_size,'sha256':hashlib.sha256((out/n).read_bytes()).hexdigest()} for n in names],'gameAcceptance':False,'release':False}
(out/'receipt.json').write_text(json.dumps(receipt,indent=2)+'\n')
PYRECEIPT
printf 'GRADLE_STABLE_PAIR_256_PASS (source build + fixture only; NO GAME / NO RELEASE)\n'

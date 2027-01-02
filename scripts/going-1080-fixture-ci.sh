#!/usr/bin/env bash
# One fixture Gradle build against official .256 and exact accepted product JARs, no production build.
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
for sub in going-nuclear-extras-mod; do
  check "$sub/gradle/wrapper/gradle-wrapper.jar" 7d3a4ac4de1c32b59bc6a4eb8ecb8e612ccd0cf1ae1e99f66902da64df296172
  grep -Fxq 'distributionSha256Sum=bd71102213493060956ec229d946beee57158dbd89d0e62b91bca0fa2c5f3531' "$sub/gradle/wrapper/gradle-wrapper.properties"
done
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

OFFICIAL="$RUNNER_TEMP/going-1080-official"
EE_JAR="$OFFICIAL/ee-extras-2.32.0-label-candidate.jar"
GOING_JAR="$OFFICIAL/going-nuclear-extras-0.1.0-candidate.jar"
check "$EE_JAR" 324ad4275a7d9407ff757ddbb79ed8a1b4293aa204755bf7261d75ce25e50e50
check "$GOING_JAR" 564474883f3f6575af76e147ba1748a087cefafbc3ae65c2299d82d465a70d4d
check "$OFFICIAL/receipt.json" cce2945ec5fe9aae3909f2f5cd625b972936e7c0b4d7b30ef1bd3f7cba20d2e1
python3 - "$OFFICIAL/receipt.json" <<'PYRECEIPT'
import json,sys
x=json.load(open(sys.argv[1])); assert x['githubRunId']=='52973852171' and x['sourceCommit']=='611efd10a5374eeb94f8e5d5396a14daae4e91d0' and x['status']=='PASS_SOURCE_BUILD_ONLY'
PYRECEIPT
(
 cd going-nuclear-extras-mod
 export EE_LABEL_API_JAR="$EE_JAR" GOING_EXTRAS_CANDIDATE_JAR="$GOING_JAR"
 export GOING_NUCLEAR_JAR="$INPUTS/goingnuclear-0.512-5-1.jar" CREATE_JAR="$INPUTS/create-1.21.1-6.0.10.jar" ELECTRO_ENERGETICS_JAR="$INPUTS/electroenergetics-1.21.1-1.1.2.jar"
 ./fixture-libs.sh
 graph=$(./gradlew "${args[@]}" --dry-run devtestJar)
 printf '%s\n' "$graph"
 grep -q '^:compileDevtestJava SKIPPED$' <<<"$graph"
 grep -q '^:devtestJar SKIPPED$' <<<"$graph"
 if grep -Eq '^:(compileJava|processResources|classes|jar|build|check|test|ee-extras[^:]*):? ' <<<"$graph"; then echo "Unexpected production graph" >&2; exit 1; fi
 ./gradlew "${args[@]}" devtestJar
 [[ ! -e build/classes/java/main && ! -e build/libs/going-nuclear-extras-0.1.0-candidate.jar ]]
)
MAPPED_JSON=$(python3 scripts/going-1080-toolchain.py "$GRADLE_USER_HOME" "$ROOT/going-nuclear-extras-mod")
printf 'MAPPED fixture .256 %s\n' "$MAPPED_JSON"
JAR="$ROOT/going-nuclear-extras-mod/build/libs/going-nuclear-extras-0.1.0-candidate-devtest.jar"
python3 - "$JAR" "$MAPPED_JSON" "$OFFICIAL/receipt.json" <<'PY'
import sys,json,zipfile,tomllib,pathlib
p=pathlib.Path(sys.argv[1]); m=json.loads(sys.argv[2]); r=json.load(open(sys.argv[3]))['goingMappedArtifact']
assert all(m[k]==r[k] for k in ['neoforge','mode','name','officialPins','embeddedConfigSha256'])
with zipfile.ZipFile(p) as z:
 names=z.namelist(); assert z.testzip() is None and len(names)==len(set(names))
 for c in ('GoingLabelDevtest.class','PcbWorldLabelProbe.class'):
  assert 'tfcstudio/goingnuclearextras/devtest/'+c in names
 assert all(n.endswith('/') or n in ('META-INF/MANIFEST.MF','META-INF/neoforge.mods.toml') or (n.startswith('tfcstudio/goingnuclearextras/devtest/') and n.endswith('.class')) for n in names)
 d=tomllib.loads(z.read('META-INF/neoforge.mods.toml').decode()); assert [x['modId'] for x in d['mods']]==['going_nuclear_extras_devtest']
 assert d['mods'][0]['version']=='1.0.0-1080-fixture'
PY
cp -- "$JAR" "$OUT/"
(cd "$OUT"; sha256sum ./*.jar > SHA256SUMS; cat SHA256SUMS)
python3 - "$OUT" "$MAPPED_JSON" "$OFFICIAL/receipt.json" "$(git rev-parse HEAD)" <<'PY'
import sys,os,pathlib,json,hashlib
out=pathlib.Path(sys.argv[1]); m=json.loads(sys.argv[2]); prior=json.load(open(sys.argv[3]));p=out/'going-nuclear-extras-0.1.0-candidate-devtest.jar'
assert set(x.name for x in out.iterdir())=={p.name,'SHA256SUMS'}
receipt={'status':'PASS_FIXTURE_SOURCE_BUILD_ONLY','sourceCommit':sys.argv[4],'githubRunId':os.getenv('GITHUB_RUN_ID'),'githubRunAttempt':os.getenv('GITHUB_RUN_ATTEMPT'),'neoforge':'21.1.256','java':'Temurin 21.0.13.1+2-LTS','gradle':'8.14.3','mappedArtifact':m,'officialPairedRun':52973852171,'officialPairedSource':prior['sourceCommit'],'officialPairedMappedSha256':prior['goingMappedArtifact']['sha256'],'officialProducts':prior['jars'],'fixture':{'name':p.name,'size':p.stat().st_size,'sha256':hashlib.sha256(p.read_bytes()).hexdigest()},'mainCompiled':False,'gameAcceptance':False,'release':False}
(out/'receipt.json').write_text(json.dumps(receipt,indent=2)+'\n')
PY
echo GRADLE_FIXTURE_256_PASS

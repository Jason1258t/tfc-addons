#!/usr/bin/env python3
"""Verify actual ModDev .256 inputs and binary mapped compile artifact, read only.

The shipped userdev's embedded config is pinned, and any separate resolved config
must be byte-identical. ModDev's official NFR binary mapping is not its source
recompile path. Never mistake a cache filename for actual compiler provenance.
"""
import hashlib,json,pathlib,sys,zipfile

VERSION='21.1.256'
PINS={
 'universal':'e0a08bae5cea95be96c09770530f5643bb183af8af59c64694eb346cb4c93fa4',
 'userdev':'c6959e3d8f8a79a91210e7c2c69c4d0f57a6c2b8764ed9821e82ac69757ab22a',
 'config':'7516e36ed920a1004e5ea1c786bd51c80b5ae7b50ccd92e1352d8596d1bebd4e',
 'neoform':'3fcdf0f0d115774cfceaf206a05a6dc964e2189bfd00f5b5f863e37f4b7733c7',
 'moddev':'e4cab1e28fcede52101ffc5bb5052fe8a4dd41b699992c52c8ec1c267e306017',
 'runtime':'6f5b0aae7e423efeea21cb848c5096e76fc4eec40256cbefdcfaa1583b197c07',
 'sources':'f4fb32a6b34ef7cb1f529dcccd2e9980eb2edf5298b4de0832af4b9bcfa86b81',
 'pom':'5db4973b7e7287af664ee745c106dd1b5720ee5fdb82ae23f2ec230a417fdcb3',
}
NEOFORM='1.21.1-20240808.144430'

def req(condition,message):
 if not condition: raise RuntimeError(message)

def digest(file,algorithm='sha256'):
 req(file.is_file() and not file.is_symlink(),'missing/nonregular artifact '+file.name)
 with file.open('rb') as f:return hashlib.file_digest(f,algorithm).hexdigest()

def verify(file,expected,label):
 req(digest(file)==expected,'MAVEN PIN mismatch '+label);return file

def one(root,name,expected,optional=False):
 found=list(root.rglob(name))
 if not found and optional:return None
 req(len(found)==1,f'MAVEN PIN expected one {name}, found {len(found)}')
 return verify(found[0],expected,name)

def manifest_files(project):
 # NeoFormRuntime's manifest is Java Properties. Our expected Maven coordinates
 # are ASCII with escaped colons; on Linux/macOS paths here are absolute plain
 # filenames. Reject unexpected escapes in expected rows, not silently unescape.
 f=project/'build/tmp/createMinecraftArtifacts/nfrt_artifact_manifest.properties'
 req(f.is_file(),'actual NFR artifact manifest missing')
 rows={}
 for raw in f.read_text().splitlines():
  line=raw.strip()
  if not line or line.startswith(('#','!')):continue
  req('=' in line,'unexpected manifest row format')
  key,val=line.split('=',1);key=key.replace('\\:',':')
  req(key not in rows,'duplicate NFR coordinate '+key);rows[key]=val
 return rows

def consumed(rows,key,root,expected_name,expected_hash):
 req(key in rows,'NFR manifest missing coordinate '+key)
 raw=rows[key];req('\\' not in raw and raw.startswith('/'),'unexpected NFR path encoding '+key)
 p=pathlib.Path(raw);req(p.name==expected_name and p.resolve().is_relative_to(root.resolve()),'NFR path not in pinned artifact cache '+key)
 return verify(p,expected_hash,key)

def verify_layout(home,project,version=VERSION,mode='binaryWithNeoForge',pins=PINS):
 home=pathlib.Path(home);project=pathlib.Path(project);cache=home/'caches/modules-2/files-2.1/net.neoforged';nf=cache/'neoforge'/version
 rows=manifest_files(project)
 prefix=f'net.neoforged:neoforge:{version}'; base=f'neoforge-{version}'
 universal=consumed(rows,prefix+':universal',nf,base+'-universal.jar',pins['universal'])
 userdev=consumed(rows,prefix+':userdev',nf,base+'-userdev.jar',pins['userdev'])
 neoform=consumed(rows,f'net.neoforged:neoform:{NEOFORM}@zip',cache/'neoform'/NEOFORM,f'neoform-{NEOFORM}.zip',pins['neoform'])
 # This is the verified official *embedded* config from the resolved userdev,
 # not a supposition that a separate moddev-config artifact must be downloaded.
 with zipfile.ZipFile(userdev) as z:
  req(z.namelist().count('config.json')==1,'userdev config entry missing/duplicate')
  data=z.read('config.json');req(hashlib.sha256(data).hexdigest()==pins['config'],'embedded userdev config SHA mismatch')
  cfg=json.loads(data);req(cfg.get('mcp')==f'net.neoforged:neoform:{NEOFORM}@zip' and cfg.get('universal')==prefix+':universal' and cfg.get('sources')==prefix+':sources','embedded userdev configuration coordinates')
 separate=one(nf,base+'-moddev-config.json',pins['config'],optional=True)
 if separate is not None:req(separate.read_bytes()==data,'separate config differs from embedded')
 # Sources metadata can be present in NFR input manifest even in binary mode.
 if prefix+':sources' in rows:
  consumed(rows,prefix+':sources',nf,base+'-sources.jar',pins['sources'])
 else:one(nf,base+'-sources.jar',pins['sources'],optional=True)
 one(nf,base+'.pom',pins['pom'],optional=True)
 plugin=one(cache/'moddev-gradle/2.0.148','moddev-gradle-2.0.148.jar',pins['moddev'])
 runtime=one(cache/'neoform-runtime/2.0.31','neoform-runtime-2.0.31-all.jar',pins['runtime'])
 # ModDev 2.0.148 official binary/no-recomp branch produces gameJarNoRecompWithNeoForge
 # from NeoFormRuntime's binaryWithNeoForge node (CI log), with the same InjectZipContentAction
 # as its compiledWithNeoForge source branch. Actual project JAR must equal that result.
 results=home/'caches/neoformruntime/intermediate_results'
 candidates=list(results.glob(mode+'_*.txt'));req(len(candidates)==1,f'expected one {mode} metadata, found {len(candidates)}')
 other='compiledWithNeoForge' if mode=='binaryWithNeoForge' else 'binaryWithNeoForge'
 req(not list(results.glob(other+'_*.txt')),'unexpected alternate mapping mode')
 meta=candidates[0];j=meta.with_name(meta.stem+'_output.jar');m=json.loads(meta.read_text())
 req(m.get('type')==mode and m.get('hashValue')==meta.stem.split('_',1)[1],'NFR result metadata identity')
 comp=m.get('components',{});a=comp.get('injectSource[0].cache-key',{}).get('annotation','')
 req(a==' from '+str(universal),'mapped artifact does not use exact pinned universal')
 action=comp.get('action implementation',{})
 req(action.get('value')==digest(runtime,'sha1'),'mapped action runtime SHA1 mismatch')
 # FileHashService abbreviates Gradle home under ~/.gradle but the checksum
 # and basename still bind the actual pinned runtime artifact verified above.
 req(str(action.get('annotation','')).endswith('/neoform-runtime/2.0.31/'+digest(runtime,'sha1')+'/neoform-runtime-2.0.31-all.jar'),'mapped action runtime path mismatch')
 mapped=digest(j);actual=project/'build/moddev/artifacts'/f'{base}.jar'
 req(digest(actual)==mapped,'actual ModDev compiler JAR differs from mapped result')
 with zipfile.ZipFile(actual) as z:
  names=z.namelist();req(z.testzip() is None and 'net/minecraft/server/level/ServerLevel.class' in names and 'net/minecraft/client/Minecraft.class' in names and 'net/neoforged/neoforge/common/NeoForge.class' in names,'mapped .256 class surface invalid')
 return {'neoforge':version,'mode':mode,'name':actual.name,'size':actual.stat().st_size,'sha256':mapped,'metadataSha256':digest(meta),'embeddedConfigSha256':pins['config'],'resolvedSeparateConfig':separate is not None,'officialPins':dict(pins)}

if __name__=='__main__':
 req(len(sys.argv)==3,'args: GRADLE_USER_HOME project')
 print(json.dumps(verify_layout(sys.argv[1],sys.argv[2]),sort_keys=True))

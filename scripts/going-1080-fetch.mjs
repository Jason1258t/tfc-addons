// #1080 CI-only input acquisition: exact already-authorized pack and author-published CurseMaven file.
// Never upload/cache third-party JARs, never download the pack/workspace/world.
import { createHash } from 'node:crypto';
import { mkdir, writeFile, rename, rm } from 'node:fs/promises';
import path from 'node:path';

const SNAPSHOT = '20261117-180033-6dff';
const SNAP_HASH = '283e8d5ce472bfddc661acf3f578a41609c4e33fc132500b810df41dc1fe3029';
const MODS = Object.freeze([
  ['ImmersiveEngineering-1.21.1-12.4.2-194.jar', 14232121, '45942985a4a4aebf265b8e22a0c54a96208637471f36f2532ff5d4911322debc'],
  ['TerraFirmaCraft-NeoForge-1.21.1-4.2.9.jar', 65360027, '46582bee3ad7f9086abc648970a0d0acb62993bfa30cdaa68a7195f6daae08e3'],
  ['cc-tweaked-1.21.1-forge-1.120.2.jar', 3126327, 'e8651fe24b384e925e563c9ad077644744474e2e7c0adb8e6d5b4757598dce9f'],
  ['create-1.21.1-6.0.10.jar', 19123767, 'ef87fe5709f1ba1f5b8bb20a2925b5afb4669e178fd6d8bf10c167759eefe37a'],
  ['electroenergetics-1.21.1-1.1.2.jar', 4774551, '6789d11eb8e6bb00aa24c192a5ea471d3b710fffc9c45a03e79bc1979f48c233'],
]);
// Author file page https://www.curseforge.com/minecraft/mc-mods/going-nuclear/files/9245876
// publishes exact coordinate curse.maven:going-nuclear-1732437:9245876.
const GOING = ['goingnuclear-0.512-5-1.jar',1511602,'aa645231f9ebece38aaa64c9692b0a0c06a2a76da66835c6af9242ec0ce27961'];
const GOING_URL = 'https://cursemaven.com/curse/maven/going-nuclear-1732437/9245876/going-nuclear-1732437-9245876.jar';
const hash = (b) => createHash('sha256').update(b).digest('hex');
function require(ok, message) { if (!ok) throw new Error(message); }

async function get(url, headers, size, digest, what) {
  // Never send the pack token to another host; any redirect is a refusal.
  const r = await fetch(url, {headers:{...headers,'Accept-Encoding':'identity'},redirect:'error',signal:AbortSignal.timeout(120_000)});
  require(r.ok, `${what}: HTTP status ${r.status}`);
  // Pack's snapshot GET may be chunked/gzipped by its authorized proxy. Validate the
  // decoded stream incrementally to the exact byte cap; require advertised length only
  // if the transfer is uncompressed and provides one. The final SHA and size are mandatory.
  const encoding=r.headers.get('content-encoding');
  const length=r.headers.get('content-length');
  require(!encoding || encoding==='identity' || encoding==='gzip',`${what}: unexpected encoding`);
  if(length!==null && (!encoding || encoding==='identity'))
    require(Number(length)===size,`${what}: content length mismatch`);
  const chunks=[]; let bytes=0;
  for await (const chunk of r.body) {
    bytes += chunk.length; require(bytes<=size, `${what}: size limit`); chunks.push(chunk);
  }
  const b=Buffer.concat(chunks,bytes);
  require(bytes===size && hash(b)===digest, `${what}: SHA/size mismatch`);
  return b;
}
async function save(dest, [name,size,sha], b) {
  require(b.length===size && hash(b)===sha, `${name}: save pin`);
  const final=path.join(dest,name), tmp=final+'.stage';
  await writeFile(tmp,b,{mode:0o600,flag:'wx'}); await rename(tmp,final);
  console.log(`PIN ${name} ${size} ${sha}`);
}

const fixture=process.argv[2]==='fixture';
require(process.argv.length===2 || (process.argv.length===3 && fixture),'unknown input set');
const selected=fixture?MODS.filter(([name])=>name.startsWith('create-')||name.startsWith('electroenergetics-')):MODS;
const runner=process.env.RUNNER_TEMP;
require(process.env.GITHUB_ACTIONS==='true' && runner && path.isAbsolute(runner),'CI-only input staging');
const dest=path.join(runner,'going-1080-inputs');
const pack=process.env.TFC_PACK_URL, token=process.env.TFC_PACK_TOKEN;
require(pack && token,'pack read-only credential unavailable');
const base=new URL(pack);
require(base.protocol==='https:' && !base.username && !base.password && !base.search && !base.hash,'pack URL must be HTTPS');
const root=base.href.replace(/\/+$/,'');
await mkdir(dest,{mode:0o700});
try {
  const headers={Authorization:`Bearer ${token}`};
  const raw=await get(`${root}/pack/snapshots/${SNAPSHOT}`,headers,467048,SNAP_HASH,'snapshot');
  const snap=JSON.parse(raw.toString('utf8'));
  require(snap.id===SNAPSHOT && snap.mc==='1.21.1' && snap.loader==='neoforge-21.1.251' && snap.files.length===2641,'snapshot identity');
  for(const [name,size,sha] of selected){
    const rows=snap.files.filter(f=>f.path===`mods/${name}`);
    require(rows.length===1 && rows[0].kind==='mod' && rows[0].size===size && rows[0].sha256===sha,`${name}: snapshot pin`);
    const b=await get(`${root}/blobs/${sha}`,headers,size,sha,name);
    await save(dest,[name,size,sha],b);
  }
  // This public dependency comes straight from the published coordinate, without pack credentials.
  await save(dest,GOING,await get(GOING_URL,{},GOING[1],GOING[2],GOING[0]));
  console.log(`PIN snapshot ${SNAPSHOT} ${SNAP_HASH}; ${selected.length+1} total input jars only`);
} catch(e) {
  await rm(dest,{recursive:true,force:true});
  // Do not echo token, URLs, response body, or request details in public logs.
  console.error('Exact input acquisition blocked:',e instanceof Error && !e.message.includes('https:') ? e.message : 'network/permission mismatch');
  process.exitCode=1;
}

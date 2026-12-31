#!/usr/bin/env python3
"""Pure synthetic fixture for the format/paths; no Gradle, network, or game."""
import importlib.util,json,pathlib,tempfile,hashlib,zipfile,sys
sys.dont_write_bytecode=True
here=pathlib.Path(__file__).parent
spec=importlib.util.spec_from_file_location('toolchain',here/'going-1080-toolchain.py');m=importlib.util.module_from_spec(spec);spec.loader.exec_module(m)

def check_rejected(name,fn):
 try:fn()
 except Exception as e: print('PASS reject',name,':',str(e));return
 raise AssertionError('unsafe accepted '+name)

def setup(root):
 h=root/'gradle';p=root/'project';cache=h/'caches/modules-2/files-2.1/net.neoforged';nf=cache/'neoforge/21.1.256';prefix='net.neoforged:neoforge:21.1.256';base='neoforge-21.1.256';pins={};rows={}
 def file(parent,name,body):
  d=parent/hashlib.sha1(body).hexdigest();d.mkdir(parents=True,exist_ok=True);q=d/name;q.write_bytes(body);return q
 u=file(nf,base+'-universal.jar',b'test universal');pins['universal']=m.digest(u);rows[prefix+':universal']=u
 cfg=json.dumps(dict(mcp='net.neoforged:neoform:'+m.NEOFORM+'@zip',universal=prefix+':universal',sources=prefix+':sources')).encode();pins['config']=hashlib.sha256(cfg).hexdigest()
 import io
 b=io.BytesIO()
 with zipfile.ZipFile(b,'w') as z:z.writestr('config.json',cfg)
 ud=file(nf,base+'-userdev.jar',b.getvalue());pins['userdev']=m.digest(ud);rows[prefix+':userdev']=ud
 ne=file(cache/'neoform'/m.NEOFORM,f'neoform-{m.NEOFORM}.zip',b'test neoform');pins['neoform']=m.digest(ne);rows[f'net.neoforged:neoform:{m.NEOFORM}@zip']=ne
 so=file(nf,base+'-sources.jar',b'test sources');pins['sources']=m.digest(so);rows[prefix+':sources']=so
 pins['pom']=hashlib.sha256(b'pom').hexdigest()
 d=file(cache/'moddev-gradle/2.0.148','moddev-gradle-2.0.148.jar',b'test moddev');pins['moddev']=m.digest(d)
 r=file(cache/'neoform-runtime/2.0.31','neoform-runtime-2.0.31-all.jar',b'test runtime');pins['runtime']=m.digest(r)
 manifest=p/'build/tmp/createMinecraftArtifacts/nfrt_artifact_manifest.properties';manifest.parent.mkdir(parents=True);manifest.write_text('\n'.join(k.replace(':','\\:')+'='+str(v) for k,v in rows.items())+'\n')
 res=h/'caches/neoformruntime/intermediate_results';res.mkdir(parents=True);tag='binaryWithNeoForge_0123456789abcdef';meta=res/(tag+'.txt');meta.write_text(json.dumps(dict(type='binaryWithNeoForge',hashValue=tag.split('_')[1],components={'injectSource[0].cache-key':{'annotation':' from '+str(u)},'action implementation':{'value':m.digest(r,'sha1'),'annotation':str(r)}})))
 out=res/(tag+'_output.jar')
 with zipfile.ZipFile(out,'w') as z:
  for n in ('net/minecraft/server/level/ServerLevel.class','net/minecraft/client/Minecraft.class','net/neoforged/neoforge/common/NeoForge.class'):z.writestr(n,b'fixture')
 actual=p/'build/moddev/artifacts'/f'{base}.jar';actual.parent.mkdir(parents=True);actual.write_bytes(out.read_bytes())
 return h,p,pins,manifest,meta,actual,ud,nf,cfg,u,out

with tempfile.TemporaryDirectory(prefix='going-1080-toolchain-test-') as td:
 root=pathlib.Path(td)
 def fresh(name):return setup(root/name)
 h,p,pins,*rest=fresh('valid');proof=m.verify_layout(h,p,pins=pins);assert proof['mode']=='binaryWithNeoForge' and proof['resolvedSeparateConfig'] is False
 print('PASS actual binary layout without standalone config; embedded config verified')
 h,p,pins,man,meta,act,ud,nf,cfg,u,out=fresh('separate');q=nf/'optional/neoforge-21.1.256-moddev-config.json';q.parent.mkdir();q.write_bytes(cfg);assert m.verify_layout(h,p,pins=pins)['resolvedSeparateConfig']
 print('PASS byte-identical separately resolved config')
 h,p,pins,man,meta,act,ud,nf,cfg,u,out=fresh('separate-bad');q=nf/'optional/neoforge-21.1.256-moddev-config.json';q.parent.mkdir();q.write_bytes(b'wrong');check_rejected('separate config mismatch',lambda:m.verify_layout(h,p,pins=pins))
 h,p,pins,man,meta,act,ud,nf,cfg,u,out=fresh('missing');man.write_text('\n'.join(l for l in man.read_text().splitlines() if ':userdev' not in l));check_rejected('missing actual userdev coordinate',lambda:m.verify_layout(h,p,pins=pins))
 h,p,pins,man,meta,act,ud,nf,cfg,u,out=fresh('duplicate');man.write_text(man.read_text()+man.read_text().splitlines()[0]+'\n');check_rejected('duplicate coordinate',lambda:m.verify_layout(h,p,pins=pins))
 h,p,pins,man,meta,act,ud,nf,cfg,u,out=fresh('escape');outside=root/'neoforge-21.1.256-universal.jar';outside.write_bytes(u.read_bytes());man.write_text(man.read_text().replace(str(u),str(outside)));check_rejected('manifest path escape',lambda:m.verify_layout(h,p,pins=pins))
 h,p,pins,man,meta,act,ud,nf,cfg,u,out=fresh('universal');u.write_bytes(b'corrupt');check_rejected('universal SHA mismatch',lambda:m.verify_layout(h,p,pins=pins))
 h,p,pins,man,meta,act,ud,nf,cfg,u,out=fresh('embedded');
 with zipfile.ZipFile(ud,'w') as z:z.writestr('config.json',cfg+b' ')
 pins['userdev']=m.digest(ud);check_rejected('embedded config SHA mismatch',lambda:m.verify_layout(h,p,pins=pins))
 h,p,pins,man,meta,act,ud,nf,cfg,u,out=fresh('mode');meta.rename(meta.with_name(meta.name.replace('binaryWithNeoForge','compiledWithNeoForge')));check_rejected('unexpected recomp result',lambda:m.verify_layout(h,p,pins=pins))
 h,p,pins,man,meta,act,ud,nf,cfg,u,out=fresh('meta');d=json.loads(meta.read_text());d['components']['injectSource[0].cache-key']['annotation']=' from /wrong/universal.jar';meta.write_text(json.dumps(d));check_rejected('wrong binary universal source',lambda:m.verify_layout(h,p,pins=pins))
 h,p,pins,man,meta,act,ud,nf,cfg,u,out=fresh('runtime');d=json.loads(meta.read_text());d['components']['action implementation']['value']='0'*40;meta.write_text(json.dumps(d));check_rejected('wrong NFR action runtime',lambda:m.verify_layout(h,p,pins=pins))
 h,p,pins,man,meta,act,ud,nf,cfg,u,out=fresh('actual');act.write_bytes(b'not mapped output');check_rejected('wrong actual compiler artifact',lambda:m.verify_layout(h,p,pins=pins))
 h,p,pins,man,meta,act,ud,nf,cfg,u,out=fresh('extra');meta.with_name('binaryWithNeoForge_duplicate.txt').write_text(meta.read_text());check_rejected('multiple binary result metadata',lambda:m.verify_layout(h,p,pins=pins))
 print('PASS all 13 layout checks')

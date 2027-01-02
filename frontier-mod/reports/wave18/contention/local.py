"""One authorized Mac slot, one local stage per invocation. Run in frontier-mod."""
import hashlib, json, os, re, shutil, subprocess as sp, sys, time
from pathlib import Path

sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from contention_1204 import plan

def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()

def pressure():
    return int(re.search(r'(\d+)%',sp.check_output(['memory_pressure','-Q'],text=True))[1])

number,phase=sys.argv[1:]
assert re.fullmatch('[0-9]{2}',number) and phase in ('last','restore')
base=Path('build/mac-lot-'+number)
cache=Path.home()/'.cache/tfc-plans'
mods={Path(k):v for k,v in plan()['mods'].items()}
manifest=Path.home()/'.local/share/forge-spirits/industry-handoff-20261229/forge-1230-preflight/6dff.manifest.json'
pack={f['path']:f['sha256'] for f in json.loads(manifest.read_text())['files']}
for jar in ('Firmalife-NeoForge-1.21.1-3.0.14.jar','TerraFirmaCraft-NeoForge-1.21.1-4.2.9.jar','Patchouli-1.21.1-93-NEOFORGE.jar',
            'create-1.21.1-6.0.10.jar','geckolib-neoforge-1.21.1-4.8.3.jar'):
    mods[cache/'pack/mods'/jar]=pack['mods/'+jar]
jars={p.name:v for p,v in mods.items()}
assert len(jars)==len(mods) and all(sha(k)==v for k,v in mods.items())
if phase=='last':
    base.mkdir(mode=0o700)
    (base/'mods').mkdir()
    (base/'config').mkdir()
    (base/'config/neoforge-server.toml').write_text('advertiseDedicatedServerToLan = false\n')
    for p in mods:
        shutil.copyfile(p,base/'mods'/p.name)
    (base/'libraries').symlink_to(cache/'stand/neoforge-21.1.251/libraries')
    (base/'eula.txt').write_text('eula=true\n')
    (base/'server.properties').write_text("""server-ip=127.0.0.1
server-port=0
online-mode=false
enforce-secure-profile=false
enable-rcon=false
enable-query=false
level-type=minecraft:flat
view-distance=3
simulation-distance=3
sync-chunk-writes=true
spawn-protection=0
allow-flight=true
""")
else:
    prior=json.loads((base/'last.json').read_text())
    assert prior['ok'] and prior['log']==sha(base/'last.txt') and (base/'world/level.dat').is_file()
assert {p.name:sha(p) for p in (base/'mods').glob('*.jar')}==jars
props=(base/'server.properties').read_text().splitlines()
assert 'server-ip=127.0.0.1' in props and 'server-port=0' in props
args='libraries/net/neoforged/neoforge/21.1.251/unix_args.txt'
cmd=['java','-Xms256m','-Xmx1536m','-XX:ActiveProcessorCount=2','-XX:+UseSerialGC',
     '-Djava.awt.headless=true','-Dterminal.jline=false','-Dterminal.ansi=false','@'+args,'nogui']
log=base/(phase+'.txt')
proof=dict(mods=jars,argv=cmd,args=sha(base/args),start=time.strftime('%FT%T%z'),free=pressure(),
           props=sha(base/'server.properties'),rssKiB=0,commands=[])
assert proof['free']>=30 and not (base/(phase+'.json')).exists()
start=time.monotonic()
with log.open('x') as out:
    p=sp.Popen(cmd,cwd=base,stdin=sp.PIPE,stdout=out,stderr=sp.STDOUT,text=True)
    proof['pid']=p.pid
    print(base,phase,p.pid,proof['free'])
    def send(command):
        print(command)
        proof['commands'].append(command)
        try:
            print(command,file=p.stdin,flush=True)
        except BrokenPipeError:
            pass
    while p.poll() is None:
        time.sleep(3)
        rss=sp.run(['ps','-o','rss=','-p',str(p.pid)],capture_output=True,text=True).stdout.strip()
        if not rss:
            break
        proof['rssKiB']=max(proof['rssKiB'],int(rss))
        proof['free']=min(proof['free'],pressure())
        output=log.read_text(errors='replace')
        if 'stop' in proof['commands']:
            continue
        if proof['free']<17 or time.monotonic()-start>200:
            send('stop')
        elif 'Done (' in output and not proof['commands']:
            send('frontier-lot18 '+phase)
        elif 'FRONTIER LOT18 ' in output:
            send('frontier-lot18 report')
            send('stop')
    proof['exit']=p.wait()
out=log.read_text(errors='replace')
marker=plan()['steps'][phase=='restore']['expect'][0]
proof.update(log=sha(log),end=time.strftime('%FT%T%z'),markers=[x for x in out.splitlines() if 'FRONTIER LOT18 ' in x])
proof['ok']=proof['exit']==0 and 'ASSERTFAIL' not in out and marker in out and 'All dimensions are saved' in out
(base/(phase+'.json')).write_text(json.dumps(proof,indent=2)+'\n')
print(proof['exit'],proof['free'],proof['rssKiB'],proof['markers'],proof['ok'])

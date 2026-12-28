"""Disposable C2 chain. Only the JVM created here for 'cut' may be killed."""
from pathlib import Path
import hashlib, os, queue, shutil, signal, subprocess, sys, threading, time

base=Path.home()/'.cache/tfc-plans'
stand=base/'stand'
candidates=Path.home()/'vscodeProjects/tfc-taskmanager/.cache/mcp/candidates'
step=sys.argv[1]
output=Path.cwd()/'build/c2'
seed=Path(os.environ.get('C1_SAVES','../../Frontier-c1/frontier-mod/build/c1'))
source,commands={
    'expand':(seed/'seed',[8,'frontierc1 verify16','frontierc1 add17',7,'frontierc1 verify17','frontierc1 add30','time set 48000',12,'frontierc1 verify30']),
    'first':('expand',[9,'frontierc1 verify30']),
    'second':('first',[9,'frontierc1 verify30']),
    'c1':(seed/'second',[9,'frontierc1 verify30']),
    'cut':('second',[7,'frontierc1 verify30','frontierc2 fund','save-all flush','frontierc2 arm','time set 72000']),
    'recover':('cut',[7,'time set 72000',7,'frontierc2 held']),
    'repeat':('recover',[8,'frontierc2 held']),
    'bind':('second',[7,'frontierc2 move']),
    'missing':('bind',[7,'time set 72000',6,'frontierc2 missing']),
    'return':('missing',[12,'frontierc2 returned']),
    'unload':('bind',[6,'gamerule spawnChunkRadius 0','forceload remove all',22,'time set 72000',4,'frontierc2 unloaded','forceload add 0 0 31 31',12,'frontierc2 moved']),
    'reload':('unload',[10,'frontierc2 moved'])
}[step]
run=output/'servers'/step
run.mkdir(parents=True,exist_ok=False)
world=run/'world'
if isinstance(source,str):
    source=run.parent/source
    if not (source/'complete').is_file(): raise RuntimeError('missing previous stage')
    source=source/'world'
shutil.copytree(source,world)
(run/'libraries').symlink_to(stand/'neoforge-21.1.251/libraries')
shutil.copyfile(stand/'run/eula.txt',run/'eula.txt')
(run/'server.properties').write_text('server-ip=127.0.0.1\nserver-port=0\nenable-rcon=false\nlevel-type=minecraft:flat\ngenerate-structures=false\nview-distance=3\nsimulation-distance=3\ndifficulty=peaceful\nspawn-protection=0\n')
mods=run/'mods'
mods.mkdir()
deps=[base/'pack/mods/create-1.21.1-6.0.10.jar',candidates/'CreateNumismatics-1.1.0+neoforge-mc1.21.1.jar']
if step!='missing':
    deps.extend([candidates/'easy_npc-neoforge-1.21.1-7.20.0.jar',candidates/'easy_npc_config_ui-neoforge-1.21.1-7.20.0.jar'])
for jar in deps: (mods/jar.name).symlink_to(jar)
for jar in sorted(Path('build/libs').glob('frontier-*.jar')):
    shutil.copyfile(jar,mods/jar.name)
    print(step,'sha256',jar.name,hashlib.sha256((mods/jar.name).read_bytes()).hexdigest())
args=[os.environ['JAVA_HOME']+'/bin/java','-Xmx1500m','-XX:ActiveProcessorCount=4',
      '-Dfrontier.c1.disposable=true','-Dfrontier.c2.disposable=true']
if step=='cut': args.append('-Dfrontier.c2.interrupt=true')
p=subprocess.Popen(args+['@libraries/net/neoforged/neoforge/21.1.251/unix_args.txt','nogui'],
                   cwd=run,stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True)
lines=queue.Queue()
def drain():
    for line in p.stdout:
        print(line,end='')
        lines.put(line)
    lines.put(None)
threading.Thread(target=drain,daemon=True).start()
def wait_for(text):
    end=time.monotonic()+180
    while time.monotonic()<end:
        line=lines.get(timeout=180)
        if line is None or 'C1 FAIL' in line or 'C2 FAIL' in line: raise RuntimeError(text)
        if text in line: return
    raise TimeoutError(text)
def send(command):
    print(command,file=p.stdin,flush=True)
try:
    wait_for('Done (')
    for cmd in commands:
        if isinstance(cmd,int): time.sleep(cmd)
        else:
            send(cmd)
            if cmd.startswith('frontierc'): wait_for(cmd[8:10].upper()+' PASS '+cmd.split()[1])
            if cmd=='save-all flush': wait_for('Saved the game')
    if step=='cut':
        wait_for('C2 INTERRUPT after shrink')
        p.kill()
        if p.wait(timeout=30)!=-signal.SIGKILL: raise RuntimeError('not SIGKILL')
        print('C2 SIGKILL own child confirmed',p.pid)
    else:
        send('save-all flush')
        wait_for('Saved the game')
finally:
    if p.poll() is None: send('stop')
    p.wait(timeout=120)
if step!='cut' and p.returncode: raise RuntimeError(p.returncode)
(run/'complete').touch()
print('DONE',step)

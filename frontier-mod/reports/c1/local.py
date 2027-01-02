"""Private NeoForge test server. Run from frontier-mod with JAVA_HOME set to JDK 21."""
from pathlib import Path
import os, shutil, subprocess, sys, time, threading, queue

root = Path.cwd()
base = Path.home()/'.cache/tfc-plans'
stand = base/'stand'
step = sys.argv[1]
run = root/'build/c1'/('damaged-map' if step == 'broken' else 'local')
commands = {
    'seed': ['gamerule doDaylightCycle false','time set 0','forceload add 0 0 31 31',5,'frontierc1 seed','time set 24000',12,'frontierc1 verify16'],
    'expand': [10,'frontierc1 verify16','frontierc1 add17',10,'frontierc1 verify17','frontierc1 add30','time set 48000',16,'frontierc1 verify30'],
    'first': [15,'frontierc1 verify30'],
    'second': [15,'frontierc1 verify30'],
    'broken': [5],
}[step]
mods = run/'mods'
if (run.parent/step).exists(): raise SystemExit('output exists, keep the previous run')
if step not in ('seed','broken') and not (run/'world/data/frontier_settlement_roster.dat').is_file():
    raise SystemExit('missing preceding save')
if step == 'broken':
    shutil.copytree(run.parent/'second',run/'world')
    damaged = run/'world/data/frontier_settlement_roster.dat'
    original = damaged.read_bytes()[:23]
    damaged.write_bytes(original)
if step in ('seed','broken'):
    mods.mkdir(parents=True,exist_ok=True)
    if step=='seed' and (run/'world').exists(): raise SystemExit('choose a fresh build/c1/local directory')
    if not (run/'libraries').exists(): (run/'libraries').symlink_to(stand/'neoforge-21.1.251/libraries')
    shutil.copyfile(stand/'run/eula.txt',run/'eula.txt')
    (run/'server.properties').write_text('server-ip=127.0.0.1\nserver-port=0\nenable-rcon=false\nlevel-type=minecraft:flat\ngenerate-structures=false\nview-distance=3\nsimulation-distance=3\ndifficulty=peaceful\nspawn-protection=0\n')
    candidates=Path.home()/'vscodeProjects/tfc-taskmanager/.cache/mcp/candidates'
    for jar in [base/'pack/mods/create-1.21.1-6.0.10.jar',candidates/'easy_npc-neoforge-1.21.1-7.20.0.jar',
                candidates/'easy_npc_config_ui-neoforge-1.21.1-7.20.0.jar',candidates/'CreateNumismatics-1.1.0+neoforge-mc1.21.1.jar']:
        shutil.copy(jar,mods)
for jar in (root/('build/c1/original' if step=='seed' else 'build/libs')).glob('*.jar'):
    shutil.copy(jar,mods)
p = subprocess.Popen([os.environ['JAVA_HOME']+'/bin/java','-Xmx1500m','-XX:ActiveProcessorCount=4','-Dfrontier.c1.disposable=true',
    '@libraries/net/neoforged/neoforge/21.1.251/unix_args.txt','nogui'],cwd=run,stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True)
lines=queue.Queue()
def drain():
    for line in p.stdout:
        print(line,end='',flush=True)
        lines.put(line)
    lines.put(None)
threading.Thread(target=drain,daemon=True).start()
def wait_for(text):
    end=time.monotonic()+180
    while time.monotonic()<end:
        line=lines.get(timeout=180)
        if line is None or 'C1 FAIL' in line: raise RuntimeError(text)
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
            if cmd.startswith('frontierc1 '): wait_for('C1 PASS '+cmd.split()[1])
    send('save-all flush')
    wait_for('Saved the game')
finally:
    if p.poll() is None: send('stop')
    p.wait(timeout=120)
if p.returncode: raise RuntimeError(p.returncode)
if step == 'broken':
    if damaged.read_bytes()!=original: raise RuntimeError('damaged roster overwritten')
    if 'Error loading saved data: frontier_settlement_roster' not in (run/'logs/latest.log').read_text():
        raise RuntimeError('did not exercise disk read')
    print('C1 DAMAGED PASS original 23 bytes unchanged after save-all flush and stop')
else:
    shutil.copytree(run/'world',run.parent/step)

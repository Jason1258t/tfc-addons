# /// script
# requires-python = ">=3.12"
# dependencies = ["nbtlib==2.0.4", "numpy==2.4.4"]
# ///
"""Preview then explicitly approve exactly the same sparse structure. No world access."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys

sys.dont_write_bytecode = True
HERE = Path(__file__).resolve().parent
MOD = HERE.parents[1]
sys.path.insert(0,str(MOD/'art/tradehouse'))
from mockup import create, replay

parser = argparse.ArgumentParser()
parser.add_argument('request',type=Path)
parser.add_argument('--out',type=Path,required=True)
parser.add_argument('--approve',help='SHA-256 of the displayed plan')
args = parser.parse_args()
java = Path(os.environ.get('JAVA_HOME',Path.home()/'.gradle/local-tools/jdk21/Contents/Home'))/'bin'
gson = next((Path.home()/'.gradle/caches/modules-2/files-2.1/com.google.code.gson/gson/2.10.1').glob('*/*.jar'))
classes = MOD/'build/d0-tool'
classes.mkdir(parents=True,exist_ok=True)
cp = os.pathsep.join(map(str,[classes,gson,MOD/'src/main/resources',MOD/'src/devtest/resources']))
subprocess.run([java/'javac','-cp',cp,'-d',classes,MOD/'src/main/java/frontier/materials/Materials.java',
                MOD/'src/devtest/java/frontier/devtest/D0Project.java',HERE/'Resolve.java'],check=True)
raw = subprocess.check_output([java/'java','-cp',cp,'frontier.devtest.Resolve',args.request])
plan = json.loads(raw)
stock = json.loads(args.request.read_text())['stock']
data = json.dumps(plan,sort_keys=True,ensure_ascii=False,indent=2).encode()
digest = hashlib.sha256(data).hexdigest()
print('План',plan['revision'],digest)
short = {}
for item,n in sorted(plan['bill'].items()):
    have = stock.get(item,0)
    if n > have:
        short[item] = n-have
    print(f'{item:42s} нужно {n:4}   есть {have:4}')
print('Не хватает',short)
args.out.mkdir(parents=True,exist_ok=True)
preview = args.out/(digest+'.json')
if not args.approve:
    preview.write_bytes(data)
    print('Проверить карту и повторить с --approve',digest)
    sys.exit(0)
if args.approve != digest or not preview.exists() or preview.read_bytes()!=data:
    sys.exit('Нет подтверждённого предпросмотра этой раскладки')
if short:
    sys.exit('Строительство остановлено')
blocks = {}
for row in plan['layout']:
    if row['keep']:
        continue
    xyz = tuple(row['cell']['pos'][k] for k in 'xyz')
    state = row['state']
    if state.get('fill'):
        sys.exit('Облицовка требует серверной проверки')
    props = ','.join(f'{k}={v}' for k,v in sorted(state['properties'].items()))
    blocks[xyz] = state['id'] + (f'[{props}]' if props else '')
if not blocks:
    sys.exit('Нет новых клеток')
offset = tuple(map(min,zip(*blocks)))
size = tuple(a-b+1 for a,b in zip(map(max,zip(*blocks)),offset))
target = preview.with_suffix('.nbt')
create(blocks,size,offset,target)
actual = {}
replay(target,offset,actual)
if actual!=blocks:
    sys.exit('Ошибка обратного чтения')
print('Начало относительно якоря',offset,'клеток',len(actual),'файл',target)
print('SHA-256 NBT',hashlib.sha256(target.read_bytes()).hexdigest())

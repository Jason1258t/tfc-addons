"""Verify captured dictionary snapshots independently against B, including implicit properties."""
import csv
from pathlib import Path
import re
import sys
sys.dont_write_bytecode = True
HERE=Path(__file__).resolve().parent
sys.path.insert(0,str(HERE.parents[1]/'art/tradehouse'))
from check import decode,read,world,STAGES

alphabet='0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz-_'
def canonical(value):
    block,rest=re.fullmatch(r'Block\{([^}]+)\}(?:\[(.*)\])?',value).groups()
    return block+('['+','.join(sorted(rest.split(',')))+']' if rest else '')

def unpack(path):
    seq={}
    palette={}
    for line in path.read_text().splitlines():
        match=re.search(r'D0 site (\d) (I+) (dict|snapshot) (\w+) (.+)',line)
        if not match:
            continue
        t,stage,op,kind,value=match.groups()
        k=(int(t),stage,kind)
        if op=='snapshot':
            seq[k]=value
        else:
            i,state=value.split(' ',1)
            palette.setdefault(k,{})[alphabet[int(i)]]=canonical(state)
    return {k:[palette[k][c] for c in value] for k,value in seq.items()}

def main():
    snapshots=unpack(HERE/'gallery.log')
    differences=0
    with (HERE/'differences.csv').open('w',newline='') as f:
        out=csv.writer(f,lineterminator='\n')
        out.writerow(['degrees','stage','dx','dy','dz','expected','actual'])
        for t in range(4):
            previous={}
            for i,stage in enumerate(STAGES):
                cells=world(decode(read(stage),i),t)
                def view(kind):
                    return dict(zip(cells,snapshots[t,stage,kind],strict=True))
                before,after=view('before'),view('after')
                assert all(before[p]==previous.get(p,'minecraft:air') for p in cells),(t,stage,'before')
                old_diff=[p for p,v in previous.items() if after[p]!=v]
                diff=[p for p,v in cells.items() if after[p]!=v]
                differences+=len(diff)
                for p in diff:
                    out.writerow([90*t,stage,*p,cells[p],after[p]])
                n=sum(v!='minecraft:air' for v in after.values())
                print(90*t,stage,'cells',n,'added',n-len(previous),'old changes',len(old_diff),'reference differences',len(diff))
                if not t:
                    assert view('thaw')==after
                    if stage=='III':
                        assert view('repair')==after
                assert not old_diff and n==len(cells)
                previous=after
    assert differences==0, f"{differences} differences, see differences.csv"
if __name__=='__main__':
    main()

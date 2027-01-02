"""Offline-only. A distinct key after transport loss. No authority to submit."""
from hashlib import sha256
import json
from pathlib import Path
import sys
from treasury_1205 import plan, require
from treasury_receipt import audit


def second():
    spec=plan()
    original=json.dumps(spec,indent=2)+'\n'
    require(sha256(original.encode()).hexdigest()=='d00411ef858f3587309da7ef02970ba89199d99aca70c00f22d7f45d18ee624e',
            'changed treasury plan')
    for step in spec['steps']:
        step['key']=step['key'].replace('-01-','-02-')
    return spec


if __name__=='__main__':
    if len(sys.argv)==1:
        print(json.dumps(second(),indent=2))
    elif len(sys.argv) in (5,9):
        audit(list(map(Path,sys.argv[1:])),second())
    else:
        raise SystemExit('treasury_second.py [request.json receipt.txt metadata.txt markers.txt [second group]]')

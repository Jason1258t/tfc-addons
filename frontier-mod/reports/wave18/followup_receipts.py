"""Offline-only. Confirm both the probe output and orderly exit using bounded stand excerpts."""
import sys
from absence_1198 import FILES, read, require, sha
from absence_receipts import SEED
from disk_receipt import audit
from followups_1198 import plan

EXPECTED={'disk':('20261230-180842-190e','4997f7d13c6752a26b27ab93d8253349b26fe2759a1d3b8722b22e19fe00e18a'),
          'carry':('20261230-181216-1983','bf7942a2ac00b040d43e4a2749f1cc84f1d068a10fc399ccff803e63a8b8aa08')}


def confirm(name):
    job,digest=EXPECTED[name]
    spec=plan()
    step=next(s for s in spec['steps'] if s['name']==name)
    def artifact(suffix):
        return FILES/f'visit-{name}.{suffix}'
    require(sha(artifact('proof.json'))==digest,'proof changed')
    proof=read(artifact('proof.json'))
    files=[artifact(ext) for ext in ('request.json','receipt.txt','metadata.txt','markers.txt','exit.txt')]
    require(proof['hashes']=={f.name:sha(f) for f in files},'primary changed')
    require(proof['job']==job and proof['parent']==SEED and proof['saveWorld'] is False
            and proof['exited'] is True and proof['verdict']=='passed' and proof['manifest']==spec['manifest']
            and proof['requestKey']==read(files[0])['requestKey'] and proof['mods']==step['mods'],'wrong proof')
    audit(*files[:4],name)
    raw=[s for s in files[3].read_text().splitlines() if s.startswith('[')]
    observed=[s.split('FRONTIER VISIT18 ',1)[1] for s in raw if 'FRONTIER VISIT18 ' in s]
    require(proof['messages']==[s for s in observed if not s.startswith('id=')] and
            proof['idRows']==sum(s.startswith('id=') for s in observed),'evidence drift')
    # stand_log caps each line at 400 characters. Only the complete prefix fields are evidence.
    header,wrapper=files[4].read_text().splitlines()
    require(header.startswith('Задание '+job+', журнал wrapper:') and
            wrapper.startswith('{"ok":true,"booted":true,"exited":true,') and
            '/jobs/'+job+'/standalone/legacy' in wrapper,'boot or exit unconfirmed')
    shutdown=[i for i,line in enumerate(raw) if line.endswith('[net.minecraft.server.MinecraftServer/]: Stopping server')]
    require(len(shutdown)==1 and max(i for i,s in enumerate(raw) if 'FRONTIER VISIT18 ' in s)<shutdown[0]
            and any(s.endswith('ThreadedAnvilChunkStorage: All dimensions are saved')
                    for s in raw[shutdown[0]+1:]),'orderly shutdown unconfirmed')
    print(job,'wrapper=ok,booted,exited stop-and-save=confirmed',digest)


if __name__=='__main__':
    for name in sys.argv[1:] or EXPECTED:
        confirm(name)

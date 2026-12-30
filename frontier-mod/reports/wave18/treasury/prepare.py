"""Stage six patched copies for compilation under build/ only. Never edit the game's source set."""
from pathlib import Path
from subprocess import check_output, run
import json

here = Path(__file__).resolve().parent
module = here.parents[2]
repo = module.parent
draft = module/'build/treasury-draft'
patch = here/'transfer.patch'
names = ['java/frontier/'+name+'.java' for name in ('HomeRequest','SettlementService','HomeStaff','client/HomeScreen')]
names += ['resources/assets/frontier/lang/'+lang+'.json' for lang in ('ru_ru','en_us')]
draft.mkdir()
for name in names:
    rel = 'src/main/'+name
    path = draft/rel
    path.parent.mkdir(parents=True,exist_ok=True)
    path.write_bytes(check_output(['git','show','c43e17af:frontier-mod/'+rel],cwd=repo))
run(['git','apply','-p2','--directory='+draft.relative_to(repo).as_posix(),str(patch)],cwd=repo,check=True)
for lang in names[-2:]:
    source = json.loads((module/'src/main'/lang).read_bytes())
    staged = json.loads((draft/'src/main'/lang).read_bytes())
    assert source.items() <= staged.items()
    assert staged.keys()-source.keys() == {'frontier.home.'+k for k in ('rebind','rebind_help','confirm_rebind')}
print('Staged copies only:',draft)

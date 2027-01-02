"""Read-only comparison of every recorded cohort against the saved 075d roster."""
from absence_1198 import FILES, HERE, plan, require, sha
from absence_receipts import check, PLAN


def match(log, job, groups, roster):
    require(len(roster)==len(set(roster))==6 and all(row.startswith('id=') for row in roster), 'wrong seed')
    require(log.count('Задание '+job+', журнал latest:')==1, 'wrong log')
    rows=[line for line in log.splitlines() if line.startswith('[')]
    require(len(rows)==6*groups, 'missing or unexpected lines')
    for line,expected in zip(rows,roster*groups):
        source,sep,value=line.partition('FRONTIER VISIT18 ')
        require(sep and ' [Server thread/INFO]' in source and 'VisitProbe18:' in source
                and value==expected, 'wrong identity or source '+line)


def audit():
    roster=(HERE/'seed-075d.txt').read_text().splitlines()[2:]
    require(sha(FILES/'1198-4-plan.json')==PLAN,'plan drift')
    spec=plan()
    accepted={}
    for step in spec['steps']:
        name=step['name']
        job,verdict,digest=check(step,accepted,spec)
        if verdict=='failed':
            print(name,job,'failed before first identity')
            continue
        accepted[name]=(job,step['save'])
        if name=='seed':
            continue
        file=FILES/f'abs-{name}.identities.txt'
        groups=len(step['expect'])
        match(file.read_text(),job,groups,roster)
        print(name,job,'rows='+str(groups*6),sha(file))


if __name__=='__main__':
    audit()

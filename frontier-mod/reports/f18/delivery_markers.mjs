// Reproduce addon-stand's server matcher without submitting a job or touching any verdict.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { homedir } from 'node:os';
import { join } from 'node:path';

const [config = new URL('../../stand.json', import.meta.url), ...jobs] = process.argv.slice(2);
const { chains } = JSON.parse(readFileSync(config, 'utf8'));
assert([0, 3].includes(jobs.length), 'expected no jobs, or three IDs in delivery, carry, resume order');
for (const [i, mode] of ['delivery', 'carry', 'resume'].entries()) {
    const chain = chains['frontier-irrigation-' + (i ? 'resume' : 'delivery') + '18'];
    const step = chain.steps.find(s => s.name === mode);
    assert(step && step.kind === 'server' && step.save && step.failOn.includes('ASSERTFAIL'));
    if (mode === 'resume') assert.equal(step.world, 'carry');
    const marker = 'FRONTIER BUILD18 ' + (mode === 'carry'
        ? 'CARRYING pipe=1 valve=0 trips=1'
        : mode.toUpperCase() + ' PASS paid=128 shipped=1+1 replay=blocked pipes=2 valve=1 till=1 hoe=1');
    const matches = text => step.expect.every(re => new RegExp(re, 'm').test(text));
    const text = jobs.length
        ? readFileSync(join(homedir(), '.cache/tfc-plans/stand-queue', jobs[i], 'rcon.txt'), 'utf8')
        : marker + (mode === 'carry' ? '' : ' trips=3 farmerWalk=18.94') + ' ticks=999';
    assert(text.includes(marker) && !text.includes('ASSERTFAIL') && matches(text), mode + ' rejected its own marker');
    const substitutions = mode === 'carry' ? [['pipe=1', 'pipe=0'], ['trips=1', 'trips=2']]
        : [['1+1', '11'], ['1+1', '1+2'], ['paid=128', 'paid=64'], ['replay=blocked', 'replay=accepted'],
            ['pipes=2', 'pipes=1'], ['valve=1', 'valve=0'], ['till=1', 'till=0'], ['hoe=1', 'hoe=0']];
    for (const [from, to] of substitutions)
        assert(!matches(text.replaceAll(from, to)), mode + ' wrongly accepted ' + to);
    console.log('PASS', mode, jobs[i] ?? 'fixture', 'negative checks', substitutions.length);
}

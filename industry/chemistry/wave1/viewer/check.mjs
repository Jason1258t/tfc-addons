import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import * as gas from './gas.mjs';
import * as l1 from './l1.mjs';

const examples = JSON.parse(readFileSync(new URL('./examples.json', import.meta.url)));
const files = process.argv.slice(2);
let count = 0;
for (const {name, rows, expected, file} of examples) {
    const compute = gas[name] ?? l1[name];
    const actual = rows.map(row => compute(...row));
    assert.equal(expected.length, rows.length, name);
    assert.deepEqual(actual, [...expected], name);
    const dir = files[file.startsWith('1241-') ? 0 : 1];
    if (dir && dir !== '-') {
        assert.deepEqual(JSON.parse(readFileSync(join(dir, file))), expected, file);
    }
    count += rows.length;
}
assert.equal(count, 78);
assert.deepEqual(gas.vessels.map(v => v.capacity), [820, 3283, 9851]);
assert.equal(gas.batches(500, 500, 1000), 6);
assert.equal(gas.vessel(1640, 0.5), 'S');
assert.equal(gas.charge(50, 0.75, 0.5), 1);
assert.equal(gas.gate(true, true, true, -1), 'X');
console.log(count, 'calculator examples passed');

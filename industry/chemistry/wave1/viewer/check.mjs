import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import * as gas from './gas.mjs';
import * as al from './aluminum.mjs';
import * as l1 from './l1.mjs';

const examples = JSON.parse(readFileSync(new URL('./examples.json', import.meta.url)));
const files = process.argv.slice(2);
let count = 0;
for (const {name, rows, expected, file} of examples) {
    const compute = gas[name] ?? l1[name] ?? al[name];
    const actual = rows.map(row => compute(...row));
    assert.equal(expected.length, rows.length, name);
    assert.deepEqual(actual, [...expected], name);
    const dir = files[['1241', '1222', '1224'].indexOf(file.split('-')[0])];
    if (dir && dir !== '-') {
        assert.deepEqual(JSON.parse(readFileSync(join(dir, file))), expected, file);
    }
    count += rows.length;
}
assert.equal(count, 110);
const first = al.route(0, 'first', true);
assert.deepEqual([first.fresh, first.stock, first.seeded, first.ticks], [500, 475, 19, 28200]);
assert.deepEqual(first.steps.slice(0, 3).map(row => row[1]), ['Свежая', 'Свежая', 'Возврат']);
for (const mode of ['first', 'ready', 'none']) for (const wash of [true, false]) {
    for (let stored = 0; stored <= 100; stored++) {
        const {n, fresh, stock, seeded, washed, ticks} = al.route(stored, mode, wash);
        assert.equal(stock, fresh - 250*n + al.recovery(n, seeded, washed));
        assert.ok(stock >= 0 && stock < 500 && stored + 5*n >= 100 && stored + 5*n < 105);
        assert.equal(ticks, n*(300+300+400) + 200*washed + 400*(n-seeded) + 200*seeded);
    }
}
assert.deepEqual(gas.vessels.map(v => v.capacity), [820, 3283, 9851]);
assert.equal(gas.batches(500, 500, 1000), 6);
assert.equal(gas.vessel(1640, 0.5), 'S');
assert.equal(gas.charge(50, 0.75, 0.5), 1);
assert.equal(gas.gate(true, true, true, -1), 'X');
console.log(count, 'calculator examples passed');

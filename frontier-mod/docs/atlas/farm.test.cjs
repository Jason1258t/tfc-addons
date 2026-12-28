const assert=require('node:assert/strict')
const farm=require('./farm.js')
const t={operator:'farmer',orders:[{id:'one',amount:96}],seeds:16,rate:10,
  cash:{farmer:16,player:80,town:80,buyer:96,seeds:0}}
const d=farm(t)
assert.deepEqual(d.change,{farmer:72,player:0,town:8,buyer:-96,seeds:16})
assert.deepEqual(farm({...t,orders:t.orders.concat(t.orders)}),d)
assert.throws(()=>farm({...t,orders:[...t.orders,{id:'one',amount:90}]}))
assert.equal(farm({...t,orders:[],carry:90}).carry,90)
const poor=farm({...t,operator:'player',orders:[],cash:{...t.cash,player:16}})
assert.equal(poor.debt,64)
assert.equal(poor.change.town,0)
assert.equal(poor.paid,0)
const free=farm({...t,cash:{...t.cash,player:0,town:0}})
assert.equal(free.employer,null)
assert.equal(free.balance.town,8)
let n=0
for(const operator of ['farmer','player','town']) for(let sale=0;sale<=96;sale++)
for(let rate=0;rate<=100;rate++) for(const carry of [0,1,99]) {
  const r=farm({...t,operator,orders:[{id:'sale',amount:sale}],rate,carry})
  assert.equal(Object.values(r.change).reduce((a,b)=>a+b),0)
  assert.equal(r.debt,0)
  if(operator==='farmer'){
    assert.equal(r.paid,0)
    assert.equal(r.tax*100+r.carry,Math.max(0,sale-16)*rate+carry)
    assert.equal(r.change.player,0)
    assert.equal(r.change.town,r.tax)
  } else {
    assert.equal(r.tax,0)
    assert.equal(r.paid,64)
    assert.equal(r.change[operator],sale-16-64)
    assert.equal(r.change[operator==='player'?'town':'player'],0)
  }
  n++
}
console.log('PASS',n,'farm settlements, repeated and conflicting receipts, private shortfall, independent arrival without employer funds')

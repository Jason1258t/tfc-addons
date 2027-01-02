// Executable design example, in whole spur. Receipts stand for fulfilled orders in a single period.
function farmPeriod({operator, orders, seeds, rate, carry=0, wage=64, cash}) {
  const valid = n => Number.isSafeInteger(n) && n>=0 && n<=1e9
  if (!['farmer','player','town'].includes(operator) || ![seeds,rate,carry,wage].every(valid)
      || rate>100 || carry>99 || !Array.isArray(orders)) throw Error('Некорректный период')
  const ids = new Map()
  const balance = {...cash}
  const keys=['farmer','player','town','buyer','seeds']
  if (!keys.every(k=>valid(balance[k]))) throw Error('Остатки')
  function transfer(from,to,n) {
    if (!valid(n) || balance[from]<n) throw Error('Недостаточно средств')
    balance[from]-=n
    balance[to]+=n
  }
  transfer(operator,'seeds',seeds)
  let sales=0
  for(const {id,amount} of orders) {
    if(!id || !valid(amount)) throw Error('Неверная квитанция')
    if(ids.has(id)){
      if (ids.get(id)!==amount) throw Error('Расхождение квитанций')
      continue
    }
    ids.set(id,amount)
    transfer('buyer',operator,amount)
    sales+=amount
  }
  const independent=operator==='farmer'
  const taxable=independent ? Math.max(0,sales-seeds) : 0
  const cents=taxable*rate+carry
  const tax=Math.floor(cents/100)
  const due=independent?0:wage
  const paid=balance[operator]>=due?due:0
  if (paid) transfer(operator,'farmer',paid)
  if (tax) transfer('farmer','town',tax)
  return {sales,tax,carry:cents%100,paid,debt:due-paid,employer:independent?null:operator,
    change:Object.fromEntries(keys.map(k=>[k,balance[k]-cash[k]])), balance}
}
if(typeof module!=='undefined') module.exports=farmPeriod

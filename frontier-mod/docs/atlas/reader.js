'use strict'
const get=(s,el=document)=>el.querySelector(s)
const all=(s,el=document)=>Array.from(el.querySelectorAll(s))
const pages=all('article')
const links=all('nav a')
const box=get('#search'), light=get('#light'), q=get('#query')
const norm=s=>s.toLowerCase().replaceAll('ё','е')
const blocks=pages.map(p=>all('p,tr,li,h2,h3,pre',p).map(el=>el.textContent.replace(/\s+/g,' ').trim()))
const cells=table=>all('tbody tr',table).map(tr=>all('td',tr).map(c=>c.textContent))
const byId=id=>pages.find(p=>p.id===id)
const insert=(el,html)=>el.insertAdjacentHTML('beforebegin',html)
const num=i=>String(i).padStart(2,'0')
function ref(id,label=byId(id).dataset.name){return '<a href="#'+id+'">'+label+'</a>'}

const photo=get('#home figure')
get('#home h1').innerHTML='Frontier <em>Город и производство</em>'
get('#home h1 + p').remove()
get('#home figcaption').textContent='Концепт торгового квартала · Выберите метку на иллюстрации для перехода к главе'
for(const [x,y,id,label] of [[15,19,'food','Поля'],[13,52,'people','Жители'],[39,47,'factoria','Фактория'],[53,23,'logistics','Склад'],[88,20,'industry','Заводы'],[66,77,'economy','Рынок']]) {
  const a=document.createElement('a')
  a.href='#'+id
  a.className='pin'
  a.style.left=x+'%'
  a.style.top=y+'%'
  a.textContent=label
  a.setAttribute('aria-label',byId(id).dataset.name)
  get('.picture',photo).append(a)
}
photo.insertAdjacentHTML('afterend','<div class="shortcuts">'+[['first-settlement','Первое поселение','Сценарий выпуска'],['state','Что уже работает','Сводка проверок'],['releases','План развития','13 этапов']].map(([id,t,s])=>ref(id,'<small>'+s+'</small>'+t+' ↗')).join('')+'</div>')
get('#home').insertAdjacentHTML('beforeend','<p class="note">Игровой дизайн для TerraFirmaCraft Real World · Редакция документа 1.2 от 28 декабря 2026 года. Номер редакции не связан с версией мода.</p>')

function toggle(buttons,selected){
  buttons.forEach((b,n)=>b.setAttribute('aria-pressed',String(n===selected)))
}
function plan(){
  const tables=all('#factoria table')
  const levels=cells(tables[0]), shapes=cells(tables[1])
  insert(get('#factoria figure'),'<section class="widget" id="plan"><div class="switch">'+levels.map(r=>'<button>'+r[0]+'</button>').join('')+'</div><div class="blueprint"><svg viewBox="-12 -14 324 294" role="img" aria-label="Вид сверху. Передний фасад внизу, один квадрат равен блоку"></svg><div class="desc" aria-live="polite"></div></div><small>Проект расположения · 1 клетка = 1 блок · Требуется проверка в Minecraft</small></section>')
  const keys=all('#plan button')
  const grid=get('#plan svg')
  const colors=['#c59156','#368478','#88aca5','#b55e3c','#678691','#914b32','#a6bab2']
  const order=['I','II','III']
  const pick=k=>{
    toggle(keys,k)
    const [w,d]=levels[k][1].split('×').map(Number)
    const pieces=shapes.map(([name,xx,zz])=>{
      const [x,x2]=xx.split('–').map(Number),[z,z2]=zz.split('–').map(Number)
      return [order.indexOf(name.split(' ')[0]),x*12,(20-z2)*12,(x2-x+1)*12,(z2-z+1)*12,name.split(' · ')[1]]
    })
    let s='<defs><pattern id="grid" width="12" height="12" patternUnits="userSpaceOnUse"><path d="M12 0H0V12" stroke="#264e49" stroke-opacity=".29" fill="none"/></pattern></defs>'
    s+='<rect width="300" height="252" fill="#f3f1e7" stroke="#b3c9bf"/>'
    for(const [i,[t,x,y,b,h,name]] of pieces.entries())if(t<=k)
      s+='<rect x="'+x+'" y="'+y+'" width="'+b+'" height="'+h+'" fill="'+colors[i]+'"><title>'+name+'</title></rect>'
    s+='<rect width="300" height="252" fill="url(#grid)"/><rect y="'+(252-d*12)+'" width="'+w*12+'" height="'+d*12+'" fill="none" stroke="#153c39" stroke-width="2" stroke-dasharray="4 2"/>'
    for(const [i,[t,x,y,b,h,name]] of pieces.entries())if(t<=k && !(k===2 && i===2))
      s+='<text x="'+(x+b/2)+'" y="'+(y+h/2+3)+'" font-size="9" font-weight="700" fill="'+([0,2,6].includes(i)?'#152d2c':'white')+'" text-anchor="middle">'+name+'</text>'
    grid.innerHTML=s+'<text x="0" y="270" font-size="9" fill="#225953">↑ Вход с площади</text><text x="300" y="270" text-anchor="end" font-size="9">'+w+' × '+d+'</text>'
    get('#plan .desc').innerHTML='<small>Размеры, блоки</small><strong>'+levels[k][1]+'</strong><p>'+levels[k][2]+'.</p><p>'+levels[k][3]+'.</p><b>'+['Оставить место справа и за лавкой.','Зарезервировать полосу X = 13–14.','Пол двора сохраняется под конторой. Проезд расширен до 4 блоков.'][k]+'</b>'
  }
  keys.forEach((b,i)=>b.onclick=()=>pick(i))
  pick(2)
}
plan()
function roadmap(){
  const list=cells(get('#releases table'))
  insert(get('#releases h2'),'<section id="road" class="widget"><small>Зависимости этапов · Выберите номер</small><div class="numbers">'+list.map(r=>'<button title="'+r[1]+'" aria-label="'+r[1]+'">'+r[0]+'</button>').join('')+'</div><div class="route" aria-live="polite"></div></section>')
  const btn=all('#road .numbers button')
  const deps=i=>list[i][2].split(', ').filter(v=>v!=='—').map(Number)
  const jump=ids=>ids.map(i=>'<button data-go="'+i+'">'+i+' · '+list[i][1]+'</button>').join('')||'—'
  function render(i){
    toggle(btn,i)
    const [n,t,,what,done]=list[i]
    const next=list.map((_,j)=>j).filter(j=>deps(j).includes(i))
    get('#road .route').innerHTML='<div><small>Нужно</small>'+jump(deps(i))+'</div><div><strong>'+n+' · '+t+'</strong><p>'+what+'</p><small>Приёмка</small>'+done+'</div><div><small>Открывает</small>'+jump(next)+'</div>'
    for(const b of all('#road [data-go]'))b.onclick=()=>render(Number(b.dataset.go))
  }
  btn.forEach((b,i)=>b.onclick=()=>render(i))
  render(6)
}
roadmap()
const foodSteps=cells(all('#food table').find(t=>get('th',t).textContent==='Шаг'))
insert(get('#food h2'),'<section class="widget" id="foodline"><small>Путь заказа · Нажмите на операцию</small><div class="chain">'+foodSteps.map(([t],i)=>'<button>'+t+'</button>'+([0].includes(i)?' + ':i===foodSteps.length-1?'':' → ')).join('')+'</div><div aria-live="polite" class="detail"></div></section>')
const foodButtons=all('#foodline button')
foodButtons.forEach((b,i)=>b.onclick=()=>{
  toggle(foodButtons,i)
  const [,where,what,fail]=foodSteps[i]
  get('#foodline .detail').innerHTML='<b>'+where+'</b> · '+what+'<br><b>При остановке</b> · '+fail
})
foodButtons[1].click()

for(const el of all('#jobs .scroll,#quests .scroll,#trade .scroll,#buildings .scroll,#objects .scroll,#acceptance .scroll,#state .scroll')) {
  const rr=all('tbody tr',el)
  if(rr.length<5)continue
  insert(el,'<label class="filter"><input type="search" placeholder="Фильтр по таблице" aria-label="Фильтр по таблице"><span aria-live="polite"></span></label>')
  const label=el.previousElementSibling, input=get('input',label)
  input.oninput=()=>{
    for(const tr of rr)tr.hidden=!norm(tr.textContent).includes(norm(input.value.trim()))
    get('span',label).textContent=rr.filter(t=>!t.hidden).length+' из '+rr.length
  }
  input.oninput()
}
for(const p of pages){
  const sections=all('h2',p)
  if(p.id==='home'||sections.length<3)continue
  const select=document.createElement('select')
  select.setAttribute('aria-label','Перейти к разделу главы')
  select.add(new Option('Разделы главы  ↓',''))
  sections.forEach((s,i)=>select.add(new Option(s.textContent,i)))
  select.onchange=()=>{if(select.value!=='')sections[+select.value].scrollIntoView();select.value=''}
  get('h1',p).after(select)
}
function show(){
  const p=byId(location.hash.slice(1))||pages[0], i=pages.indexOf(p)
  for(const a of pages)a.hidden=a!==p
  for(const a of links)a.removeAttribute('aria-current')
  links[i].setAttribute('aria-current','page')
  const nav=get('nav')
  if(links[i].offsetTop<nav.scrollTop||links[i].offsetTop+40>nav.scrollTop+nav.clientHeight)
    nav.scrollTop=links[i].offsetTop-nav.clientHeight/3
  for(const img of all('img[data-file]',p))if(!img.hasAttribute('src'))img.src=media[img.dataset.file]
  document.title=p.dataset.name+' · Frontier'
  get('#where').textContent=i?num(i)+'  ·  '+p.dataset.group:'Визуальный справочник'
  get('footer').innerHTML=(i?ref(pages[i-1].id,'← '+pages[i-1].dataset.name):'')+ (i+1<pages.length?ref(pages[i+1].id,pages[i+1].dataset.name+' →'):ref('home','В начало ↑'))
  document.body.classList.remove('open')
  box.close()
  window.scrollTo(0,0)
}
history.scrollRestoration='manual'
window.onhashchange=show
get('#menu').onclick=()=>document.body.classList.toggle('open')
get('.mask').onclick=()=>document.body.classList.remove('open')
get('#print').onclick=()=>window.print()
for(const b of all('.zoom'))b.onclick=()=>{
  const img=get('img',b)
  get('img',light).src=img.src
  get('img',light).alt=img.alt
  light.showModal()
}
for(const d of [box,light]){
  get('.close',d).onclick=()=>d.close()
  d.onclick=e=>{if(e.target===d)d.close()}
}
get('#light img').onclick=()=>light.close()
const hits=get('#hits')
function search(){
  hits.replaceChildren()
  const term=norm(q.value.trim())
  pages.forEach((p,i)=>{
    const title=p.dataset.name
    const row=blocks[i].find(t=>norm(t).includes(term))
    if(term&&!row&&!norm(title).includes(term))return
    const a=document.createElement('a')
    a.href='#'+p.id
    a.textContent=num(i)+'  ·  '+title
    const piece=document.createElement('small')
    if(term&&row){
      const offset=norm(row).indexOf(term)
      piece.textContent=(offset>55?'…':'')+row.slice(Math.max(0,offset-55),offset+term.length+88)
    }else piece.textContent=p.dataset.group
    a.append(piece)
    a.onclick=()=>{
      box.close()
      if(row&&term) setTimeout(()=>{
        if(p.hidden)show()
        const e=all('p,tr,li,h2,h3,pre',p).find(t=>norm(t.textContent.replace(/\s+/g,' ')).includes(term))
        if(!e)return
        const filter=e.closest('.scroll')?.previousElementSibling
        if(e.hidden&&filter?.classList.contains('filter')){get('input',filter).value='';get('input',filter).oninput()}
        e.scrollIntoView({block:'center'})
        e.animate([{backgroundColor:'#f6cf83'},{backgroundColor:'transparent'}],{duration:2100})
      },70)
    }
    hits.append(a)
  })
  if(!hits.children.length)hits.textContent='Совпадений нет. Попробуйте часть слова.'
  hits.scrollTop=0
}
q.oninput=search
q.onkeydown=e=>{if(e.key==='Enter')get('a',hits)?.click()}
function openSearch(){box.showModal();q.value='';search();q.focus()}
get('#find').onclick=get('#searchBtn').onclick=openSearch
document.addEventListener('keydown',e=>{
  if(e.key==='Escape')document.body.classList.remove('open')
  if(!box.open&&!light.open&&((e.key==='/'&&e.target.tagName!=='INPUT')||(e.code==='KeyK'&&(e.ctrlKey||e.metaKey)))){
    e.preventDefault();openSearch()
  }
})
document.addEventListener('click',e=>{
  const a=e.target.closest('a')
  if(a?.hash){document.body.classList.remove('open'); if(a.hash===location.hash)show()}
})
show()

const sheets = all('#art figure').slice(-4)
const gallery = document.createElement('div')
gallery.className='gallery'
sheets[0].before(gallery)
gallery.append(...sheets)

// Example from the economy chapter, with no side effects on the game.
function firstShift(){
  const rows=cells(all('#economy table')[1])
  const prompts=[
    ['На столе лежат две партии товара. Представитель готов заплатить 96 spur.','Продать обе партии'],
    ['Кандидат принял условия. Работа выполнена, пора заплатить за смену.','Перевести 64 работнику'],
    ['После смены работник пришёл в столовую. Повар выдал горячий обед.','Оплатить обед за 16'],
    ['Столовая арендует городскую кухню. Срок платежа наступил.','Перевести 4 в казну'],
    ['Повару нужна соль. Местного запаса нет. Фактория нашла поставщика.','Купить соль за 8'],
    ['В городе осталось 88 spur. Зарплата, обед и аренда сменили получателей. Деньги вышли за его пределы только при импорте.','Пройти снова']
  ]
  insert(get('#economy h2'),'<section class="widget" id="shift"><small>Пробный расчёт · Условные цены · Без связи с игрой</small><div class="till" aria-live="polite"></div><div class="controls"><button id="pay"></button><button id="resetShift">Сначала</button></div></section>')
  const labels=all('#economy table',document)[1].querySelectorAll('th')
  let step=0
  function update(n){
    step=n
    get('.till').innerHTML='<div class="amounts">'+rows[n].slice(1).map((v,i)=>'<div><small>'+labels[i+1].textContent+'</small><strong>'+v+'</strong></div>').join('')+'</div><p><b>'+n+' / 5 · '+rows[n][0]+'</b></p><p>'+prompts[n][0]+'</p>'
    get('#pay').textContent=prompts[n][1]
    get('#resetShift').hidden=n===0||n===5
  }
  get('#pay').onclick=()=>update((step+1)%rows.length)
  get('#resetShift').onclick=()=>update(0)
  update(0)
}
firstShift()

function compareFarms(){
  const modes=[['farmer','Своё хозяйство'],['player','Нанят игроком'],['town','Нанят городом']]
  const signs=n=>n>0?'+'+n:String(n)
  get('#people h2').nextElementSibling.insertAdjacentHTML('afterend',
    '<section class="widget" id="farm"><small>Доход за период · Условные цены в spur</small>'+
    '<div class="controls">'+modes.map(m=>'<button>'+m[1]+'</button>').join('')+'</div>'+
    '<label>Продано кочанов <input type="range" min="0" max="6" value="6"><output>6</output> из 6</label>'+
    '<label>Налог на своё хозяйство <input type="range" min="0" max="30" value="10"><output>10</output> %</label>'+
    '<div class="farmResult" aria-live="polite"></div></section>')
  const buttons=all('#farm button')
  const [qty,rate]=all('#farm input')
  const [qOut,rOut]=all('#farm output')
  let selected=0
  function update(){
    toggle(buttons,selected)
    qOut.value=qty.value
    rOut.value=rate.value
    rate.disabled=selected!==0
    const operator=modes[selected][0]
    const r=farmPeriod({operator,orders:[{id:'meal',amount:16*Number(qty.value)}],seeds:16,rate:Number(rate.value),
      cash:{farmer:16,player:80,town:80,buyer:96,seeds:0}})
    const labels={farmer:'Фермер',player:'Игрок',town:'Казна',buyer:'Столовая',seeds:'Семена'}
    get('#farm .farmResult').innerHTML='<div class="amounts">'+Object.entries(labels).map(([k,name])=>
      '<div><small>'+name+'</small><strong>'+signs(r.change[k])+'</strong></div>').join('')+'</div>'+
      '<p>Столовая заплатила '+r.sales+' за урожай. За семена поставщик получил 16.</p><p>'+
      (selected===0?'Фермер платит '+r.tax+' налога. Зарплата и долг отсутствуют.'+(r.carry?' На следующий период переносится '+r.carry+'/100 spur.':''):
      (selected===1?'Игрок':'Город')+' оплачивает смену фермеру, 64 spur. Урожай и выручка принадлежат нанимателю.')+'</p>'
  }
  buttons.forEach((b,i)=>b.onclick=()=>{selected=i;update()})
  qty.oninput=rate.oninput=update
  update()
}
compareFarms()

function kitchenSales(){
  const heading=all('#logistics h2').find(h=>h.textContent==='Заказ кухни у фермера')
  heading.insertAdjacentHTML('afterend',`
    <section class="widget" id="soup">
      <small>Касса кухни · пробный расчёт в spur</small>
      <p>В каждой варке две миски. Первую уже купили. Проверьте, как меняется выручка при разном спросе на вторую.</p>
      <label>Варок за период <input type="range" min="1" max="6" value="1"><output></output></label>
      <label>Продано вторых мисок <input type="range" min="0" max="1" value="1"><output></output></label>
      <label>Налог фермера <input type="range" min="0" max="100" value="10"><output></output> %</label>
      <div class="summary" aria-live="polite"></div>
      <p>В примере хозяйство продаёт весь заказ по частям. У него нет иных расходов и переноса с прошлого периода. Для кухни ещё предстоит вычесть топливо, посуду, перевозку и оплату труда.</p>
    </section>`)
  const inputs=all('#soup input')
  const labels=all('#soup output')
  const [batches,extra,tax]=inputs
  function update(){
    extra.max=batches.value
    if(+extra.value>+batches.value) extra.value=batches.value
    inputs.forEach((v,i)=>labels[i].value=v.value)
    const n=+batches.value, bowls=n+Number(extra.value), paid=9*n, received=6*bowls
    const farm=farmPeriod({operator:'farmer',orders:[{id:'kitchen',amount:paid}],seeds:0,rate:+tax.value,
      cash:{farmer:0,player:0,town:0,buyer:paid,seeds:0}})
    const amounts=[['Овощи',paid],['Выручка',received],['Фермеру',farm.change.farmer],['В казну',farm.tax],['Кухне',received-paid]]
    get('#soup .summary').innerHTML='<div class="amounts">'+amounts.map(([label,value])=>
      '<div><small>'+label+'</small><strong>'+value+'</strong></div>').join('')+'</div>'+
      '<p>Морковь × '+2*n+', капуста × '+n+'. Продано '+bowls+' из '+2*n+' мисок. Дробный перенос налога — '+(farm.carry/100).toLocaleString('ru-RU')+' spur.</p>'
  }
  inputs.forEach(v=>v.oninput=update)
  update()
}
kitchenSales()

function kitchenPlan(){
  const heading=all('#logistics h3').find(h=>h.textContent==='Как повар пополняет запас')
  heading.insertAdjacentHTML('afterend',`
    <section class="widget" id="pantry">
      <small>План закупок · расчёт на текущий период</small>
      <label>Цель в варках <input type="range" min="1" max="16" value="3"><output></output></label>
      <label>Морковь <input type="range" min="0" max="32" value="6"><output></output></label>
      <label>Капуста <input type="range" min="0" max="16" value="0"><output></output></label>
      <label>Свободный лимит <input type="range" min="0" max="144" value="6"><output></output> spur</label>
      <label>Касса сверх возвратов <input type="range" min="0" max="144" value="18"><output></output> spur</label>
      <div class="summary" aria-live="polite"></div>
      <p>Оба овоща доступны по 3 spur, места и времени на рейсы хватает. 144 spur достаточно для 16 варок с нуля. В книге можно выделить до 999 spur на повторные закупки за период.</p>
    </section>`)
  const inputs=all('#pantry input'), labels=all('#pantry output')
  function update(){
    inputs.forEach((v,i)=>labels[i].value=v.value)
    const [target,carrots,cabbages,limit,cash]=inputs.map(v=>+v.value)
    const budget=Math.min(limit,cash)
    const need=(n,count)=>Math.max(0,n-count)
    const cost=n=>3*(need(2*n,carrots)+need(n,cabbages))
    let possible=target
    while(cost(possible)>budget) possible--
    const amounts=[['Варок из цели',possible],['Купить морковь',need(2*possible,carrots)],['Купить капусту',need(possible,cabbages)],['Расход, spur',cost(possible)]]
    const note=possible<target?'До всей цели не хватает '+(cost(target)-budget)+' spur. Для следующей варки нужно ещё '+(cost(possible+1)-budget)+' spur. Ограничение — '+(cash===limit?'касса и лимит':cash<limit?'касса':'лимит')+'.':
      cost(possible)===0?'Запас уже собран. Покупки не нужны.':'Вся цель достижима. После закупки останется '+(budget-cost(possible))+' spur доступных средств.'
    get('#pantry .summary').innerHTML='<div class="amounts">'+amounts.map(([label,value])=>
      '<div><small>'+label+'</small><strong>'+value+'</strong></div>').join('')+'</div><p>'+note+'</p>'
  }
  inputs.forEach(v=>v.oninput=update)
  update()
}
kitchenPlan()

function hydrationExample(){
  const heading=all('#food h2').find(h=>h.textContent==='Влажность и подготовка поля')
  const soils=['Земля','Глина','Песок','Гравий']
  heading.nextElementSibling.nextElementSibling.insertAdjacentHTML('afterend',`
    <section class="widget" id="hydration">
      <small>Разрез поля · четыре грядки</small>
      <div class="moisture-controls">
        <label>Вклад осадков <output></output><input type="range" min="0" max="60" value="30"></label>
        <label>Минимум, %<input type="number" min="0" max="100" value="55"></label>
        <label>Максимум, %<input type="number" min="0" max="100" value="65"></label>
      </div>
      <label class="plant-range">Культура <select><option>Любая · только границы поля</option><option>Капуста · 10–65%</option><option>Морковь · 15–85%</option></select></label>
      <div class="switch" aria-label="Расположение воды">
        <button>Без воды</button><button>Уровнем ниже</button><button>На высоте пашни</button>
      </div>
      <div class="section-soil">${soils.map((name,i)=>`<label><span></span><b></b>
        <select aria-label="Подслой грядки ${i+1}">${soils.map((label,j)=>`<option value="${j}" ${i===j?'selected':''}>${label}</option>`).join('')}</select>
      </label>`).join('')}</div>
      <div aria-live="polite" class="reading"></div>
      <p>Источник слева от первой грядки. Синяя полоса отмечает зону орошения. Меняйте материал под каждой грядкой и проверяйте каждую клетку. Для допуска должны подойти все четыре.</p>
    </section>`)
  const panel=get('#hydration'), keys=all('button',panel), beds=all('.section-soil label',panel)
  const [rain,min,max]=all('input',panel)
  let mode=2
  function draw(){
    toggle(keys,mode)
    get('output',panel).textContent=rain.value
    const crop=get('.plant-range select',panel).selectedIndex
    const lo=Math.max(min.valueAsNumber,[0,10,15][crop]), hi=Math.min(max.valueAsNumber,[100,65,85][crop])
    const invalid=!min.validity.valid||!max.validity.valid||!(min.valueAsNumber<=max.valueAsNumber)
    const conflict=!invalid && lo>hi
    let dry=0, saturated=0
    beds.forEach((bed,i)=>{
      const layer=Number(get('select',bed).value)
      const wet=i<2*mode
      bed.dataset.layer=layer
      bed.classList.toggle('watered',wet)
      const moisture=Math.min(100,Math.floor((Number(rain.value)+(wet?40:0))*[1,2,.5,.5][layer]))
      const outside=!invalid&&(moisture<lo||moisture>hi)
      bed.classList.toggle('outside',outside)
      const note=conflict?'Нет':outside?(moisture<lo?'Сухо':'Мокро'):invalid?'—':'Норма'
      get('span',bed).innerHTML=moisture+'%<em>'+note+'</em>'
      if(moisture<lo)dry++
      if(moisture>hi)saturated++
      get('b',bed).textContent=['×1','×2','×0,5','×0,5'][layer]
    })
    get('.reading',panel).textContent=invalid?'Проверьте границы от 0 до 100':
      conflict?'Поле и культура не имеют общего диапазона':
      dry+saturated===0?'Готово · 4 из 4 в границах':
      'В границах '+(4-dry-saturated)+' из 4 · сухо '+dry+' · мокро '+saturated
  }
  keys.forEach((b,i)=>b.onclick=()=>{mode=i;draw()})
  panel.oninput=draw
  draw()
}
hydrationExample()

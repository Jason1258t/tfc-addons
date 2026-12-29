// The atlas embeds a copy of the exact Java plans at build time.
function fieldSheet(rows,turns,water) {
  let grid=rows.map(row=>water?row:row.replace(/[V|]/g,'.'))
  for(let n=0;n<turns;n++) grid=Array.from(grid[0],(_,x)=>grid.map(row=>row[x]).reverse().join(''))
  const count=letter=>grid.join('').split(letter).length-1
  const beds=count('F')
  return {grid,beds,paths:count('.'),pipes:count('|'),water:water?beds*25:0}
}
if(typeof module!=='undefined') module.exports=fieldSheet
if(typeof document!=='undefined') {
  const panel=document.querySelector('#layouts')
  const rows=JSON.parse(panel.dataset.fields)
  const controls=panel.querySelectorAll('button')
  const [mode,soil]=panel.querySelectorAll('select')
  const watered=panel.querySelector('input')
  let turns=0
  function display() {
    const drill=mode.selectedIndex===4
    if(drill) turns-=turns%2
    const facing=drill?(turns+1)%4:turns
    const parts=rows[drill&&!watered.checked?5:mode.selectedIndex]
    const {grid,beds,pipes,paths,water}=fieldSheet(parts,turns,watered.checked)
    const board=panel.querySelector('.beds-map')
    board.style.gridTemplateColumns='repeat('+grid[0].length+',1fr)'
    board.style.maxWidth=grid[0].length*34+'px'
    board.replaceChildren()
    const marks={F:['bed','≡','Грядка'],'.':['walk','·','Проход'],V:['tap','↓←↑→'[facing],'Выход вентиля'],'|':['pipe',facing%2?'━':'┃','Труба']}
    for(const char of grid.join('')) {
      const tile=document.createElement('span')
      const [style,icon,name]=marks[char]
      tile.className=style
      tile.textContent=icon
      tile.title=name
      board.append(tile)
    }
    const limit=Number(soil.value)
    const advice=drill?'Проход '+(turns?'на север':'на юг')+'. Нужны лошадь, сеялка и шесть семян одной культуры.':
      limit<beds?'Нужна мотыга выше уровнем. Лимит посева — '+limit+'.':
      'Свободно после посева — '+(limit-beds)+' из '+limit+'.'
    panel.querySelector('output').textContent=grid[0].length+'×'+grid.length+' · грядок '+beds+' · проходов '+paths+
      (watered.checked?' · вентиль '+['на юг','на запад','на север','на восток'][facing]+' · секций в контуре '+pipes+' · до '+water+' мБ за подачу. ':' · без полива. ')+advice
  }
  controls[0].onclick=()=>{turns=(turns+(mode.selectedIndex===4?2:1))%4;display()}
  mode.onchange=soil.onchange=watered.onchange=display
  display()
}

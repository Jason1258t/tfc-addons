// Read-only sources. Only the chosen HTML output is written.
const fs = require('node:fs')
const path = require('node:path')
const assert = require('node:assert/strict')
const { marked } = require('marked')
process.chdir(path.join(__dirname, '..'))
const portable = process.argv[2] === '--portable'
const target = portable ? process.argv[3] : 'index.html'
assert(target && target.endsWith('.html'), 'Use --portable FILE.html')
const read = f => fs.readFileSync(f, 'utf8')
const esc = s => s.replaceAll('&','&amp;').replaceAll('<','&lt;').replaceAll('>','&gt;').replaceAll('"','&quot;')
const book = 'GAME_DESIGN_DOCUMENT.md'
const pages = [{file:book, name:'Обзор проекта', id:'home', group:'Frontier'}]
let group
for(const line of read(book).split('\n')) {
  if(line.startsWith('### ')) group = line.slice(4)
  const m = line.match(/^- \[(.+)\]\((.+\.md)\)$/)
  if (m) pages.push({file:m[2],name:m[1],id:path.basename(m[2],'.md'),group})
}
pages.push({file:'atlas/README.md', name:'О справочнике', id:'help',group:'Справка'})
assert.equal(new Set(pages.map(p=>p.id)).size,pages.length)
for(const dir of ['design','content','implementation','roadmap']) {
  for(const name of fs.readdirSync(dir).filter(x=>x.endsWith('.md')))
    assert(pages.some(x=>x.file===dir+'/'+name),'Missing navigation '+name)
}
const rows = s => s.split('\n').filter(l=>l.startsWith('| ')).map(l=>l.slice(1,-1).split('|').map(x=>x.trim()))
function dag(list, field) {
  const keys = new Set()
  for (const r of list) {
    assert(!keys.has(r[0]), 'Duplicate '+r[0])
    if(r[field]!=='—') for(const k of r[field].split(', ')) assert(keys.has(k),'Bad dependency '+k+' in '+r[0])
    keys.add(r[0])
  }
  return keys.size
}
const quests = rows(read('content/quests.md')).filter(r=>/^[PAFTBILS]\d+$/.test(r[0]))
const stages = rows(read('roadmap/releases.md')).filter(r=>/^\d+$/.test(r[0]))
assert.equal(dag(quests,2),37)
assert.equal(dag(stages,2),13)
const lots = require('../..'+'/src/main/resources/data/frontier/market/catalog.json').lots
const fromDoc = rows(read('content/trade.md')).filter(r=>r.length===6).slice(1)
assert.deepEqual(fromDoc, lots.map(l=>[l.role==='supplier'?'Снабженец':'Скупщик',l.direction==='player_buys'?'Купить':'Продать',l.item.labelRu+' × '+l.item.count,'`'+l.item.id+'`',String(l.priceSpur),l.maxUsesByTier.join(' / ')]))
const media = new Map()
const articles = pages.map((p,i)=>{
  let source = read(p.file)
  for(const block of source.match(/(?:^\|.*\n)+/gm)||[]) {
    const lines = block.trim().split('\n')
    assert(lines.every(l=>l.split('|').length===lines[0].split('|').length),p.file+' '+lines[0])
  }
  const rel = f => path.normalize(path.join(path.dirname(p.file), f))
  let html = marked.parse(source, {gfm:true})
    .replace(/href="([^"]+)"/g,(match,link)=>{
      if(link.startsWith('https://'))return match+' target="_blank" rel="noopener"'
      const file = rel(link)
      if(file==='index.html')return 'href="#home"'
      assert(fs.existsSync(file),'Missing file '+file)
      if(file.endsWith('wardrobe.png'))return 'href="#objects"'
      if(file==='../art/pilots/README.md')return 'href="'+file+'"'
      const page = pages.find(x=>x.file===file)
      assert(page,'Missing target '+file)
      return 'href="#'+page.id+'"'
    })
    .replace(/<p><img src="([^"]+)" alt="([^"]*)"><\/p>/g,(_,src,alt)=>{
      const file = rel(src)
      assert(fs.existsSync(file),'Missing image '+file)
      if(!media.has(file))media.set(file,portable?'data:image/png;base64,'+fs.readFileSync(file).toString('base64'):file)
      return '<figure><div class="picture"><button class="zoom" aria-label="Увеличить изображение"><img data-file="'+file+'" alt="'+alt+'"></button></div><figcaption>'+alt+'</figcaption></figure>'
    })
    .replaceAll('<table>', '<div class="scroll"><table>').replaceAll('</table>','</table></div>')
    .replace(/<code>(#[0-9A-F]{6})<\/code>/g,'<code class="swatch" style="--color:$1">$1</code>')
  if(portable)html=html.replace(/<a href="\.\.\/art\/pilots\/README.md">(.+?)<\/a>/g,'$1 (<code>art/pilots/README.md</code>)')
  if(!i) {
    html=html.replace(/<p><a href="#home">Визуальный справочник.+?<\/p>/,'')
      .replace(/<h2>Книга проекта[\s\S]+?<h2>Граница выпуска/,'<h2>Граница выпуска')
  }
  return '<article id="'+p.id+'" hidden data-name="'+esc(p.name)+'" data-group="'+esc(p.group)+'">'+html+'</article>'
})
let prevGroup=''
const nav = pages.map((p,i)=>{
  const heading = prevGroup!==p.group && i?'<h3>'+esc(p.group)+'</h3>':''
  prevGroup=p.group
  return heading+'<a href="#'+p.id+'"><small>'+String(i).padStart(2,'0')+'</small>'+esc(p.name)+'</a>'
}).join('\n')
const shell = read('atlas/template.html')
const assets=JSON.stringify(Object.fromEntries(media))
const output=shell.replace('@CSS@',()=>read('atlas/style.css')).replace('@NAV@',()=>nav)
  .replace('@PAGES@',()=>articles.join('\n')).replace('@MEDIA@',()=>assets).replace('@JS@',()=>read('atlas/farm.js')+'\n'+read('atlas/reader.js'))
fs.writeFileSync(target,output)
console.log(target, pages.length+' pages, '+media.size+' images, '+quests.length+' quests, '+stages.length+' stages, '+lots.length+' lots verified')

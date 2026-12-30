// Run against a read-only book. Write only a fresh, separate overlay.
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import assert from 'node:assert/strict'

const [book, toolkit, target] = process.argv.slice(2)
assert(book && toolkit && target, 'Expected quests directory, toolkit dist and new output directory')
const source = path.dirname(fileURLToPath(import.meta.url))
const load = name => import(pathToFileURL(path.resolve(toolkit, name + '.js')))
const { parseSnbt, stringifySnbt } = await load('snbt')
const { buildQuestBook } = await load('ftbQuests')
const read = file => parseSnbt(fs.readFileSync(file, 'utf8'))
const name = 'frontier_first_settlement.snbt'
const chapter = read(path.join(source, name))
const delta = read(path.join(source, 'ru_ru.delta.snbt'))
const groups = read(path.join(book, 'chapter_groups.snbt'))
const ru = read(path.join(book, 'lang/ru_ru.snbt'))
const dir = path.join(book, 'chapters')
const chapters = []
for (const file of fs.readdirSync(dir).filter(f => f.endsWith('.snbt'))) {
  const prior = read(path.join(dir, file))
  if (file === name) assert.deepEqual(prior, chapter, 'Existing Frontier chapter differs')
  else chapters.push(prior)
}
assert(groups.chapter_groups.some(g => g.id === chapter.group), 'Missing chapter group')
assert(!chapters.some(c => c.group === chapter.group && Number(c.order_index) === Number(chapter.order_index)), 'Chapter position taken')
const other = JSON.stringify([groups, chapters, read(path.join(book, 'data.snbt'))])
const used = new Set(other.match(/[A-F0-9]{16}/g))
for (const file of fs.readdirSync(path.join(book, 'reward_tables')).filter(f => f.endsWith('.snbt'))) {
  for (const id of JSON.stringify(read(path.join(book, 'reward_tables', file))).match(/[A-F0-9]{16}/g) ?? []) used.add(id)
}
function register(id) {
  assert.match(id, /^[0-7][A-F0-9]{15}$/)
  assert(!used.has(id), 'ID collision ' + id)
  used.add(id)
}
register(chapter.id)
// The book is a save format. Preserve the two independent inventory tasks and their progress IDs.
assert.equal(chapter.id, '435852C03BB6A5C5')
assert.equal(chapter.quests.length, 25)
const p1 = chapter.quests.find(q => q.id === '738E62A4F7C82F64')
assert.deepEqual(p1.dependencies, ['2359463898171ED7'])
assert.deepEqual(p1.tasks.map(t => [t.id, t.type, t.item.id, Number(t.item.count)]), [
  ['69C63921DE4ADDAE', 'item', 'frontier:factoria_core', 1],
  ['22413302EA513178', 'item', 'frontier:market_planner', 1],
])
const positions = new Set()
const graph = new Map()
const keys = new Set(['chapter.' + chapter.id + '.title', 'chapter.' + chapter.id + '.chapter_subtitle'])
for (const q of chapter.quests) {
  register(q.id)
  const point = [Number(q.x), Number(q.y)].join(',')
  assert(!positions.has(point), 'Overlapping quests at ' + point)
  positions.add(point)
  assert(q.tasks.length && !q.rewards?.length)
  if (q !== p1) assert(q.tasks.length === 1 && q.tasks[0].type === 'checkmark')
  keys.add('quest.' + q.id + '.title')
  keys.add('quest.' + q.id + '.quest_desc')
  for (const t of q.tasks) {
    register(t.id)
    if (t.type === 'checkmark') keys.add('task.' + t.id + '.title')
    else {
      assert.equal(t.type, 'item')
      assert(['frontier:factoria_core', 'frontier:market_planner'].includes(t.item.id))
    }
  }
  graph.set(q.id, q.dependencies ?? [])
}
assert.equal([...graph.values()].filter(d => !d.length).length, 1)
const done = new Set()
function visit(id, stack) {
  assert(graph.has(id), 'Unknown dependency ' + id)
  assert(!stack.includes(id), 'Dependency cycle ' + id)
  if (done.has(id)) return
  for (const dep of graph.get(id)) visit(dep, [...stack, id])
  done.add(id)
}
for (const id of graph.keys()) visit(id, [])
assert.deepEqual(new Set(Object.keys(delta)), keys)
for (const key of keys) {
  assert(/[а-яё]/i.test(String(delta[key])), key)
  if (Object.hasOwn(ru, key)) assert.deepEqual(ru[key], delta[key], 'Conflicting translation ' + key)
}
const merged = { ...ru, ...delta }
const encode = object => {
  const snbt = stringifySnbt(object)
  assert.deepEqual(parseSnbt(snbt), object)
  return snbt + '\n'
}
const parsed = buildQuestBook({groups, chapters: [...chapters, chapter], lang: {ru_ru: merged}}, 'ru_ru')
const added = parsed.chapters.find(c => c.id === chapter.id)
assert.equal(added.title, delta['chapter.' + chapter.id + '.title'])
assert.equal(added.quests.length, graph.size)
assert(added.quests.every(q => q.title === delta['quest.' + q.id + '.title']))
const overlay = path.join(target, 'config/ftbquests/quests')
const localized = encode(merged)
const data = encode(chapter)
fs.mkdirSync(target)
fs.mkdirSync(path.join(overlay, 'chapters'), {recursive:true})
fs.mkdirSync(path.join(overlay, 'lang'))
fs.writeFileSync(path.join(overlay, 'chapters', name), data)
fs.writeFileSync(path.join(overlay, 'lang/ru_ru.snbt'), localized)
console.log(added.title, chapter.id, graph.size, 'quests,', keys.size, 'keys,', parsed.chapters.length, 'chapters')

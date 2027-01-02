// Run from any directory after compileJava. First argument is a scratch folder,
// containing frontier-mod/src/main/resources exported from c850bddc (see README).
import fs from 'node:fs';
import path from 'node:path';
import assert from 'node:assert/strict';
import { fileURLToPath } from 'node:url';
import os from 'node:os';

const mod = fileURLToPath(new URL('../..', import.meta.url));
const temp = path.resolve(process.argv[2]);
const tools =
  process.env.TFC_MCP_DIR || path.join(os.homedir(), 'vscodeProjects/tfc-taskmanager/scripts/mcp');
process.env.TFC_ADDONS_DIR ||= mod;
const { resourceLayers, loadModel } = await import(path.join(tools, 'resources.mjs'));
const { renderId, renderModel, loadTexture } = await import(path.join(tools, 'render.mjs'));
const directions = ['north', 'east', 'south', 'west'];

const structureOnly = Boolean(process.env.FRONTIER_PAVILION);
for (const stage of ['base', 'pilot']) {
  if (stage === 'base' && (structureOnly || process.env.FRONTIER_REFRESH)) continue;
  const root = path.join(stage === 'base' ? path.join(temp, 'frontier-mod') : mod, 'src/main/resources');
  const assets = path.join(root, 'assets/frontier');
  const layers = resourceLayers({ addon: root });
  const out = path.join(temp, stage);
  fs.mkdirSync(out, { recursive: true });
  const save = (name, r) => {
    const warnings = r.lines?.filter((l) => /[❌⚠]/u.test(l)) ?? [...r.warnings];
    assert(
      r.png && !warnings.length && ![...(r.textures ?? [])].some(([, ref]) => !ref),
      name + ' ' + JSON.stringify(r.lines ?? warnings),
    );
    fs.writeFileSync(path.join(out, name + '.png'), r.png);
  };
  const render = (name, id, opts = {}) =>
    save(name, renderId(layers, id, { size: 280, aa: 2, kind: 'block', ...opts }));
  // Fast path after changing only inventory display.gui.
  const itemViews = (id) => {
    for (const size of [16, 32, 144])
      render(id + '-' + size, 'frontier:' + id, { kind: 'item', size, aa: size === 144 ? 2 : 1 });
  };
  if (process.argv.length > 3) {
    if (stage === 'pilot') process.argv.slice(3).forEach(itemViews);
    continue;
  }
  const block = (id) => loadModel(layers, 'frontier:block/' + id);
  const piece = (model, x, y, z) => ({ model, affine: [1, 0, 0, x, 0, 1, 0, y, 0, 0, 1, z] });
  const stateModels = {};
  const sections = {};
  const edge = ['north','east','south','west'];
  const corner = ['north_west','north_east','south_east','south_west'];
  for (const id of ['factoria_core', 'market_stall', 'factoria_frame', 'factoria_roof']) {
    const { variants } = JSON.parse(fs.readFileSync(path.join(assets, 'blockstates', id + '.json')));
    const oriented = ['factoria_core', 'market_stall'].includes(id);
    if (!oriented && stage === 'pilot') {
      const frame = id === 'factoria_frame';
      const roles = frame ? ['deck','foot','post'] : ['center', ...edge, ...corner];
      assert.equal(Object.keys(variants).length, roles.length * (frame ? 1 : 2) + 1);
      assert.equal(variants['formed=false'].model, 'frontier:block/' + id);
      stateModels[id] = block(id);
      render(id + '-north', 'frontier:' + id, {state: 'formed=false,section=' + roles[0] + (frame ? '' : ',snowy=false')});
      for (const role of roles) {
        const state = 'formed=true,section=' + role + (frame ? '' : ',snowy=false');
        const v = variants[state];
        const side = edge.indexOf(role), turn = corner.indexOf(role);
        const suffix = side >= 0 ? 'edge' : turn >= 0 ? 'corner' : ['deck','center'].includes(role) ? 'formed' : role;
        const name = id + '_' + suffix;
        assert.equal(v.model, 'frontier:block/' + name);
        assert.equal(v.y ?? 0, Math.max(0,side,turn) * 90);
        stateModels[name] ??= block(name);
        sections[role] = {model: stateModels[name], y: v.y ?? 0};
        if (!frame) render(id + '-' + role + '-snow', 'frontier:' + id, {state: state.replace('snowy=false', 'snowy=true')});
        const tag = frame ? role === 'post' : role === 'north_west';
        render(tag ? id+'_formed-north' : id+'-'+role,'frontier:'+id,{state});
      }
      continue;
    }
    assert.equal(Object.keys(variants).length, oriented ? 8 : 2);
    for (const value of [false, true]) {
      const field = id === 'market_stall' ? 'system' : 'formed';
      const asset = id + (value && field === 'formed' ? '_formed' : '');
      stateModels[asset] = block(asset);
      for (const [i, d] of (oriented ? directions : ['north']).entries()) {
        const state = (oriented ? 'facing=' + d + ',' : '') + field + '=' + value;
        const v = variants[state];
        assert.equal(v.model, 'frontier:block/' + asset);
        assert.equal(v.y ?? 0, i * 90);
        if (structureOnly) continue;
        const key = asset + (value && field === 'system' ? '_system' : '');
        render(key + '-' + d, 'frontier:' + id, { state });
        if (!i) render(key + '-front', 'frontier:' + id, { state, view: 'north' });
      }
    }
  }
  if (!structureOnly) {
    for (const name of fs.readdirSync(path.join(assets, 'models/item')).filter((f) => f.endsWith('.json'))) {
      itemViews(name.slice(0, -5));
    }
    // An oblique study of the generated sprite. Model faces are extruded by one texel
    // for inspection only. The inventory above uses the real item/generated parent.
    const sprite = loadModel(layers, 'frontier:item/market_planner');
    const tex = loadTexture(layers, sprite.textures.layer0);
    assert.equal(tex.w, 16);
    const pixels = [];
    for (let y = 0; y < 16; y++)
      for (let x = 0; x < 16; x++)
        if (tex.a[y * 16 + x]) {
          const faces = Object.fromEntries(
            [...directions, 'up', 'down'].map((d) => [d, { uv: [x, y, x + 1, y + 1], texture: '#layer0' }]),
          );
          pixels.push({ from: [15 - x, 15 - y, 7.5], to: [16 - x, 16 - y, 8.5], faces });
        }
    const study = {
      ...sprite,
      generated: false,
      elements: pixels,
      display: { gui: { rotation: [20, 212, 0] } },
    };
    save('planner-angle', renderModel(layers, [{ model: study }], { size: 256, aa: 2 }));

  }
  const structure = [];
  for (let x = -1; x <= 1; x++)
    for (let z = -1; z <= 1; z++) {
      const mounted = (role, fallback, height) => {
        const part = sections[role] ?? {model: stateModels[fallback], y: 0};
        structure.push({...piece(part.model, x, height, z), y: part.y});
      };
      const side = [z < 0 ? 'north' : z > 0 ? 'south' : '', x < 0 ? 'west' : x > 0 ? 'east' : ''];
      mounted(x && z ? 'foot' : 'deck', 'factoria_frame_formed', -1);
      mounted(side.filter(Boolean).join('_') || 'center', 'factoria_roof_formed', 1);
      if (x && z) mounted('post', 'factoria_frame_formed', 0);
    }
  structure.push(piece(stateModels.factoria_core_formed, 0, 0, 0));
  assert.equal(structure.length, 23);
  save('assembled', renderModel(layers, structure, { size: 432, view: 'north', aa: 2 }));
  save('axon', renderModel(layers, structure, { size: 432, aa: 2 }));
  if (stage === 'pilot') {
    const roof = structure.filter((p) => p.affine[7] === 1);
    save('underside', renderModel(layers, roof, { size: 360, aa: 2, view: 'bottom' }));
    save('canvas', renderModel(layers, roof, { size: 360, aa: 2, view: 'top' }));
    const broken = structure
      .filter((p) => !(p.affine[3] === 0 && p.affine[7] === 1 && p.affine[11] === 0))
      .map((p) => ({
        ...p,
        y: 0,
        model:
          stateModels[
            p.affine[7] === -1
              ? 'factoria_frame'
              : p.affine[7] === 1
                ? 'factoria_roof'
                : p.affine[3] || p.affine[11]
                  ? 'factoria_frame'
                  : 'factoria_core'
          ],
      }));
    assert.equal(broken.length, 22);
    save('broken', renderModel(layers, broken, { size: 432, view: 'north', aa: 2 }));
    save(
      'floor',
      renderModel(
        layers,
        structure.filter((p) => p.affine[7] !== 1),
        { size: 432, aa: 2 },
      ),
    );

    if (structureOnly) continue;
    for (const id of [
      'tfc:wood/workbench/oak',
      'tfc:wood/barrel/oak',
      'tfc:wood/planks/oak',
      'tfc:rock/bricks/granite',
      'minecraft:cartography_table',
      'minecraft:barrel',
    ])
      render(id.split(':')[1].replaceAll('/', '_'), id);
    for (const id of ['tfc:unrefined_paper', 'tfc:metal/rod/wrought_iron', 'tfc:metal/saw/wrought_iron'])
      render(id.split(':')[1].replaceAll('/', '_'), id, { kind: 'item', size: 96, aa: 1 });
  }
  console.log(stage, 'inventory, state models, structure and sprite study rendered');
}

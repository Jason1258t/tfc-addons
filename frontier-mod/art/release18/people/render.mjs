import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
assert(process.env.TFC_MCP_DIR, 'Set TFC_MCP_DIR to the installed TFC Scripts mcp directory');
const { renderModel, loadTexture } = await import(path.join(process.env.TFC_MCP_DIR, 'render.mjs'));
const dir = import.meta.dirname;
// Review props stay outside the pack. With a folder argument, render each skin in it.
const source = process.argv[3] ? path.resolve(process.argv[3]) : dir;
const png = (p) => path.join(path.basename(p) === 'study.png' ? dir : source, path.basename(p));
const layers = [
  {
    label: 'Frontier Classic',
    kind: 'addon',
    has: (p) => p.endsWith('.png') && fs.existsSync(png(p)),
    read: (p) => (p.endsWith('.png') ? fs.readFileSync(png(p)) : null),
  },
];
assert(process.argv[2], 'Supply an output folder');
const out = path.resolve(process.argv[2]);
fs.mkdirSync(out, { recursive: true });
const files = fs.readdirSync(source).filter(name => /^(guest|trader|worker)_.*[.]png$/.test(name)).sort();
assert(files.length > 0, 'No skins in ' + source);
for (const file of files) {
  const role = path.basename(file, '.png').replace(/^worker_/, '');
  const id = 'frontier:entity/' + path.basename(file, '.png');
  const skin = loadTexture(layers, id);
  assert(skin.w === 64 && skin.h === 64);
  const views = {
    front: [0, 180, 0],
    angle: [8, 211, 0],
    side: [0, 90, 0],
    back: [6, 336, 0],
    work: [10, 211, 0],
    grip: [0, 90, 0],
  };
  if (!['courier', 'cheesemaker', 'cook'].includes(role)) {
    delete views.work;
    delete views.grip;
  }
  for (const [view, rotation] of Object.entries(views)) {
    const elements = [];
    const pose = view === 'work' || view === 'grip';
    const stride = pose && role === 'courier' ? 24 : 0;
    // Player coordinates use feet at y=24, head at -8. North is the front.
    function part(u, v, x, y, z, w, h, d, pad = 0, angle = 0, pivot = [x, y, z]) {
      const from = [8 - x - w - pad, 20 - y - h - pad, 8 + z - pad],
        to = [8 - x + pad, 20 - y + pad, 8 + z + d + pad];
      function face(a, b, c, e) {
        for (let j = b; j < b + e; j++)
          for (let i = a; i < a + c; i++) {
            const alpha = skin.a[j * 64 + i];
            assert(alpha === 255 || (pad && alpha === 0), role + ' UV ' + i + ',' + j);
          }
        return { texture: '#skin', uv: [a, b, a + c, b + e].map((i) => i / 4) };
      }
      const faces = {
        north: face(u + d, v + d, w, h),
        south: face(u + 2 * d + w, v + d, w, h),
        east: face(u, v + d, d, h),
        west: face(u + d + w, v + d, d, h),
        up: { ...face(u + d, v, w, d), rotation: 180 },
        down: { ...face(u + d + w, v, w, d), rotation: 180 },
      };
      const el = { from, to, faces };
      if (angle) el.rotation = { axis: 'x', origin: [8 - pivot[0], 20 - pivot[1], 8 + pivot[2]], angle };
      elements.push(el);
    }
    for (const outer of [false, true]) {
      const layer = outer ? 0.25 : 0;
      part(outer ? 32 : 0, 0, -4, -8, -4, 8, 8, 8, outer ? 0.5 : 0, pose ? 9 : 0, [0, 0, 0]);
      part(16, outer ? 32 : 16, -4, 0, -2, 8, 12, 4, layer);
      const lift = pose ? (role === 'courier' ? 59 : 54) : 0;
      part(40, outer ? 32 : 16, -8, 0, -2, 4, 12, 4, layer, lift, [-5, 2, 0]);
      part(outer ? 48 : 32, 48, 4, 0, -2, 4, 12, 4, layer, lift, [5, 2, 0]);
      part(0, outer ? 32 : 16, -4, 12, -2, 4, 12, 4, layer, stride, [0, 12, 0]);
      part(outer ? 0 : 16, 48, 0, 12, -2, 4, 12, 4, layer, -stride, [0, 12, 0]);
    }
    // These review props live only in this projection, outside the resource pack.
    if (pose) {
      const box = (x, y, z, w, h, d, u, v, tw, th) => {
        const faces = {};
        for (const k of ['north', 'south', 'east', 'west', 'up', 'down'])
          faces[k] = { texture: '#prop', uv: [u, v, u + tw, v + th].map((i) => i / 4) };
        elements.push({ from: [8 - x - w, 20 - y - h, 8 + z], to: [8 - x, 20 - y, 8 + z + d], faces });
      };
      if (role === 'courier') box(-4, 1, -12, 8, 8, 9, 0, 0, 8, 8);
      else if (role === 'cheesemaker') {
        box(-4, 3, -11, 8, 4, 6, 8, 0, 8, 4);
        box(-3, 3, -12, 6, 4, 1, 8, 0, 6, 4);
        box(-3, 3, -5, 6, 4, 1, 8, 0, 6, 4);
      } else {
        box(-3, 6, -11, 6, 2, 6, 16, 0, 8, 3);
        box(-4, 4, -12, 8, 2, 8, 16, 0, 8, 3);
        box(-4, 3.8, -12, 8, 0.2, 8, 16, 3, 8, 1);
        box(-3, 3.5, -11, 6, 0.3, 6, 16, 4, 6, 6);
      }
    }
    const model = {
      id,
      textures: { skin: id, prop: 'frontier:entity/study' },
      elements,
      display: { gui: { rotation } },
    };
    const r = renderModel(layers, [{ model }], { size: 512, aa: 2 });
    assert.equal([...r.warnings].length, 0, [...r.warnings].join());
    fs.writeFileSync(path.join(out, (process.argv[3] ? path.basename(file, '.png') : role) + '-' + view + '.png'), r.png);
  }
}

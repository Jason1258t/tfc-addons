// Orthographic inspection of the local PNGs. Positions, pivots, UV origins and
// deformations follow VillagerModel.createBodyModel() in the local 1.21.1 profile.
// These temporary cuboids are never exported to assets or registered in game.
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import os from 'node:os';
import { fileURLToPath } from 'node:url';
const mod = fileURLToPath(new URL('../../..', import.meta.url));
const mcp = process.env.TFC_MCP_DIR || path.join(os.homedir(), 'vscodeProjects/tfc-taskmanager/scripts/mcp');
process.env.TFC_ADDONS_DIR ||= mod;
const { resourceLayers } = await import(path.join(mcp, 'resources.mjs'));
const { renderModel, loadTexture } = await import(path.join(mcp, 'render.mjs'));
const layers = resourceLayers({ addon: path.join(mod, 'src/main/resources') });
const out = path.resolve(process.argv[2]);
fs.mkdirSync(out, { recursive: true });

const allRoles = fs.readdirSync(path.join(mod, 'src/main/resources/assets/frontier/textures/entity'))
  .filter(name => name.endsWith('.png')).map(name => name.slice(0, -4)).sort();
for (const role of process.argv.length > 3 ? process.argv.slice(3) : allRoles) {
  assert(allRoles.includes(role));
  const id = 'frontier:entity/' + role;
  const skin = loadTexture(layers, id);
  assert.equal(skin.w, 64);
  assert.equal(skin.h, 64);
  const elements = [];
  function box(u, v, x, y, z, w, h, d, pad = 0, mirror = false, folded = false, optional = false) {
    // Local Y grows down. Flip both X and Y to face north in the block renderer.
    const from = [8 - x - w - pad, 15 - y - h - pad, 8 + z - pad];
    const to = [8 - x + pad, 15 - y + pad, 8 + z + d + pad];
    function face(a, b, c, e, flip = mirror) {
      for (let j = b; j < b + e; j++)
        for (let i = a; i < a + c; i++) {
          const alpha = skin.a[j * 64 + i];
          assert(
            alpha === 255 || (optional && alpha === 0),
            role + ' missing or partial texel ' + i + ',' + j,
          );
        }
      return { texture: '#skin', uv: [flip ? a + c : a, b, flip ? a : a + c, b + e].map((i) => i / 4) };
    }
    const faces = {
      north: face(u + d, v + d, w, h),
      south: face(u + 2 * d + w, v + d, w, h),
      east: face(mirror ? u + d + w : u, v + d, d, h),
      west: face(mirror ? u : u + d + w, v + d, d, h),
      up: { ...face(u + d, v, w, d), rotation: 180 },
      down: { ...face(u + d + w, v, w, d), rotation: 180 },
    };
    const part = { from, to, faces };
    if (folded) part.rotation = { axis: 'x', origin: [8, 12, 7], angle: (0.75 * 180) / Math.PI };
    elements.push(part);
  }
  box(0, 0, -4, -10, -4, 8, 10, 8);
  box(32, 0, -4, -10, -4, 8, 10, 8, 0.51, false, false, true);
  box(24, 0, -1, -2, -6, 2, 4, 2);
  box(16, 20, -4, 0, -3, 8, 12, 6);
  box(0, 38, -4, 0, -3, 8, 20, 6, 0.5);
  box(0, 22, -4, 12, -2, 4, 12, 4);
  box(0, 22, 0, 12, -2, 4, 12, 4, 0, true);
  box(44, 22, -8, 1, -3, 4, 8, 4, 0, false, true);
  box(44, 22, 4, 1, -3, 4, 8, 4, 0, true, true);
  box(40, 38, -4, 5, -3, 8, 4, 4, 0, false, true);
  // No wide-brim hat. This part is intentionally transparent.
  for (let j = 47; j < 64; j++) for (let i = 30; i < 64; i++) assert.equal(skin.a[j * 64 + i], 0);
  for (const [view, rotation] of Object.entries({
    front: [0, 180, 0],
    angle: [8, 214, 0],
    back: [0, 0, 0],
    side: [0, 90, 0],
  })) {
    const model = { id, textures: { skin: id }, elements, display: { gui: { rotation } } };
    const r = renderModel(layers, [{ model }], { size: 360, aa: 2 });
    assert.equal([...r.warnings].length, 0, [...r.warnings].join(' '));
    assert(r.textures.get(id));
    fs.writeFileSync(path.join(out, role + '-' + view + '.png'), r.png);
  }
  console.log(role, 'UV coverage and four views OK');
}

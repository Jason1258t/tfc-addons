"""Pack a network-free model catalogue. Usage: python3 build.py /path/to/node_modules output.html"""
from pathlib import Path
import base64
import json
import os
import subprocess
import sys
import tempfile

HERE = Path(__file__).resolve().parent
WAVE = HERE.parent
ASSETS = WAVE.parents[2] / 'destroy-extras-mod/src/main/resources/assets/destroy_extras'



def png(p):
    return 'data:image/png;base64,' + base64.b64encode(p.read_bytes()).decode()


def obj(p, t):
    return dict(mesh=p.read_text(), texture=png(t))


def block(name):
    model = json.loads((ASSETS / f'models/block/{name}.json').read_text())
    textures = {}
    for key, path in model['textures'].items():
        if key == 'particle':
            continue
        assert path.startswith('destroy_extras:')
        textures[key] = png(ASSETS / 'textures' / (path.split(':')[1] + '.png'))
    return dict(elements=model['elements'], textures=textures)


def catalog():
    data = {}
    for name in ('reactor', 'uv_reactor', 'membrane_electrolyzer', 'column'):
        data[name] = obj(ASSETS / f'models/block/multiblock/{name}.obj',
                         ASSETS / f'textures/block/multiblock/{name}.png')
    for name in ('heater', 'cooler', 'vacuum', 'compressor'):
        data[name] = obj(ASSETS / f'models/item/reactor_{name}.obj', ASSETS / f'textures/item/reactor_{name}.png')
    for name in ('air_collector', 'fluid_interface_display', 'etching_bath', 'metallurgical_processor', 'refrigerator'):
        data[name] = block(name)

    data['centrifuge'] = obj(ASSETS / 'models/block/centrifuge/item.obj', ASSETS / 'textures/block/centrifuge/wave1.png')
    return data


def book(modules):
    import re
    manual = (WAVE / 'README.md').read_text()
    route = (WAVE.parent / 'reactors.md').read_text().split('## Воспроизведение')[0]
    manual += '\n\n<h1 id="route">Три платы L1</h1>\n\n[Рассчитать возврат](#возврат-l1)\n\n' + route.split('\n', 1)[1]
    manual += '\n\n<h1 id="frontier">Холодильник для Frontier</h1>\n\n' + (WAVE / 'frontier-cold.md').read_text().split('\n', 1)[1]
    manual = manual.replace('(../aluminum.md)', '(#алюминий)')
    manual = manual.replace('(../reactors.md)', '(#route)').replace('(frontier-cold.md)', '(#frontier)')
    manual = re.sub(r'(?<!!)\[([^]]+)\]\((?!#)[^)]+\)', r'\1', manual)
    manual = re.sub(r'^## (.+)$', lambda m: '<h2 id="' + m[1].lower().replace(' ', '-') + '">' + m[1] + '</h2>',
                    manual, flags=re.M)
    manual = re.sub(r'^### (.+)$', lambda m: '<h3 id="' + m[1].lower().replace(' ', '-') + '">' + m[1] + '</h3>',
                    manual, flags=re.M)
    text = subprocess.run(['node', '-e', 'console.log(require(process.argv[1]).marked.parse('
                           'require("fs").readFileSync(0,"utf8")))', str(modules / 'marked')], input=manual,
                          capture_output=True, check=True, text=True).stdout
    return re.sub(r'src="((?:images|centrifuge)/[^"]+)"', lambda m: 'src="' + png(WAVE / m[1]) + '"', text)


def build(modules, out):
    with tempfile.TemporaryDirectory() as work:
        path = Path(work)
        (path / 'models.json').write_text(json.dumps(catalog()))
        (path / 'viewer.js').write_bytes((HERE / 'viewer.js').read_bytes())
        subprocess.run([modules / '.bin/esbuild', 'viewer.js', '--bundle', '--minify', '--outfile=bundle.js'],
                       cwd=work, env=dict(os.environ, NODE_PATH=str(modules)), check=True)
        for name in ('gas.mjs', 'l1.mjs', 'aluminum.mjs'):
            (path / name).write_bytes((HERE / name).read_bytes())
        (path / 'start.mjs').write_text("""
            import {installGasCalculator} from './gas.mjs';
            import {installReturnCalculator} from './l1.mjs';
            import {installAluminumCalculator} from './aluminum.mjs';
            installAluminumCalculator(document.getElementById('aluminum-calc'));
            installGasCalculator(document.getElementById('gas-calc'));
            installReturnCalculator(document.getElementById('return-calc'));
        """)
        subprocess.run([modules / '.bin/esbuild', 'start.mjs', '--bundle', '--minify', '--outfile=gas.js'],
                       cwd=work, check=True)
        license_text = (modules / 'three/LICENSE').read_text()
        script = '/*' + license_text + '*/\n' + (path / 'bundle.js').read_text().replace('</script', '<\\/script')
        html = (HERE / 'page.html').read_text().replace('WAVE_PREVIEW', png(WAVE / 'images/mounted.png'))
        html = html.replace('WAVE_GAS', (HERE / 'gas.html').read_text()).replace('WAVE_CALCULATOR', (path / 'gas.js').read_text())
        html = html.replace('WAVE_RETURN', (HERE / 'l1.html').read_text())
        html = html.replace('WAVE_ALUMINUM', (HERE / 'aluminum.html').read_text())
        out.write_text(html.replace('WAVE_BOOK', book(modules)).replace('WAVE_SCRIPT', script))


if __name__ == '__main__':
    build(Path(sys.argv[1]).resolve(), Path(sys.argv[2]))

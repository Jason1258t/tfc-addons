"""Rebuild one art package, or all packages. No game, registration or preset changes."""
import argparse
from pathlib import Path
import subprocess
import sys

mod = Path(__file__).resolve().parents[1]
src = mod / 'art/pilots'
tasks = {
    'core': 'core/paint.py', 'stall': 'stall/build.py', 'planner': None,
    'frame': 'frame/paint.py', 'roof': 'roof/build.py', 'gui': 'gui/paint.py',
    'documents': 'documents/paint.py', 'fixtures': 'fixtures/build.py',
    'reserves': 'reserves/build.py', 'npc': 'npc/build.py',
}


def run(task):
    if task == 'planner':
        output = mod / 'src/main/resources/assets/frontier/textures/item/market_planner.png'
        subprocess.run(['magick', src / 'planner/market_planner.xpm', '-strip', f'PNG32:{output}'], check=True)
    else:
        subprocess.run([sys.executable, '-B', src / tasks[task]], check=True)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('package', choices=[*tasks, 'all'], nargs='?', default='all')
    choice = parser.parse_args().package
    for package in tasks if choice == 'all' else [choice]:
        run(package)

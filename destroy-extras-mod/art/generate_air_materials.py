"""Материалы решётки, керамики и выходных колец сборщика воздуха."""
from pathlib import Path
import re
from PIL import Image, ImageDraw

root = Path(__file__).resolve().parents[1] / "src/main/resources/assets/destroy_extras"
model = root / "models/block/air_collector.json"
text = model.read_text()
colors = {"metal": (106, 122, 123), "gold": (190, 132, 66), "white": (229, 222, 192),
          "n2": (54, 117, 200), "o2": (37, 168, 161)}
for key, color in colors.items():
    def tone(offset):
        return tuple(max(0, min(255, v + offset)) for v in color)

    im = Image.new("RGB", (16, 16), color)
    d = ImageDraw.Draw(im)
    d.line((0, 15, 0, 0, 15, 0), fill=tone(26))
    d.line((1, 15, 15, 15, 15, 1), fill=tone(-31))
    for x, y, w, shade in [(2, 1, 5, 15), (5, 4, 2, -7), (7, 3, 5, -6), (11, 9, 2, 8),
                           (4, 10, 4, 6), (1, 11, 1, 9), (5, 14, 8, -15)]:
        d.line((x, y, x + w, y), fill=tone(shade))
    path = f'block/machines/air_{key}'
    im.save(root / f'textures/{path}.png')
    text, count = re.subn(f'"{key}": "[^"]+"', f'"{key}": "destroy_extras:{path}"', text)
    assert count == 1
model.write_text(text)

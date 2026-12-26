"""Repaint only the four Easy NPC roles referenced by Frontier's bundled presets."""
from pathlib import Path
from base import base
import merchants
import guests

root = Path(__file__).resolve().parents[3] / 'src/main/resources'
textures = root / 'assets/frontier/textures/entity'
for role, module in [('trader_supplier', merchants), ('trader_broker', merchants),
                     ('guest_traveler', guests), ('guest_job_seeker', guests)]:
    image = base(role)
    module.dress(image, role)
    assert image.mode == 'RGBA' and image.size == (64, 64)
    assert {v for _, v in image.getchannel('A').getcolors()} == {0, 255}
    image.save(textures / (role + '.png'))

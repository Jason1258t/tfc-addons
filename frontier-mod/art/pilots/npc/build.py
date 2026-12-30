"""Repaint selected 64x64 atlases. Only four have a preset. Never create a preset here."""
import argparse
from pathlib import Path
from base import base
import merchants
import guests
import labor
import trades
import travelers

root = Path(__file__).resolve().parents[3] / 'src/main/resources'
textures = root / 'assets/frontier/textures/entity'
active = {'trader_supplier': merchants, 'trader_broker': merchants, 'guest_traveler': guests,
          'guest_job_seeker': guests}
studies = {
    labor: ['worker_cheesemaker', 'worker_farmer', 'worker_builder', 'worker_courier', 'worker_cook'],
    trades: ['worker_animal_keeper', 'worker_artisan', 'worker_distiller', 'worker_stockkeeper'],
    travelers: ['guest_wanderer', 'guest_pilgrim', 'trader_supplier_caravan', 'trader_broker_caravan',
                'trader_contractor', 'trader_schematic'],
}
reserve = {role: module for module, roles in studies.items() for role in roles}


def paint(role):
    if role in active:
        image = base(role)
        active[role].dress(image, role)
    else:
        image = reserve[role].make(role)
    assert image.mode == 'RGBA' and image.size == (64, 64)
    assert {v for _, v in image.getchannel('A').getcolors()} == {0, 255}
    return image


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('roles', nargs='*', help='Role files without .png, default all')
    selected = parser.parse_args().roles or [*active, *reserve]
    results = {role: paint(role) for role in selected}
    assert len({im.tobytes() for im in results.values()}) == len(results)
    for role, im in results.items():
        im.save(textures / (role + '.png'))

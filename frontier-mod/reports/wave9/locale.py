"""Check both static keys and families selected by ordinal in the book."""
from pathlib import Path
import json
import re
root = Path(__file__).resolve().parents[2] / "src/main"
screen = (root / "java/frontier/client/LandBookScreen.java").read_text()
screen += (root / "java/frontier/client/KitchenScreen.java").read_text()
screen += (root / "java/frontier/client/KitchenOrderScreen.java").read_text()
screen += (root / "java/frontier/client/KitchenTargetScreen.java").read_text()
screen += (root / "java/frontier/client/WarehouseScreen.java").read_text()
screen += (root / "java/frontier/client/WarehouseSupplyScreen.java").read_text()
screen += (root / "java/frontier/client/DeviceScreen.java").read_text()
screen += (root / "java/frontier/client/DeliveryScreen.java").read_text()
screen += (root / "java/frontier/client/KeeperScreen.java").read_text()
screen += (root / "java/frontier/client/DairyScreen.java").read_text()
screen += (root / "java/frontier/client/PenScreen.java").read_text()
screen += (root / "java/frontier/client/FieldForecastScreen.java").read_text()
screen += (root / "java/frontier/client/FieldCareScreen.java").read_text()
screen += (root / "java/frontier/client/FieldPlantingScreen.java").read_text()
screen += (root / "java/frontier/client/FieldLayoutMap.java").read_text()
screen += (root / "java/frontier/client/IrrigationScreen.java").read_text()
advance = root / "java/frontier/client/AdvanceScreen.java"
if advance.exists():
    screen += advance.read_text()
screen += (root / "java/frontier/client/FarmTaxScreen.java").read_text()
screen += (root / "java/frontier/client/CheeseScreen.java").read_text()
screen += (root / "java/frontier/client/CellarScreen.java").read_text()
screen += (root / "java/frontier/client/MilkRunScreen.java").read_text()
screen += (root / "java/frontier/client/PortionScreen.java").read_text()
names = set(re.findall(r'(?:tr\(|act\(\d+,)"(\w+)"', screen))
for crop in ("cabbage","carrot","barley","tomato","pumpkin"):
    assert "field_"+crop in names, f"Forecast button missing for {crop}"
names.update(["dairy_open","clear_hint","open", "confirm","layout_reverse","layout_farmer","layout_rotate","layout_check"])
for stem, count in (("cell", 17), ("use", 9), ("tab", 4)):
    names.discard(stem)
    names.update(stem + str(i) for i in range(count))
def catalog(locale):
    data = json.loads((root / f"resources/assets/frontier/lang/{locale}.json").read_text())
    return {k.removeprefix("frontier.land."): v for k,v in data.items() if k.startswith("frontier.land.")}
ru, en = catalog("ru_ru"), catalog("en_us")
assert ru.keys() == en.keys() and names <= ru.keys(), (names-ru.keys(), ru.keys() ^ en.keys())
assert all(text.strip() and text.count("%s")==en[key].count("%s") for key,text in ru.items())
print(f"PASS land book RU/EN {len(ru)} keys, including {len(names)} screen keys")

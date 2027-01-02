"""Offline review of the exported FTB conditions and the first M13 ingot."""
import argparse
import csv
import json
from collections import Counter
from math import ceil
from pathlib import Path

HERE = Path(__file__).resolve().parent
DATA = HERE.parent
RECIPES = DATA.parents[1] / "destroy-extras-mod/src/main/resources/data/destroy_extras/recipe"


def require(condition, message):
    if not condition:
        raise ValueError(message)


def book(folder):
    quests = []
    for offset in (0, 16, 32):
        page = (folder / f"combined-{offset}.txt").read_text(encoding="utf-8")
        payload = json.loads(page.partition("\n")[2])
        require(payload["filename"] == "chemistry" and len(quests) == offset, "Чужая страница")
        quests.extend(payload["quests"])
    return quests


def condition(task):
    if task.get("type") == "checkmark":
        return "☐ " + task["title"]
    item = " или ".join(task["items"]) if "items" in task else task["item"]
    return item if "count" not in task else f"{item} ×{task['count']}"


def review(quests):
    positions = {q["id"]: i for i, q in enumerate(quests, 1)}
    require(len(positions) == len(quests) == 36, "Изменился состав главы")
    tasks = set()
    rows = []
    kinds = Counter()
    ancestors = {}
    external = set()
    for number, quest in enumerate(quests, 1):
        parent_numbers = []
        path = {number}
        for dep in quest["deps"]:
            if dep not in positions:
                external.add(dep)
                parent_numbers.append(dep)
                continue
            parent = positions[dep]
            require(parent < number, f"Проверьте порядок или цикл у {number} → {parent}")
            parent_numbers.append(str(parent))
            path.update(ancestors[parent])
        ancestors[number] = path
        require(quest["tasks"], f"Пустой квест {number}")
        for task in quest["tasks"]:
            require(task["id"] not in tasks and task["id"] not in positions, task["id"])
            tasks.add(task["id"])
            kinds["ручное" if task.get("type") == "checkmark" else "предмет"] += 1
            rows.append((number, quest["id"], quest["title"], ", ".join(parent_numbers),
                         "да" if quest.get("optional") else "нет", task["id"], condition(task)))
    require(external == {"3216401F1B6C669A"}, f"Внешние зависимости: {external}")
    require(kinds == {"ручное": 12, "предмет": 33}, str(kinds))
    require(35 not in ancestors[36] and 36 not in ancestors[35], "Изменилась развилка M13")
    print(f"{len(positions)} квестов, {len(tasks)} условий, {dict(kinds)}")
    for destination in (21, 35, 36):
        print(f"До №{destination} включительно:", *sorted(ancestors[destination]))
    return rows


def sources(quests, index):
    """Cross-reference item goals with the pack extract, including runtime chemistry."""
    outputs = {item for row in index.values() for item in row["outputs"].split(",")}
    tags = {}
    with (DATA / "tables/tags.tsv").open(encoding="utf-8") as file:
        for row in csv.DictReader(file, delimiter="\t", quoting=csv.QUOTE_NONE):
            if row["kind"] == "item" and row["members"]:
                tags[row["tag"]] = row["members"].split(",")
    reactions = set()
    with (DATA / "dynamic.tsv").open(encoding="utf-8") as file:
        for row in csv.DictReader(file, delimiter="\t", quoting=csv.QUOTE_NONE):
            if row["kind"] == "named":
                reactions.update(row["outputs"].split(","))
    hits = Counter()
    for quest in quests:
        for task in quest["tasks"]:
            if task.get("type") == "checkmark":
                continue
            variants = task["items"] if "items" in task else [task["item"]]
            for item in variants:
                if item.startswith("#"):
                    require(set(tags[item]) & outputs, f"Нет источника для тега {item}")
                    hits["тег"] += 1
                elif item in outputs:
                    hits["индекс"] += 1
                else:
                    require(item in reactions, f"Нет источника в выборке: {item}")
                    hits["реакция"] += 1
    require(hits.total() == 37, "Число альтернатив с учётом фильтров")
    print("Варианты предметных условий:", dict(hits))


def indexed_recipes():
    with (DATA / "tables/recipes.tsv").open(encoding="utf-8") as file:
        return {row["recipe"]: row for row in csv.DictReader(file, delimiter="\t", quoting=csv.QUOTE_NONE)
                if row["state"] not in ("removed", "disabled")}


def board(index):
    def data(name):
        return json.loads(index[name]["data"])

    mask = data("ee_extras:l1_mask")["result"]
    require(mask["components"]["ee_extras:pcb_topology"]["template"] == "hand_drawn",
            "Ручной шаблон M6")
    blank = data("ee_extras:l1_board_blank")
    board_recipe = json.loads((RECIPES / "etching/l1_board.json").read_text())
    inputs = board_recipe["ingredients"]
    require([blank["results"][0]["id"], mask["id"]] == [i["item"] for i in inputs[:2]],
            "Заготовка или маска не соответствует ванне")
    require(board_recipe["results"][0]["id"] in index["ee_extras:cc/control_board_l1"]["inputs"].split(","),
            "Нет выхода в пайку")
    resin = data("immersiveengineering:refinery/resin")
    precursor = data("immersiveengineering:refinery/acetaldehyde")
    panel = data("immersiveengineering:crafting/fiberboard")
    need = panel["key"]["b"]["amount"]
    runs = ceil(need / resin["result"]["amount"])
    batches = ceil(runs * resin["input0"]["amount"] / precursor["result"]["amount"])
    ethanol = batches * precursor["input0"]["amount"]
    require((runs, batches, ethanol, panel["result"]["count"]) == (125, 188, 1504, 8), "Старт IE")
    dose = json.loads((RECIPES / "metallurgy/regenerate_etchant_l1.json").read_text())["ingredients"]
    require(inputs[2]["amount"] == dose[0]["amount"] == 250, "Объём травления и возврата")
    require(2 * board_recipe["copper_moles"] == 2 * dose[1]["amount"]
            == dose[0]["amount"] * dose[0]["concentration"], "Fe(II) и хлор L1")
    print(f"L1: {ethanol} мБ этанола, {runs} партий смолы, хлор на три возврата {3 * dose[1]['amount']} мБ")


def ingot(index):
    def recipe(name):
        return json.loads((RECIPES / "metallurgy" / (name + ".json")).read_text())

    salt = json.loads((RECIPES / "electrolysis/salt_water.json").read_text())
    digest = recipe("bayer_digest")
    plain = recipe("bayer_precipitation")
    seeded = recipe("bayer_precipitation_seeded")
    wash = recipe("red_mud_washing")
    calcine = recipe("calcination")
    hall = recipe("hall_heroult")
    require(digest["results"][1]["components"] == plain["ingredients"][0]["components"]
            == seeded["ingredients"][0]["components"], "Разрыв по компонентам алюмината")
    require(all(r["ingredients"][0]["strict"] for r in (plain, seeded)), "Ослаблен вход осаждения")
    require(seeded["catalyst"] == calcine["ingredients"][0]["item"]
            == plain["results"][0]["id"] == seeded["results"][0]["id"], "Затравка")
    require(calcine["results"][0]["id"] == hall["ingredients"][0]["item"], "Глинозём")
    require(hall["results"][0]["id"] == "tfc_ie_addon:metal/aluminum", "Металл формы")
    require(digest["results"][0]["id"] == wash["ingredients"][0]["item"], "Красный шлам")
    recovered = wash["results"][1]["components"]
    require(all(r["results"][1]["components"] == recovered for r in (plain, seeded)),
            "Состав двух возвратов различается")
    require(recovered != digest["results"][1]["components"], "Подмена алюмината возвратом")
    for stage in (plain, seeded):
        require(digest["results"][1]["amount"] == stage["ingredients"][0]["amount"], "Объём")
    dose = digest["ingredients"][1]["amount"]
    fresh = salt["results"][2]["amount"]
    mold = json.loads(index["tfc_ie_addon:casting/aluminum_ingot"]["data"])
    require(mold["fluid"]["fluid"] == hall["results"][0]["id"]
            and mold["result"]["id"] == "immersiveengineering:ingot_aluminum", "Форма → IE")
    batches = ceil(mold["fluid"]["amount"] / hall["results"][0]["amount"])
    require(batches == 20, "Изменилось число партий")
    ticks = recovered_mb = reused = 0
    for batch in range(1, batches + 1):
        if recovered_mb >= dose:
            recovered_mb -= dose
            reused += dose
        else:
            require(fresh >= dose, f"Не хватает щёлочи на партию {batch}")
            fresh -= dose
        stage = plain if batch == 1 else seeded
        recovered_mb += stage["results"][1]["amount"] + wash["results"][1]["amount"]
        ticks += sum(r["processing_time"] for r in (digest, stage, wash, calcine, hall))
    require((fresh, recovered_mb, reused, ticks) == (0, 475, 4500, 28200), "Изменился баланс M13")
    require(batches * hall["results"][0]["amount"] == mold["fluid"]["amount"], "Остаток металла")
    print(f"M13: возврат {recovered_mb} мБ, повторно {reused} мБ, процессор {ticks} тиков")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("book", type=Path, help="Каталог с combined-{0,16,32}.txt")
    args = parser.parse_args()
    quests = book(args.book)
    rows = review(quests)
    with (HERE / "conditions.tsv").open(encoding="utf-8") as file:
        expected = list(csv.reader(file, delimiter="\t"))[1:]
    require(len(rows) == len(expected), "Число строк в матрице")
    for row, original in zip(rows, expected):
        require(list(map(str, row)) == original, f"Изменились условия или связи: {row}")
    index = indexed_recipes()
    sources(quests, index)
    board(index)
    ingot(index)


if __name__ == "__main__":
    main()

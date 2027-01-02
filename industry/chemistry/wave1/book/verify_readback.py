"""Compare three quest_chapter spec pages before and after the text-only update."""
from argparse import ArgumentParser
import json
from pathlib import Path


def read(folder):
    quests = []
    for offset in (0, 16, 32):
        page = (folder / f"combined-{offset}.txt").read_text(encoding="utf-8")
        data = json.loads(page[page.index("{"):])
        if data["filename"] != "chemistry" or len(quests) != offset:
            raise ValueError(f"Unexpected chapter or offset in {folder}")
        quests.extend(data["quests"])
    ids = {q["id"] for q in quests}
    tasks = [task["id"] for q in quests for task in q["tasks"]]
    if len(quests) != 36 or len(ids) != 36 or len(tasks) != 45 or len(set(tasks)) != 45:
        raise ValueError(f"Missing or duplicate IDs in {folder}")
    return quests


def verify(before, after):
    by_id = {q["id"]: q for q in before}
    hints = json.loads(Path(__file__).with_name("hints.json").read_text(encoding="utf-8"))
    for entry in hints["quests"]:
        q = by_id[entry["id"]]
        q["desc"] = entry["desc"]
        if "title" in entry:
            q["title"] = entry["title"]
            task, = q["tasks"]
            label, = entry["tasks"]
            if task["type"] != "checkmark" or task["id"] != label["id"]:
                raise ValueError("Checkmark mismatch")
            task["title"] = label["title"]
    for expected, actual in zip(before, after, strict=True):
        if expected != actual:
            raise ValueError(f"Unexpected change in {expected['id']}")


if __name__ == "__main__":
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("before", type=Path)
    parser.add_argument("after", type=Path)
    args = parser.parse_args()
    verify(read(args.before), read(args.after))
    print("36 quests, 45 tasks, only reviewed wording changes")

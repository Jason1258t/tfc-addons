"""Reproduce the reviewed chemistry book overlay in a new directory only."""
from argparse import ArgumentParser
from hashlib import sha256
import json
from pathlib import Path
import re
import subprocess
from tempfile import TemporaryDirectory

HERE = Path(__file__).resolve().parent
BOOK = Path("config/ftbquests/quests")
LANG = BOOK / "lang/ru_ru.snbt"
CHAPTER = BOOK / "chapters/chemistry.snbt"
BASE = {
    CHAPTER: "0c3ebddd9fdf8529fc19ab22b9037e2e335ef48dd8e82157615b670d91b1027f",
    LANG: "7a7303ea9bfce341213c02d55a5632b1099288b7345cd393d56c5ff7a5a73e6f",
}
REVIEWED = {
    CHAPTER: "a38361a93bf5ccb70e8a6d0dec862a061af899938590caff93b026357f5d30cf",
    LANG: "8736331cb7daf4466c6a07c214577b4746731e35bffbf60df1c5a2b083055bbe",
}


def checked_files(root, expected):
    result = {}
    for path, digest in expected.items():
        data = (root / path).read_bytes()
        if sha256(data).hexdigest() != digest:
            raise ValueError(f"{path} differs from the reviewed version in {root}")
        result[path] = data
    return result


def write_files(root, files):
    for path, data in files.items():
        (root / path).parent.mkdir(parents=True, exist_ok=True)
        with (root / path).open("xb") as stream:
            stream.write(data)


def descriptions(text):
    spec = json.loads((HERE / "hints.json").read_text(encoding="utf-8"))
    seen = set()
    for entry in spec["quests"]:
        key = entry["id"]
        if not re.fullmatch("[0-9A-F]{16}", key) or key in seen or set(entry) - {"id", "desc", "title", "tasks"}:
            raise ValueError(key)
        seen.add(key)
        if "title" in entry:
            # Only the HCl checkmark changes its wording. Keep the task itself in the original chapter.
            task, = entry["tasks"]
            if key != "3F2B5EDE36EC1393" or task["id"] != "00AB2888DB83E5DF" or task["type"] != "checkmark":
                raise ValueError("Unexpected checkmark")
            for label, title in [(f"quest.{key}.title", entry["title"]), (f"task.{task['id']}.title", task["title"])]:
                prefix = f"\t{label}: "
                text, count = re.subn("^" + re.escape(prefix) + r'"[^\n]*"$',
                                      lambda _: prefix + json.dumps(title, ensure_ascii=False), text, flags=re.MULTILINE)
                if count != 1:
                    raise ValueError(label)
        elif "tasks" in entry:
            raise ValueError("Unexpected tasks")
        line = f"\tquest.{key}.quest_desc: "
        values = [json.dumps(s, ensure_ascii=False) for s in entry["desc"]]
        replacement = line + "[\n" + "".join("\t\t" + s + "\n" for s in values) + "\t]"
        text, count = re.subn("^" + re.escape(line) + r"\[.*?\]$", lambda _: replacement,
                              text, flags=re.MULTILINE | re.DOTALL)
        if count != 1:
            raise ValueError(f"{key} found {count} times")
    return text


def assemble(pack, output):
    original = checked_files(pack, BASE)
    with TemporaryDirectory() as temp:
        staging = Path(temp)
        write_files(staging, original)
        # The zero-context patch uses the original line numbers. It has to go first.
        for patch, flags in [(HERE.parents[1] / "quests-6dff.patch", ["--unidiff-zero"]),
                             (HERE / "steel-6dff.patch", [])]:
            subprocess.run(["git", "apply", *flags, str(patch)], cwd=staging, check=True)
        lang = staging / LANG
        lang.write_bytes(descriptions(lang.read_bytes().decode()).encode())
        verified = checked_files(staging, REVIEWED)
    output.mkdir(parents=True, exist_ok=False)
    write_files(output, verified)
    checked_files(output, REVIEWED)


if __name__ == "__main__":
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("pack", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    assemble(args.pack, args.output)
    print("Both files match the pinned 36-quest overlay.")

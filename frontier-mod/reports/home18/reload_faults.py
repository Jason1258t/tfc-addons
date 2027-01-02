"""Owner-side check for the six isolated changes specified in WORKER-01.md."""
import json
from pathlib import Path
import sys


def unique(pairs):
    if len(dict(pairs)) != len(pairs):
        raise ValueError("Repeated key")
    return dict(pairs)


def verify(raw):
    if not raw.endswith(b"\n") or b"\r" in raw:
        raise ValueError("Expected LF")
    changes = json.loads(raw.decode("utf8"), object_pairs_hook=unique)
    expected = [
        ("move", "damage", 106 - 2, 106),
        ("move", "glass", 5 - 4, 0),
        ("reload", "done", 106, 105),
        ("reload", "paid", 64, 128),
        ("reload", "bed", "new", "old"),
        ("reload", "resident", "A", "B"),
    ]
    if not isinstance(changes, list) or len(changes) != len(expected):
        raise ValueError("Expected six changes")
    for n, (row, values) in enumerate(zip(changes, expected), 1):
        wanted = dict(zip(("stage", "field", "before", "after"), values))
        if row != wanted or any(type(row[k]) is not type(v) for k, v in wanted.items()):
            raise ValueError(f"Incorrect change {n}")


if __name__ == "__main__":
    verify(Path(sys.argv[1]).read_bytes())
    print("PASS six isolated restart controls")

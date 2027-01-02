"""Read the published layers independently. No Minecraft process or world access."""

import argparse
import json
from collections import Counter, deque
from itertools import product

from design import CORE, ROOT, SIZES, STAGES, P, rotate, state, write


def require(ok, reason, *context):
    if not ok:
        raise ValueError(f"{reason}: {context}")


def read(name):
    return json.loads((ROOT / (name + ".json")).read_text(encoding="utf8"))


def decode(data, i):
    w, h, d = SIZES[i]
    layers = data["layers"]
    require(data["stage"] == STAGES[i] and data["sizeXYZ"] == [w, h, d], "size")
    require(
        len(layers) == h
        and all(len(layer) == d and all(len(row) == w for row in layer) for layer in layers),
        "bad layer",
    )
    grid = {}
    for y, z, x in product(range(h), range(d), range(w)):
        k = layers[y][z][x]
        p = x, y, z
        require(k in P or k in ".+?~_", "symbol", p, k)
        require((k == "_") == (x < 15 and z >= 15), "boundary", p)
        reserved = i == 1 and 7 <= x <= 12 and z <= 6 and y > 0
        require((k == "~") == reserved, "office reserve", p)
        if y == 0 and k != "_":
            require(k in "cgo", "foundation", p)
        grid[p] = k
    return grid


def world(grid, turn):
    result = {}
    for p, k in grid.items():
        if k in P:
            q = rotate(p, turn)
            require(q not in result, "collision", q)
            result[q] = state(P[k], turn)
    return result


def compare(old, new):
    removed = sorted(old.keys() - new.keys())
    changed = sorted(p for p in old.keys() & new.keys() if old[p] != new[p])
    require(not removed, "removed", removed[:3])
    require(not changed, "replaced", changed[:3])
    return len(new) - len(old)


def access(grid, turn):
    # Half-block integer units for feet. Treat optional and future furniture as solid.
    # Only ladders and manually opened oak doors can share a body cell.
    occupied, supports, ladder = set(), set(), set()
    for p, k in grid.items():
        x, y, z = rotate(p, turn)
        if k in "._~DdL":
            if k == "L":
                ladder.add((x, 2 * y, z))
            continue
        top = 2 * y + (1 if k == "u" else 2)
        for t in range(2 * y, top):
            occupied.add((x, t, z))
        if k in "ocgu":
            supports.add((x, top, z))
    nodes = {
        (x, y, z)
        for x, y, z in supports | ladder
        if all((x, y + j, z) not in occupied for j in range(4))
    }
    return nodes, ladder


def flood(graph, start, turn, blocked=()):
    nodes, ladder = graph

    def feet(p):
        x, y, z = rotate(p, turn)
        return x, 2 * y, z

    blocked = set(map(feet, blocked))
    src = feet(start)
    require(src in nodes and src not in blocked, "start", start)
    queue, seen = deque([src]), {src}
    while queue:
        p = x, y, z = queue.popleft()
        for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1), (0, 0)):
            for dy in (-1, 0, 1) if dx or dz else (-2, 2):
                q = x + dx, y + dy, z + dz
                if not (dx or dz) and not (p in ladder and q in ladder):
                    continue
                if q in nodes and q not in seen and q not in blocked:
                    seen.add(q)
                    queue.append(q)
    return lambda p: feet(p) in seen


def check(grid, data, i, turn):
    h = SIZES[i][1]
    built = world(grid, turn)
    # Check absolute world rays and sides after rotation, independently of local labels.
    facing = ("south", "west", "north", "east")[turn]
    require(
        built[rotate(CORE, turn)] == f"frontier:factoria_core[facing={facing},formed=false]",
        "core rotation",
    )
    require(list(grid.values()).count("K") == 1, "core count")
    require([grid[x, 3, 0] for x in range(5)] == list("twtwt"), "awning")
    require(all(grid[x, 2, 1] == "." for x in (1, 2, 3)), "window")
    expected_doors = {"staff": [5, 1, 1], "yard": [5, 1, 5]}
    if i == 2:
        expected_doors.update(office=[8, 1, 1], office_back=[8, 1, 6])
    require(data["doors"] == expected_doors, "entries")
    for x, y, z in data["doors"].values():
        require(grid[x, y, z] == "D" and grid[x, y + 1, z] == "d", "door", x, z)
        require(all(grid[x, b, z + a] == "." for b in (1, 2) for a in (-1, 1)), "threshold", x, z)
    for (x, y, z), k in grid.items():
        if k in "CNW":
            require(grid[x, y + 1, z] == ".", "lid", x, y, z)
            require(
                all(
                    grid.get((x + a, y, z + b), "_") not in "CNW"
                    for a, b in [(0, 1), (0, -1), (1, 0), (-1, 0)]
                ),
                "chest pair",
            )
    roofs = set()
    expected = {"shop": ([0, 0], [7, 7])}
    if i:
        expected["gallery"] = ([0, 9], [15, 6])
    if i == 2:
        expected.update(office=([7, 0], [6, 7]), terminal=([17, 2], [8, 7]))
    require({r["name"]: (r["origin"], r["size"]) for r in data["roofs"]} == expected, "spans")
    for roof in data["roofs"]:
        x0, z0 = roof["origin"]
        for a, b in product(*map(range, roof["size"])):
            x, z = x0 + a, z0 + b
            y, k = roof["profile"][a if roof["axis"] == "x" else b]
            require((x, z) not in roofs, "roof overlap", x, z)
            require(grid[x, y, z] == k and k in "o><^VAHr", "roof gap", x, y, z)
            roofs.add((x, z))
    required = {"customer", "cash", "clerk", "stock"}
    if i:
        required |= {
            "intake",
            "shipping",
            "orders",
            "transfer",
            "shipping_back",
            "intake_back",
            "orders_back",
        } | {f"bin{x}" for x in range(1, 13, 2)}
        end = 12 + 2 * i
        require(data["drive"] == {"x": [13, end], "z": [0, 8], "clearFromY": 1}, "drive width")
        for x, z in product(range(13, end + 1), range(13)):
            for y in range(1, h if z <= 8 else 4):
                require(grid[x, y, z] == ".", "drive", x, y, z)
        for x, z in product(range(11, 14), [12]):
            require(grid[x, 1, z] == grid[x, 2, z] == ".", "warehouse link", x, z)
        require(grid[11, 1, 13] == "C", "warehouse port")
    if i == 2:
        required |= {"files", "desk", "archive3", "archive4", "dock1", "dock5", "dock7"}
        for x, z, y in product(range(18, 21), range(15), range(1, 5)):
            require(grid[x, y, z] == ".", "terminal gate", x, y, z)
        for y in range(1, 6):
            require(grid[11, y, 5] == "L" and grid[11, y, 6] in "gbx", "ladder", y)
        for z in range(9):
            require(
                grid[21, 1, z] == ("g" if z in (2, 8) else "u")
                and grid[22, 1, z] == grid[23, 1, z] == "o",
                "platform",
                z,
            )
    require(
        {tuple(f["xyz"]) for f in data["fixtures"]} == {p for p, k in grid.items() if k == "?"},
        "future fixtures",
    )
    work = data["work"]
    require(work.keys() == required, "stations", required ^ work.keys())
    require(len({tuple(w["feet"]) for w in work.values()}) == len(required), "shared station")
    require(work["customer"]["feet"] == [2, 1, 0] and work["clerk"]["feet"] == [2, 1, 2], "window sides")
    graph = access(grid, turn)
    customer = flood(graph, (0, 1, 0), turn, data["doors"].values())
    require(customer(work["customer"]["feet"]) and not customer(work["clerk"]["feet"]), "buyer access")
    clerk = flood(graph, (5, 1, 0), turn, [(5, 1, 5)])
    require(all(clerk(work[name]["feet"]) for name in ("clerk", "cash", "stock")), "staff access")
    staff = flood(graph, (2, 1, 2), turn, [(5, 1, 1)])
    require(staff((5, 1, 6)), "rear exit")
    if i:
        cargo = flood(graph, (13, 1, 0), turn, data["doors"].values())
        require(
            all(
                cargo(work[n]["feet"])
                for n in required
                if n.startswith(("intake", "shipping", "bin", "transfer", "dock"))
            ),
            "freight",
        )
    for name, p in work.items():
        a, b = tuple(p["feet"]), tuple(p["target"])
        require(a[1] == b[1] and abs(a[0] - b[0]) + abs(a[2] - b[2]) == 1, "contact", name)
        require(grid[b] == p["key"], "fixture", name)
        if name != "customer":
            require(staff(a), "unreachable", name, a)
        ax, _, az = rotate(a, turn)
        bx, by, bz = rotate(b, turn)
        face = {(0, 1): "south", (0, -1): "north", (1, 0): "east", (-1, 0): "west"}[ax - bx, az - bz]
        compass = ["north", "east", "south", "west"]
        require(face == compass[(compass.index(p["side"]) + turn) % 4], "contact side", name)
        if name in ("customer", "cash", "stock", "intake", "shipping") or name.startswith(
            ("archive", "bin", "dock")
        ):
            require("facing=" + face in built[bx, by, bz], "side", name)
    return built


def rejects(reason, fn, *args):
    try:
        fn(*args)
    except ValueError as exc:
        if str(exc).startswith(reason + ":"):
            return
        raise
    raise AssertionError("false acceptance: " + reason)


def site(grid, turn, anchor, surface, occupied, limits):
    # Synthetic preflight for an empty plot. Surface is the top solid support below y=0.
    for p, k in grid.items():
        if k == "_":
            continue
        pos = tuple(a + b for a, b in zip(anchor, rotate(p, turn)))
        require(all(lo <= n <= hi for n, (lo, hi) in zip(pos, limits)), "outside world", pos)
        require(pos not in occupied, "occupied", pos)
        x, y, z = pos
        if p[1] == 0:
            require(surface(x, z) == y - 1, "uneven ground", pos)


def negative(grids, data, turn):
    a, b, c = grids
    limits = [(-100, 100), (-64, 319), (-100, 100)]

    def flat(x, z):
        return 63

    site(c, turn, (0, 64, 0), flat, set(), limits)
    rejects(
        "uneven ground", site, c, turn, (0, 64, 0), lambda x, z: 62 if x == z == 0 else 63, set(), limits
    )
    rejects("occupied", site, c, turn, (0, 64, 0), flat, {(0, 65, 0)}, limits)
    rejects("outside world", site, c, turn, (0, 310, 0), lambda x, z: 309, set(), limits)
    rejects("lid", check, a | {(1, 2, 4): "o"}, data[0], 0, turn)
    rejects("drive", check, b | {(14, 2, 7): "o"}, data[1], 1, turn)
    rejects("drive", check, c | {(16, 3, 0): "o"}, data[2], 2, turn)
    rejects("roof gap", check, a | {(3, 5, 4): "."}, data[0], 0, turn)
    rejects("warehouse link", check, b | {(12, 2, 12): "o"}, data[1], 1, turn)
    rejects("buyer access", check, a | {(2, 2, 0): "o"}, data[0], 0, turn)
    rejects("staff access", check, a | {(2, 2, 2): "o"}, data[0], 0, turn)
    rejects("terminal gate", check, c | {(19, 4, 8): "o"}, data[2], 2, turn)
    rejects("replaced", compare, world(a, turn), world(b | {(0, 0, 0): "o"}, turn))
    rejects("replaced", compare, world(b, turn), world(c | {(8, 0, 3): "o"}, turn))
    rejects("replaced", compare, world(a, turn), world(b | {(0, 1, 1): "x"}, turn))
    rejects("removed", compare, world(a, turn), world(b | {(5, 1, 1): "."}, turn))


def run():
    meta = read("palette")
    require(
        meta["blocks"] == P
        and meta["anchorXYZ"] == [0, 0, 0]
        and meta["coreXYZ"] == list(CORE)
        and meta["front"] == "south"
        and meta["worldAxes"] == ["+X", "+Y", "-Z"],
        "palette",
    )
    data = [read(n) for n in STAGES]
    grids = [decode(s, i) for i, s in enumerate(data)]
    require(
        data[1]["reserveXYZ"]
        == {"office": [[7, 1, 0], [12, 10, 6]], "drive": [[13, 1, 0], [16, 10, 8]]},
        "reserve bounds",
    )
    for start, end in data[1]["reserveXYZ"].values():
        for p in product(*(range(a, b + 1) for a, b in zip(start, end))):
            require(grids[1].get(p, ".") in ".~", "obstructed reserve", p)
    counts = []
    for turn in range(4):
        old = {}
        for i, grid in enumerate(grids):
            current = check(grid, data[i], i, turn)
            added = compare(old, current)
            if i:
                for p, k in grids[i - 1].items():
                    if k in "+?":
                        require(grid[p] == k, "decoration lost", p)
            print(f"{turn * 90:3}° {STAGES[i]:3} {len(current):4} blocks  +{added:4}  -0  changed=0")
            old = current
            if not turn:
                counts.append(Counter(P[k]["id"] for k in grid.values() if k in P and k != "d"))
        negative(grids, data, turn)
    totals = counts + [counts[1] - counts[0], counts[2] - counts[1]]
    bills = {k: [v[k] for v in totals] for k in sorted(counts[-1])}
    print("PASS 12 assemblies, 8 transitions, 60 negative tests")
    print("I II III +II +III")
    for k, v in bills.items():
        print(*v, k)
    return {
        "columns": ["I", "II", "III", "I→II", "II→III"],
        "items": bills,
        "totals": [sum(c.values()) for c in totals],
    }


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--bill", action="store_true", help="write bill.json")
    opts = parser.parse_args()
    bill = run()
    if opts.bill:
        write("bill.json", bill)
    else:
        require(read("bill") == bill, "stale bill")

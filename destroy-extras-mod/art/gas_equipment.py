"""Static equipment for gas_models.py. Dimensions use sixteenths of a block."""
from art_common import kit


def paint(key, *colors):
    return kit.painted(key, [kit.hexc(c) for c in colors])


STEEL = paint("steel", "292f33", "515960", "676d70")
DARK = paint("iron", "181c21", "32363b", "434b53")
BLACK = kit.solid("black", kit.hexc("17191e"))
BRASS = paint("brass", "744823", "bf843d", "dca259")
COPPER = paint("copper", "6c3125", "b85f40", "d7825a")
WHITE = paint("white", "606769", "c1caca", "d2dcd8")
BLUE = paint("blue", "1c294b", "304e85", "4267a4")
TEAL = kit.hexc("69c7b2")
METALS = {"steel": STEEL, "stainless_steel": WHITE, "blue_steel": BLUE}


def panel(key, base, rectangles):
    """Paint markings into a face, without floating planes on block boundaries."""
    def draw(w, h, rng):
        rows = base.paint(w, h, rng)
        for x, y, width, height, color in rectangles:
            for row in rows[y:y+height]:
                row[x:x+width] = [color] * width
        return rows
    return kit.Mat(key, draw)


def frame(m, x, y, z, width, height, depth, rim, material):
    for left in (x, x + width - rim):
        m.box((left, y, z), (left + rim, y + height, z + depth), material)
    for bottom in (y, y + height - rim):
        m.box((x + rim, bottom, z), (x + width - rim, bottom + rim, z + depth), material)


def controller(tier):
    def gauge(w, h, rng):
        palette = dict(d=kit.hexc("181c21"), i=kit.hexc("e9dcb6"), r=kit.hexc("c64b31"))
        return [[palette[c] for c in row] for row in (
            "ddddddddd", "diidiiird", "didiiidid", "diiiiriid", "diiiriiid", "ddiiiiidd", "ddddddddd")]

    def marks(key, width, y, height):
        start = (width - (3 * tier - 1)) // 2
        return panel(key, STEEL, [(start + 3*i, y, 2, height, TEAL) for i in range(tier)])

    m = kit.Model(64)
    stripe = panel("trim", DARK, [(3, y, 8, 1, kit.hexc("b85f40")) for y in (3, 12)])
    m.box((0, 0, 1), (16, 16, 15), DARK, up=marks("lid", 16, 2, 3),
          north=BLACK, south=BLACK, east=stripe, west=stripe)
    # This is a plain Block with no FACING. Repeat the instrument on the opposite wall.
    for z, side in ((0, "north"), (15, "south")):
        for x in (0, 14):
            m.box((x, 0, z), (x + 2, 16, z + 1), DARK)
        for y in (0, 14):
            m.box((2, y, z), (14, y + 2, z + 1), STEEL)
        m.box((3.5, 6.5, z), (12.5, 13.5, z + 1), COPPER, **{side: kit.Mat("dial", gauge)})
        m.box((3, 3, z), (13, 5, z + 1), STEEL, **{side: marks("size", 10, 0, 2)})
    return m


def inlet(metal):
    # Existing master blockstates rotate this north face to the tank input.
    m = kit.Model(64)
    m.box((0, 2, 1), (16, 14, 16), metal)
    for y in (0, 14):
        m.box((0, y, 0), (16, y + 2, 16), DARK)
    frame(m, 3, 3, 0, 10, 10, 1, 1, DARK)
    frame(m, 4, 4, 0, 8, 8, 1, 2, COPPER)
    m.box((6, 6, 0), (10, 10, 1), BLACK)
    return m


def cylinder(metal, tier):
    m = kit.Model(64)
    # GasCylinderBlock.SHAPE is 8 x 16 x 8. Keep bands and tag within that envelope.
    for y, top, mat in ((0, 1.5, DARK), (1.5, 2, metal), (9.5, 10, metal),
                        (10, 11, BRASS), (11, 12, metal)):
        m.box((5, y, 4), (11, top, 12), mat)
        for x in (4, 11):
            m.box((x, y, 5), (x + 1, top, 11), mat)
    for y in (2, 8.5):
        m.box((4, y, 4), (12, y + 1, 12), DARK)
    # Two texels per pixel keep a brass margin around all three slot patterns.
    tag = panel("plate", BRASS, [(4 - (tier - 1) * 3 // 2 + 3*i, 2, 2, 4, kit.hexc("17191e"))
                                for i in range(tier)])
    tag_uv = m.region(tag, 10, 8)
    m.box((5, 3, 4.5), (11, 8.5, 11.5), metal)
    for x in (4, 11):
        m.box((x, 3, 5), (x + 1, 8.5, 11), metal)
        m.box((x, 12, 6), (x + 1, 15, 10), STEEL, down=None)
    # The recessed body leaves half a pixel for the brass identification plate.
    for z, side in ((4, "north"), (11.5, "south")):
        plate = m.box((5.5, 4, z), (10.5, 8, z + .5), BRASS)
        plate["faces"][side]["uv"] = tag_uv
    m.box((5, 12, 5), (11, 13, 11), metal)
    m.box((6, 13, 6), (10, 14, 10), DARK)
    m.box((6.5, 14, 6.5), (9.5, 16, 9.5), BRASS, up=BLACK)
    return m


def valve(opened):
    m = kit.Model(64)
    for y in (0, 14):
        m.box((6.5, y, 6.5), (9.5, y + 2, 9.5), STEEL)
    for y in (2, 12):
        m.box((5, y, 5), (11, y + 2, 11), DARK)
    m.box((4, 4, 4), (12, 12, 12), BRASS)
    # The old handle faces south. The same blockstate rotations apply on all three axes.
    m.box((6, 6, 12), (10, 10, 14), DARK)
    m.box((7, 7, 14), (9, 9, 15), STEEL)
    m.box((7, 7, 15), (9, 9, 16), WHITE)
    if opened:
        handle = kit.solid("open", TEAL)
        m.box((7, 3, 15), (9, 7, 16), handle)
        m.box((7, 9, 15), (9, 14, 16), handle)
    else:
        handle = paint("closed", "6d2019", "b63324", "e95935")
        m.box((3, 7, 15), (7, 9, 16), handle)
        m.box((9, 7, 15), (14, 9, 16), handle)
    return m


def membrane_cell():
    # The formed IE multiblock has its own OBJ, ports and contacts.
    m = kit.Model(64)
    lid = panel("contacts", DARK, [(x, 4, 2, 8, kit.hexc("b85f40")) for x in (4, 10)])
    m.box((0, 0, 1.5), (16, 16, 16), DARK, up=lid)
    frame(m, 0, 0, 0, 16, 16, 1.5, 2, DARK)
    frame(m, 2, 2, .5, 12, 12, 1, 1, STEEL)
    frame(m, 3, 3, .25, 10, 10, 1.25, 1.5, COPPER)
    m.box((4.5, 4.5, .75), (11.5, 11.5, 1.5), BLACK)
    for x in (5, 7.5, 10):
        m.box((x, 5, .3), (x + 1, 11, .75), WHITE)
    for y in (4, 10):
        m.box((2, y, 0), (4, y + 2, .25), STEEL)
    return m


def write_family(out, models, *, turn_gui=False):
    """Share geometry when only the atlas differs. Assert equal UV layouts before inheriting."""
    parent = None
    for name, model in models.items():
        texture = f"{out.ns}:block/{name}"
        model.save(out.texture(name))
        data = {"textures": {"0": texture, "particle": texture}}
        if parent is None:
            parent = texture
            elements = model.els
            data.update(parent="minecraft:block/block", elements=elements)
            if turn_gui:
                data["display"] = {"gui": {"rotation": [30, 45, 0], "scale": [.625] * 3}}
        else:
            if model.els != elements:
                raise ValueError(f"{name} cannot inherit {parent} geometry or UVs")
            data["parent"] = parent
        out.dump(data, f"models/block/{name}.json")


def tanks(out):
    controllers = {}
    for tier, size in enumerate(("compact", "medium", "large"), 1):
        block = "gas_tank_controller_" + size
        # Keep the original model ID as the family parent and compact variant.
        name = "gas_tank_controller" if tier == 1 else block
        controllers[name] = controller(tier)
        ref = f"{out.ns}:block/{name}"
        out.dump({"variants": {"": {"model": ref}}}, f"blockstates/{block}.json")
        out.dump({"parent": ref}, f"models/item/{block}.json")
    write_family(out, controllers)
    write_family(out, {f"gas_tank/{name}_inlet": inlet(mat) for name, mat in METALS.items()})


def equipment(out):
    tanks(out)
    write_family(out, {"gas_cylinder_" + name: cylinder(mat, tier)
                       for tier, (name, mat) in enumerate(METALS.items(), 1)})
    for state in ("open", "closed"):
        write_family(out, {"gas_valve_" + state: valve(state == "open")}, turn_gui=True)
    write_family(out, {"membrane_electrolyzer": membrane_cell()})

from __future__ import annotations

from .. import paint as p
from ..atlas import Atlas
from ..model import Model
from ..output import Asset

STEEL = p.rgb("#c4c8cc")


def herd() -> Asset:
    atlas = Atlas()
    cooktop = p.tile(p.BLACK, 16, 14)
    for cx, cy, r in ((4, 4, 3.2), (11, 4, 2.6), (4, 10, 2.6), (11, 10, 3.2)):
        p.circle(cooktop, cx, cy, r, p.rgb("#5a1a14"), ring=1.0)
    atlas.add("cooktop", cooktop)
    front = p.tile(p.WHITE, 16, 14)
    p.rect(front, 2, 4, 13, 11, p.BLACK)
    p.rect(front, 3, 5, 12, 10, p.rgb("#3a3a40"))  # oven window
    p.rect(front, 3, 2, 12, 2, STEEL)  # handle shadow line
    for x in (2, 5, 10, 13):
        front.putpixel((x, 0), p.shade(p.BLACK))  # knobs
    atlas.add("front", front)
    atlas.add("body", p.tile(p.WHITE, 8, 8, profile="bevel"))
    atlas.add("steel", p.tile(STEEL, 8, 8, vertical=0.3))
    oil = p.tile(p.OIL, 8, 8, noise=0.05, seed=37)
    p.circle(oil, 3.5, 3.5, 4.2, STEEL, ring=0.8)
    atlas.add("oil", oil)
    model = Model("block")
    model.box("body", (0, 0, 1), (16, 14, 15), "body", north="front")
    model.box("cooktop", (0, 14, 1), (16, 14.5, 15), "body", up="cooktop")
    model.box("oven_handle", (3, 11, 0.25), (13, 11.75, 1), "steel")
    model.box("pot", (2, 14.5, 2), (8, 19, 8), "steel", up="oil")
    model.box("pot_handle_left", (0.75, 17.5, 4.5), (2, 18.25, 5.5), "steel")
    model.box("pot_handle_right", (8, 17.5, 4.5), (9.25, 18.25, 5.5), "steel")
    return Asset("herd", "furniture", "Herd mit Topf (Öl)", atlas, {"": model})


def fritteuse() -> Asset:
    atlas = Atlas()
    oil = p.tile(p.OIL, 10, 8, noise=0.06, seed=41)
    p.outline(oil, 0, 0, 9, 7, STEEL)
    atlas.add("oil", oil)
    atlas.add("body", p.tile(STEEL, 8, 8, profile="bevel"))
    atlas.add("basket", p.perforated(STEEL, p.METAL_DARK, 8, 4))
    atlas.add("handle", p.tile(p.BLACK, 4, 4))
    front = p.tile(STEEL, 12, 8, profile="bevel")
    p.circle(front, 3, 4, 1.5, p.BLACK)  # thermostat knob
    front.putpixel((8, 3), p.shade(p.rgb("#ff8c1a")))  # heating LED
    atlas.add("front", front)
    model = Model("block")
    model.box("body", (2, 0, 3), (14, 8, 13), "body", north="front", up="oil")
    model.box("basket_rim", (3, 7.5, 4), (13, 8.5, 12), "basket", up=None)
    model.box("basket_handle", (7, 8, 0.5), (9, 9, 4), "handle")
    return Asset("fritteuse", "furniture", "Fritteuse", atlas, {"": model})


def heizluefter() -> Asset:
    """Fan heater: housing with a recessed opening, glowing heating rods behind a wire guard."""
    atlas = Atlas()
    housing = p.rgb("#e4e2da")
    glow, glow_core, glow_edge = p.rgb("#ff6a14"), p.rgb("#ffd25a"), p.rgb("#c8280c")
    atlas.add("body", p.tile(housing, 8, 8, profile="bevel", noise=0.02, seed=53))
    top = p.tile(housing, 10, 6, profile="bevel", noise=0.02, seed=54)
    for x in range(2, 8, 2):
        p.rect(top, x, 1, x, 4, p.PLASTIC)  # vent slots
    atlas.add("top", top)
    # The back of the opening: dark reflector lit orange by the rods.
    cavity = p.tile(p.rgb("#2a1a14"), 6, 6, noise=0.05, seed=55)
    for y in (1, 3, 5):
        p.rect(cavity, 0, y, 5, y, p.rgb("#6a2a10"))
    atlas.add("cavity", cavity)
    rod = p.canvas(6, 3)
    p.rect(rod, 0, 0, 5, 0, glow)
    p.rect(rod, 0, 1, 5, 1, glow_core)
    p.rect(rod, 0, 2, 5, 2, glow_edge)
    atlas.add("rod", rod)
    atlas.add("guard", p.tile(p.METAL_LIGHT, 2, 6, vertical=0.3))
    atlas.add("panel", p.tile(p.PLASTIC_LIGHT, 3, 6, profile="bevel"))
    atlas.add("knob", p.tile(p.PLASTIC, 4, 4, profile="bevel"))
    knob_front = p.tile(p.PLASTIC, 4, 4, profile="bevel")
    p.rect(knob_front, 1, 0, 2, 1, p.WHITE)  # pointer
    atlas.add("knob_front", knob_front)
    lamp = p.tile(p.rgb("#ff3020"), 2, 2)
    lamp.putpixel((0, 0), p.shade(p.rgb("#ffb0a0")))
    atlas.add("lamp", lamp)
    atlas.add("feet", p.tile(p.PLASTIC, 4, 4))
    atlas.add("cable", p.tile(p.BLACK, 4, 4, vertical=0.2))
    atlas.add("plug", p.tile(p.WHITE, 4, 4, profile="bevel"))
    model = Model("block")
    # Housing: back shell plus a front frame around the 6 x 6 opening.
    model.box("shell", (3, 1, 6), (13, 11.5, 11), "body", north="cavity", up="top")
    model.box("frame_top", (3, 9, 5), (13, 11.5, 6), "body", up="top")
    model.box("frame_bottom", (3, 1, 5), (13, 3, 6), "body")
    model.box("frame_left", (3, 3, 5), (4, 9, 6), "body")
    model.box("panel", (10, 3, 5), (13, 9, 6), "body", north="panel")
    for i, y in enumerate((3.5, 5.5, 7.5)):
        model.box(f"rod_{i}", (4, y, 5.4), (10, y + 1, 6), "rod")
    for i, x in enumerate((5.25, 6.75, 8.25)):
        model.box(f"guard_{i}", (x, 3, 4.9), (x + 0.5, 9, 5.3), "guard")
    model.box("guard_middle", (4, 5.85, 4.75), (10, 6.15, 4.9), "guard")
    model.box("knob_temp", (10.75, 6.75, 4.25), (12.25, 8.25, 5), "knob", north="knob_front")
    model.box("knob_fan", (10.75, 4, 4.25), (12.25, 5.5, 5), "knob", north="knob_front")
    model.box("lamp", (11.25, 3.25, 4.75), (11.75, 3.75, 5), "lamp")
    model.box("foot_left", (3.5, 0, 5.5), (5.5, 1, 10.5), "feet")
    model.box("foot_right", (10.5, 0, 5.5), (12.5, 1, 10.5), "feet")
    model.box("handle_left", (5, 11.5, 7.5), (6, 13, 9), "feet")
    model.box("handle_right", (10, 11.5, 7.5), (11, 13, 9), "feet")
    model.box("handle", (5, 13, 7.5), (11, 14, 9), "feet")
    model.box("cable_out", (7.5, 1.5, 11), (8.5, 2.5, 12.5), "cable")
    model.box("cable_down", (7.5, 0, 12.5), (8.5, 2.5, 13.5), "cable")
    model.box("cable_floor", (7.5, 0, 13.5), (8.5, 0.75, 16), "cable")
    return Asset("heizluefter", "furniture", "Heizlüfter", atlas, {"": model})


def kaffeemaschine() -> Asset:
    atlas = Atlas()
    carafe = p.tile(p.GLASS, 8, 8, vertical=0.2)
    p.rect(carafe, 0, 4, 7, 7, p.rgb("#4a2a14"))  # coffee
    atlas.add("carafe", carafe)
    atlas.add("body", p.tile(p.BLACK, 8, 8, profile="bevel"))
    atlas.add("tank", p.tile(p.rgb("#7fb8d8"), 8, 8, vertical=0.2))
    switch = p.tile(p.BLACK, 4, 4)
    switch.putpixel((1, 1), p.shade(p.rgb("#ff3030")))
    atlas.add("switch", switch)
    model = Model("block")
    model.box("base", (3, 0, 2), (13, 1.5, 13), "body")
    model.box("tower", (3, 1.5, 9), (13, 15, 13), "body", north="body")
    model.box("hood", (3, 12, 2), (13, 15, 9), "body")
    model.box("tank", (4, 2, 13), (12, 13, 14.5), "tank")
    model.box("carafe", (5, 1.5, 3.5), (11, 8, 8.5), "carafe")
    model.box("switch", (11, 1.5, 1.75), (12, 2.5, 2), "switch")
    return Asset("kaffeemaschine", "furniture", "Kaffeemaschine", atlas, {"": model})


ALL = [herd, fritteuse, heizluefter, kaffeemaschine]

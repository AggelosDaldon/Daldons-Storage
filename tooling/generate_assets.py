"""Generate crate blockstates, original pixel textures, models, and recipes."""
from pathlib import Path
import json
import random
import sys
from PIL import Image, ImageDraw

ROOT = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).resolve().parents[1] / "build/generated/daldonAssets"
ASSETS = ROOT / "assets/daldon_storage"
DATA = ROOT / "data/daldon_storage"
MOD = "daldon_storage"
WOODS = ["oak", "spruce", "birch", "jungle", "acacia", "dark_oak",
         "mangrove", "cherry", "bamboo", "crimson", "warped"]
WOOD_COLORS = ["ad8955", "785636", "c6ad72", "b08666", "ac633b", "503824",
               "763834", "d4968a", "bdac58", "804358", "397972"]
DYES = ["f9fffe", "f9801d", "c74ebd", "3ab3da", "fed83d", "80c71f", "f38baa",
        "474f52", "9d9d97", "169c9c", "8932b8", "3c44aa", "835432",
        "5e7c16", "b02e26", "1d1d21"]
FACES = ["north", "south", "west", "east", "up", "down"]
DIRECTIONS = {"north": 0, "east": 90, "south": 180, "west": 270}


def write(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, ensure_ascii=False, separators=(",", ":")) + "\n")


def png(path, image):
    path.parent.mkdir(parents=True, exist_ok=True)
    image.save(path, optimize=True)


def rgb(color):
    return tuple(int(color[index:index + 2], 16) for index in (0, 2, 4))


def shift(color, shade):
    return tuple(max(0, min(255, channel + shade)) for channel in color)


def plank_surface(width, height, wood, seed):
    rng = random.Random(seed)
    pixels = Image.new("RGB", (width, height))
    for board_y in range(0, height, 5):
        tone = rng.choice([-6, -1, 4, 8])
        for y in range(board_y, min(height, board_y + 5)):
            shade = {0: -24, 1: 9, 2: 2, 3: -3, 4: -7}[y - board_y]
            for x in range(width):
                pixels.putpixel((x, y), shift(wood, tone + shade + rng.choice([-4, -2, 0, 0, 2, 4])))
        draw = ImageDraw.Draw(pixels)
        for _ in range(width // 6):
            x = rng.randrange(width)
            y = min(height - 1, board_y + rng.randrange(2, 5))
            draw.line((x, y, min(width - 1, x + rng.randrange(2, 7)), y),
                      fill=shift(wood, tone + rng.choice([-13, 12, 18])))
    return pixels


def frame(draw, bounds, wood, width=3):
    left, top, right, bottom = bounds
    draw.rectangle(bounds, outline=shift(wood, -38), width=width)
    draw.line((left + 1, top + 1, right - 1, top + 1), fill=shift(wood, 21))
    draw.line((left + 1, top + 1, left + 1, bottom - 1), fill=shift(wood, 12))
    draw.line((left + 1, bottom - 1, right - 1, bottom - 1), fill=shift(wood, -17))
    draw.line((right - 1, top + 1, right - 1, bottom - 1), fill=shift(wood, -20))


def metal(draw, bounds):
    x, y, right, bottom = bounds
    draw.rectangle(bounds, fill="#393c3c", outline="#252626")
    draw.line((x + 1, y + 1, right - 1, y + 1), fill="#777d76")
    if bottom > y + 2:
        draw.line((x + 1, bottom - 1, right - 1, bottom - 1), fill="#535750")


def front(wood):
    image = plank_surface(64, 32, wood, 440)
    draw = ImageDraw.Draw(image)
    frame(draw, (0, 0, 63, 31), wood)
    frame(draw, (36, 4, 59, 27), wood, 2)
    draw.line((39, 24, 56, 7), fill=shift(wood, -30), width=4)
    draw.line((39, 23, 55, 7), fill=shift(wood, 13), width=2)
    for x in (3, 33, 60):
        metal(draw, (x, 0, x + 2, 31))
        for y in (3, 15, 27):
            draw.point((x + 1, y), fill="#b0ad92")
    metal(draw, (53, 14, 58, 18))
    draw.rectangle((54, 15, 56, 16), fill="#b3a477")
    metal(draw, (5, 6, 14, 12))
    draw.rectangle((7, 8, 12, 10), fill="#202826")
    draw.line((8, 9, 11, 9), fill="#aaa184")
    metal(draw, (17, 3, 30, 13))
    draw.rectangle((19, 5, 28, 10), fill="#1e3228")
    draw.line((20, 6, 26, 6), fill="#527953")
    draw.line((20, 8, 23, 8), fill="#95bb74")
    draw.line((25, 8, 27, 8), fill="#688e5d")
    draw.point((28, 11), fill="#d0a861")
    return image


def surface(width, height, wood, seed):
    image = plank_surface(width, height, wood, seed)
    draw = ImageDraw.Draw(image)
    frame(draw, (0, 0, width - 1, height - 1), wood)
    bands = (3, 33, 60) if width == 64 else (3, 44) if width == 48 else (3, 11)
    for x in bands:
        metal(draw, (x, 0, x + 2, height - 1))
        draw.point((x + 1, height - 4), fill="#aaa78a")
    return image


def tile_uv(x, y):
    return [x * 2, y * 2, x * 2 + 2, y * 2 + 2]


def crate(wood_index, paint, wood):
    name = f"crate_{wood_index}_{paint}"
    texture = f"{MOD}:block/{name}"
    atlas = Image.new("RGB", (128, 128))
    atlas.paste(front(wood), (0, 0))
    atlas.paste(surface(64, 32, wood, 400), (64, 0))
    atlas.paste(surface(64, 16, wood, 290), (0, 32))
    atlas.paste(surface(64, 16, wood, 391), (64, 32))
    atlas.paste(surface(16, 32, wood, 240), (0, 48))
    atlas.paste(surface(16, 32, wood, 354), (16, 48))
    png(ASSETS / f"textures/block/{name}.png", atlas)
    for part in range(8):
        col, row = part % 4, 1 - part // 4
        coordinates = [(col, row), (7 - col, row), (0, 3 + row), (1, 3 + row),
                       (col, 2), (col + 4, 2)]
        model_faces = {face: {"texture": "#crate", "uv": tile_uv(*coordinates[index]),
                              "cullface": face} for index, face in enumerate(FACES)}
        write(ASSETS / f"models/block/{name}_{part}.json", {"textures": {"crate": texture, "particle": texture},
              "elements": [{"from": [0, 0, 0], "to": [16, 16, 16], "faces": model_faces}]})



# Direction and sign of the original face's U/V axes in Java block models.
FACE_AXES = {
    "north": ((0, -1), (1, -1)), "south": ((0, 1), (1, -1)),
    "west": ((2, 1), (1, -1)), "east": ((2, -1), (1, -1)),
    "up": ((0, 1), (2, 1)), "down": ((0, 1), (2, -1)),
}
NORMALS = {"north": (2, -1), "south": (2, 1), "west": (0, -1), "east": (0, 1),
           "up": (1, 1), "down": (1, -1)}
MODEL_SOURCE = Path(__file__).with_name("crate_models")


def slice_face(element, face, low, high):
    lo, hi = element["from"], element["to"]
    normal, direction = NORMALS[face]
    if (low[normal] != lo[normal] if direction < 0 else high[normal] != hi[normal]):
        return None  # The plane where a model passes into its neighboring cell is internal.
    intervals = []
    for axis, sign in FACE_AXES[face]:
        minimum = (low[axis] - lo[axis]) / (hi[axis] - lo[axis])
        maximum = (high[axis] - lo[axis]) / (hi[axis] - lo[axis])
        intervals.append((minimum, maximum) if sign > 0 else (1 - maximum, 1 - minimum))
    (u0, u1), (v0, v1) = intervals
    original = element["faces"][face]
    rotation = original.get("rotation", 0) % 360
    if rotation == 90:
        u0, u1, v0, v1 = v0, v1, 1 - u1, 1 - u0
    elif rotation == 180:
        u0, u1, v0, v1 = 1 - u1, 1 - u0, 1 - v1, 1 - v0
    elif rotation == 270:
        u0, u1, v0, v1 = 1 - v1, 1 - v0, u0, u1
    x, y, right, bottom = original["uv"]
    uv = [round(x + (right - x) * u0, 6), round(y + (bottom - y) * v0, 6),
          round(x + (right - x) * u1, 6), round(y + (bottom - y) * v1, 6)]
    return {**original, "uv": uv}


def crate_geometry(compact=False):
    model = json.loads((MODEL_SOURCE / ("compact_geometry.json" if compact else "geometry.json")).read_text())
    columns, first = (2, 26) if compact else (3, 8)
    for cell in range(columns * 6):
        # The ZIP's origin is the center of the footprint. In-game part IDs run
        # from front left to back right, as seen by a player facing the monitor.
        start = (16 * (columns - 2) - 16 * (cell % columns), 16 * (cell // columns % 2), 16 * (cell // (columns * 2)) - 16)
        elements = []
        for element in model["elements"]:
            low = [max(cell_min, limit) for cell_min, limit in zip(start, element["from"])]
            high = [min(cell_min + 16, limit) for cell_min, limit in zip(start, element["to"])]
            if any(begin >= end for begin, end in zip(low, high)):
                continue
            faces = {name: data for name in element["faces"]
                     if (data := slice_face(element, name, low, high)) is not None}
            if faces:
                elements.append({"from": [p - origin for p, origin in zip(low, start)],
                                 "to": [p - origin for p, origin in zip(high, start)],
                                 "faces": faces})
        write(ASSETS / f"models/block/crate_geometry_{cell + first}.json",
              {"ambientocclusion": model["ambientocclusion"], "elements": elements})

    mask = Image.new("L", (128, 128), 255)
    draw = ImageDraw.Draw(mask)
    for element in model["elements"]:
        name = element["name"].lower()
        if ("terminal" in name and "wood" not in name) or any(
                word in name for word in ("rivet", "handle", "latch")):
            for face in element["faces"].values():
                x0, y0, x1, y1 = [round(value * 8) for value in face["uv"]]
                if x0 != x1 and y0 != y1:
                    draw.rectangle((min(x0, x1), min(y0, y1), max(x0, x1) - 1, max(y0, y1) - 1), fill=0)
    return mask


def detailed_crate(wood_index, paint, base_texture, paint_mask):
    name = f"crate_{wood_index}_{paint}_deep"
    texture = f"{MOD}:block/{name}"
    image = base_texture
    if paint:
        dye = rgb(DYES[paint - 1])
        tint = base_texture.convert("L").point(lambda value: int(value * .55))
        brushed = Image.merge("RGB", tuple(tint.point(lambda value: min(255, int(value + channel * .69)))
                                           for channel in dye))
        image = Image.composite(brushed, base_texture, paint_mask)
    png(ASSETS / f"textures/block/{name}.png", image)
    for part in range(8, 38):
        write(ASSETS / f"models/block/{name}_{part}.json",
              {"parent": f"{MOD}:block/crate_geometry_{part}", "textures": {"crate": texture, "particle": texture}})


def icon(wood, kind):
    image = Image.new("RGBA", (16, 16))
    draw = ImageDraw.Draw(image)
    if kind == "crate":
        draw.polygon([(1, 6), (5, 3), (14, 3), (14, 10), (10, 13), (1, 13)], fill="#27261f")
        draw.polygon([(2, 6), (6, 4), (13, 4), (10, 6)], fill=shift(wood, 15))
        draw.rectangle((2, 7, 10, 12), fill=wood)
        draw.polygon([(11, 6), (13, 5), (13, 10), (11, 12)], fill=shift(wood, -24))
        draw.line((2, 10, 10, 10), fill=shift(wood, -20))
        draw.line((3, 7, 3, 12), fill="#4a4b41")
        draw.line((9, 7, 9, 12), fill="#4a4b41")
        draw.rectangle((5, 8, 7, 9), fill="#55734c")
    elif kind == "connector":
        draw.line((6, 13, 9, 9, 6, 6, 10, 3), fill="#353c3a", width=3)
        draw.line((6, 12, 8, 9, 6, 6, 9, 4), fill="#899388")
        draw.rectangle((9, 2, 12, 5), fill="#4b5548", outline="#252724")
        draw.point((11, 3), fill="#92bb73")
        draw.rectangle((4, 12, 7, 14), fill="#5c5b4b", outline="#34352c")
    else:
        draw.rectangle((2, 4, 13, 12), fill="#656259", outline="#292a25")
        draw.rectangle((3, 5, 12, 10), fill="#949280")
        draw.line((4, 6, 11, 6), fill="#b5ac8e")
        draw.rectangle((6, 8, 9, 10), fill="#363831")
    return image


def recipe(name, pattern, ingredients, count=1):
    keys = {key: {"tag": value[1:]} if value.startswith("#") else {"item": value}
            for key, value in ingredients.items()}
    write(DATA / f"recipes/{name}.json", {"type": "minecraft:crafting_shaped", "category": "misc",
          "pattern": pattern, "key": keys, "result": {"item": f"{MOD}:{name}", "count": count}})
    # Unlock these inexpensive recipes when the player first acquires the central ingredient.
    central = keys.get("C", next(iter(keys.values())))
    criteria = { "has_material": {"trigger": "minecraft:inventory_changed", "conditions": {"items": [
        {"tag": central["tag"]} if "tag" in central else {"items": [central["item"]]}]}},
        "has_recipe": {"trigger": "minecraft:recipe_unlocked", "conditions": {"recipe": f"{MOD}:{name}"}}}
    write(DATA / f"advancements/recipes/{name}.json", {"parent": "minecraft:recipes/root", "criteria": criteria,
          "requirements": [["has_material", "has_recipe"]], "rewards": {"recipes": [f"{MOD}:{name}"]}})


def main():
    variants = {}
    english = {"itemGroup.daldon_storage": "Daldon's Storage", "menu.daldon_storage.crate": "Storage Crate",
               "block.daldon_storage.terminal": "Storage Terminal", "item.daldon_storage.connector": "Signal Connector",
               "item.daldon_storage.storage_upgrade": "Storage Upgrade",
               "message.daldon_storage.clearance": "Clear a 2 × 3 × 2 space for the crate.",
               "message.daldon_storage.owner": "Only the owner can do that.",
               "message.daldon_storage.upgraded": "Storage upgraded to %s slots.",
               "message.daldon_storage.signal_taken": "Signal captured.",
               "message.daldon_storage.connected": "Terminal connected.",
               "message.daldon_storage.no_signal": "No valid storage signal.",
               "message.daldon_storage.pin_required": "Enter the PIN for this lock.",
               "message.daldon_storage.pack_failed": "Add selected items and a box with room. Empty the output first."}
    paint_mask = crate_geometry()
    crate_geometry(compact=True)
    for wood_index, wood_type in enumerate(WOODS):
        base_texture = Image.open(MODEL_SOURCE / f"{wood_type}_storage_crate.png").convert("RGB")
        base = rgb(WOOD_COLORS[wood_index])
        name = f"{wood_type}_crate"
        overrides = []
        for paint in range(17):
            color = base if paint == 0 else tuple(int(a * .20 + b * .80) for a, b in zip(base, rgb(DYES[paint - 1])))
            crate(wood_index, paint, color)
            detailed_crate(wood_index, paint, base_texture, paint_mask)
            for part in range(38):
                suffix = "_deep" if part >= 8 else ""
                for facing, rotation in DIRECTIONS.items():
                    variants[f"facing={facing},paint={paint},part={part},wood={wood_index}"] = {
                        "model": f"{MOD}:block/crate_{wood_index}_{paint}{suffix}_{part}", **({"y": rotation} if rotation else {})}
            variant = name if paint == 0 else f"{name}_paint_{paint}"
            png(ASSETS / f"textures/item/{variant}.png", icon(color, "crate"))
            if paint > 0:
                write(ASSETS / f"models/item/{variant}.json",
                      {"parent": "minecraft:item/generated", "textures": {"layer0": f"{MOD}:item/{variant}"}})
                overrides.append({"predicate": {f"{MOD}:paint": paint}, "model": f"{MOD}:item/{variant}"})
        write(ASSETS / f"models/item/{name}.json",
              {"parent": "minecraft:item/generated", "textures": {"layer0": f"{MOD}:item/{name}"}, "overrides": overrides})
        english[f"item.{MOD}.{name}"] = f"{wood_type.replace('_', ' ').title()} Storage Crate"
        recipe(name, ["PPP", "PCP", "PPP"], {"P": f"minecraft:{wood_type}_planks", "C": "minecraft:barrel"})
    write(ASSETS / "blockstates/container.json", {"variants": variants})
    english.update({"block.daldon_storage.ender_terminal": "Ender Terminal",
                    "item.daldon_storage.ender_upgrade": "Ender Upgrade",
                    "item.daldon_storage.transfer_tool": "Storage Transfer Tool"})
    write(ASSETS / "lang/en_us.json", english)

    screen = json.loads((MODEL_SOURCE / "compact_geometry.json").read_text())["elements"][-1]
    screen["from"], screen["to"] = [2, 3, 14], [14, 12, 16]
    screen.pop("name", None)
    png(ASSETS / "textures/block/terminal.png",
        Image.open(MODEL_SOURCE / "spruce_storage_crate.png").convert("RGB"))
    write(ASSETS / "models/block/terminal.json", {"ambientocclusion": False,
          "textures": {"crate": f"{MOD}:block/terminal", "particle": f"{MOD}:block/terminal"},
          "elements": [screen]})
    write(ASSETS / "blockstates/terminal.json", {"variants": {
        f"facing={facing}": {"model": f"{MOD}:block/terminal", **({"y": angle} if angle else {})}
        for facing, angle in DIRECTIONS.items()}})
    item_screen = {**screen, "from": [2, 3, 7], "to": [14, 12, 9]}
    write(ASSETS / "models/item/terminal.json", {"parent": "minecraft:block/block",
          "textures": {"crate": f"{MOD}:block/terminal", "particle": f"{MOD}:block/terminal"},
          "elements": [item_screen]})
    dark = Image.open(MODEL_SOURCE / "spruce_storage_crate.png").convert("RGB")
    dark = Image.merge("RGB", tuple(channel.point(lambda v: int(v * factor)) for channel, factor in zip(dark.split(), (.53, .42, .65))))
    png(ASSETS / "textures/block/ender_terminal.png", dark)
    for folder in ("block", "item"):
        model = json.loads((ASSETS / f"models/{folder}/terminal.json").read_text())
        model["textures"] = {"crate": f"{MOD}:block/ender_terminal", "particle": f"{MOD}:block/ender_terminal"}
        write(ASSETS / f"models/{folder}/ender_terminal.json", model)
    write(ASSETS / "blockstates/ender_terminal.json", {"variants": {
        f"facing={facing}": {"model": f"{MOD}:block/ender_terminal", **({"y": angle} if angle else {})}
        for facing, angle in DIRECTIONS.items()}})
    for name in ("ender_upgrade", "transfer_tool"):
        image = icon(rgb("785636"), "connector" if name == "transfer_tool" else "upgrade")
        draw = ImageDraw.Draw(image)
        draw.rectangle((6, 6, 10, 10), fill="#254e4a" if name == "ender_upgrade" else "#b1b8c2", outline="#252332")
        draw.point((7, 7), fill="#84c9a9" if name == "ender_upgrade" else "#eeeeee")
        png(ASSETS / f"textures/item/{name}.png", image)
        write(ASSETS / f"models/item/{name}.json", {"parent": "minecraft:item/generated", "textures": {"layer0": f"{MOD}:item/{name}"}})
    recipe("ender_upgrade", [" P ", "PCP", " P "], {"P": "#minecraft:planks", "C": "minecraft:ender_pearl"})
    for name, ingredients in (("ender_terminal", [f"{MOD}:terminal", "minecraft:ender_pearl"]),
                              ("transfer_tool", [f"{MOD}:connector", "minecraft:iron_ingot"])):
        write(DATA / f"recipes/{name}.json", {"type": "minecraft:crafting_shapeless", "category": "misc",
              "ingredients": [{"item": item} for item in ingredients], "result": {"item": f"{MOD}:{name}"}})
    write(DATA / "loot_tables/blocks/ender_terminal.json", {"type": "minecraft:block", "pools": [{"rolls": 1,
          "entries": [{"type": "minecraft:item", "name": f"{MOD}:ender_terminal"}]}]})
    for name in ("storage_upgrade", "connector"):
        png(ASSETS / f"textures/item/{name}.png", icon(rgb("785636"), name))
        write(ASSETS / f"models/item/{name}.json",
              {"parent": "minecraft:item/generated", "textures": {"layer0": f"{MOD}:item/{name}"}})
    recipe("storage_upgrade", ["PIP", "ICI", "PIP"], {"P": "#minecraft:planks", "I": "minecraft:iron_ingot", "C": "minecraft:chest"})
    recipe("terminal", ["PGP", "CRC", "PPP"], {"P": "#minecraft:planks", "G": "minecraft:glass_pane",
           "C": "minecraft:copper_ingot", "R": "minecraft:redstone"})
    recipe("connector", [" CR", " SC"], {"C": "minecraft:copper_ingot", "R": "minecraft:redstone", "S": "minecraft:stick"})
    write(DATA / "loot_tables/blocks/terminal.json", {"type": "minecraft:block", "pools": [{"rolls": 1,
          "entries": [{"type": "minecraft:item", "name": f"{MOD}:terminal"}]}]})
    write(ROOT / "data/minecraft/tags/blocks/mineable/axe.json", {"replace": False, "values": [f"{MOD}:container", f"{MOD}:terminal", f"{MOD}:ender_terminal"]})


if __name__ == "__main__":
    main()

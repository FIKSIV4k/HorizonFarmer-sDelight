#!/usr/bin/env python3
"""Import the exact Farmer's Delight 1.20.1-1.3.4 assets/data into the plugin build.

The upstream JAR is pinned by SHA-256. A local JAR can be provided with --jar.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import shutil
import urllib.request
import zipfile
from pathlib import Path

EXPECTED_SHA256 = "34f03eb671ea1ca579b00c98e4541404cb96d1a292014aed9cc5eb45ad8afbce"
VERSION_ID = "SiIpcZzM"
SOURCE_URL = (
    "https://cdn.modrinth.com/data/R2OftAxM/versions/"
    + VERSION_ID + "/FarmersDelight-1.20.1-1.3.4.jar"
)
USER_AGENT = "HorizonFarmersDelight/0.1 (asset import)"
RESOURCE_ROOT = Path("src/main/resources/fd")
SUPPORTED_TYPES = {
    "farmersdelight:cooking", "farmersdelight:cutting",
    "minecraft:crafting_shaped", "minecraft:crafting_shapeless",
    "minecraft:smelting", "minecraft:smoking",
    "minecraft:campfire_cooking", "minecraft:blasting",
}
STATION_FURNITURE = {"cooking_pot", "cutting_board", "stove"}
PLANT_BLOCKS = {
    "cabbages", "tomatoes", "onions", "rice", "rice_panicles",
    "budding_tomatoes", "wild_cabbages", "wild_tomatoes", "wild_onions",
    "wild_carrots", "wild_potatoes", "wild_beetroots", "wild_rice",
    "brown_mushroom_colony", "red_mushroom_colony", "sandy_shrub",
}
CUSTOM_BLOCKS = {
    "beetroot_crate", "cabbage_crate", "carrot_crate", "onion_crate",
    "potato_crate", "tomato_crate", "rice_bag", "rice_bale", "straw_bale",
    "rich_soil", "rich_soil_farmland", "organic_compost", "rope", "rope_fence",
    "rope_fence_gate", "safety_net", "gleaming_salad_block",
    "honey_glazed_ham_block", "rice_roll_medley_block", "roast_chicken_block",
    "shepherds_pie_block", "stuffed_pumpkin_block", "apple_pie",
    "chocolate_pie", "pumpkin_pie", "sweet_berry_cheesecake",
}

# Item nutrition and saturationModifier from the original 1.20.1 FoodValues.java.
# Nexo's food component expects saturation points, so we multiply nutrition by the
# original saturation modifier. The final values are derived from the upstream source.
FOOD_STATS = {
    "cabbage": (2, 0.4, False, False),
    "tomato": (1, 0.3, False, False),
    "onion": (2, 0.4, False, False),
    "apple_cider": (0, 0.0, True, False),
    "fried_egg": (4, 0.4, False, False),
    "tomato_sauce": (4, 0.4, False, False),
    "wheat_dough": (2, 0.3, False, True),
    "raw_pasta": (2, 0.3, False, True),
    "pumpkin_slice": (3, 0.3, False, False),
    "cabbage_leaf": (1, 0.4, False, True),
    "minced_beef": (2, 0.3, False, True),
    "beef_patty": (4, 0.8, False, True),
    "chicken_cuts": (1, 0.3, False, True),
    "cooked_chicken_cuts": (3, 0.6, False, True),
    "bacon": (2, 0.3, False, True),
    "cooked_bacon": (4, 0.8, False, True),
    "cod_slice": (1, 0.1, False, True),
    "cooked_cod_slice": (3, 0.5, False, True),
    "salmon_slice": (1, 0.1, False, True),
    "cooked_salmon_slice": (3, 0.8, False, True),
    "mutton_chops": (1, 0.3, False, True),
    "cooked_mutton_chops": (3, 0.8, False, True),
    "ham": (5, 0.3, False, False),
    "smoked_ham": (10, 0.8, False, False),
    "pie_crust": (2, 0.2, False, False),
    "cake_slice": (2, 0.1, False, True),
    "apple_pie_slice": (3, 0.3, False, True),
    "sweet_berry_cheesecake_slice": (3, 0.3, False, True),
    "chocolate_pie_slice": (3, 0.3, False, True),
    "pumpkin_pie_slice": (3, 0.3, False, True),
    "sweet_berry_cookie": (2, 0.1, False, True),
    "honey_cookie": (2, 0.1, False, True),
    "melon_popsicle": (3, 0.2, True, True),
    "glow_berry_custard": (7, 0.6, True, False),
    "fruit_salad": (6, 0.6, False, False),
    "mixed_salad": (6, 0.6, False, False),
    "nether_salad": (5, 0.4, False, False),
    "barbecue_stick": (8, 0.9, False, False),
    "egg_sandwich": (8, 0.8, False, False),
    "chicken_sandwich": (10, 0.8, False, False),
    "hamburger": (11, 0.8, False, False),
    "bacon_sandwich": (10, 0.8, False, False),
    "mutton_wrap": (10, 0.8, False, False),
    "dumplings": (8, 0.8, False, False),
    "stuffed_potato": (10, 0.7, False, False),
    "cabbage_rolls": (5, 0.5, False, False),
    "salmon_roll": (7, 0.6, False, False),
    "cod_roll": (7, 0.6, False, False),
    "kelp_roll": (12, 2.4, False, False),
    "kelp_roll_slice": (6, 0.5, False, True),
    "cooked_rice": (6, 0.4, False, False),
    "bone_broth": (8, 0.7, False, False),
    "beef_stew": (12, 0.8, False, False),
    "chicken_soup": (12, 0.8, False, False),
    "vegetable_soup": (12, 0.8, False, False),
    "fish_stew": (12, 0.8, False, False),
    "fried_rice": (12, 0.8, False, False),
    "pumpkin_soup": (14, 0.75, False, False),
    "baked_cod_stew": (14, 0.75, False, False),
    "noodle_soup": (14, 0.75, False, False),
    "onion_soup": (12, 0.8, False, False),
    "bacon_and_eggs": (10, 0.6, False, False),
    "pasta_with_meatballs": (12, 0.8, False, False),
    "pasta_with_mutton_chop": (12, 0.8, False, False),
    "mushroom_rice": (12, 0.8, False, False),
    "roasted_mutton_chops": (14, 0.75, False, False),
    "vegetable_noodles": (14, 0.75, False, False),
    "steak_and_potatoes": (12, 0.8, False, False),
    "ratatouille": (10, 0.6, False, False),
    "squid_ink_pasta": (14, 0.75, False, False),
    "grilled_salmon": (14, 0.75, False, False),
    "roast_chicken": (14, 0.75, False, False),
    "stuffed_pumpkin": (14, 0.75, False, False),
    "honey_glazed_ham": (14, 0.75, False, False),
    "shepherds_pie": (14, 0.75, False, False),
    "gleaming_salad": (14, 0.75, False, False),
    "dog_food": (4, 0.2, False, False),
}
FOOD_EFFECTS = {
    "apple_cider": ("absorption", "1200t", 0, 1.0),
    "wheat_dough": ("hunger", "600t", 0, 0.3),
    "raw_pasta": ("hunger", "600t", 0, 0.3),
    "chicken_cuts": ("hunger", "600t", 0, 0.3),
    "cake_slice": ("speed", "400t", 0, 1.0),
    "apple_pie_slice": ("speed", "600t", 0, 1.0),
    "sweet_berry_cheesecake_slice": ("speed", "600t", 0, 1.0),
    "chocolate_pie_slice": ("speed", "600t", 0, 1.0),
    "pumpkin_pie_slice": ("speed", "600t", 0, 1.0),
    "fruit_salad": ("regeneration", "100t", 0, 1.0),
    "mixed_salad": ("regeneration", "100t", 0, 1.0),
    "nether_salad": ("nausea", "240t", 0, 0.3),
    "glow_berry_custard": ("glowing", "100t", 0, 1.0),
}
BOWL_FOODS = {
    "tomato_sauce", "fruit_salad", "mixed_salad", "nether_salad", "cooked_rice",
    "bone_broth", "beef_stew", "chicken_soup", "vegetable_soup", "fish_stew",
    "fried_rice", "pumpkin_soup", "baked_cod_stew", "noodle_soup", "onion_soup",
    "bacon_and_eggs", "pasta_with_meatballs", "pasta_with_mutton_chop",
    "mushroom_rice", "roasted_mutton_chops", "vegetable_noodles",
    "steak_and_potatoes", "ratatouille", "squid_ink_pasta", "grilled_salmon",
    "roast_chicken", "stuffed_pumpkin", "honey_glazed_ham", "shepherds_pie",
    "gleaming_salad", "dog_food",
}


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def download_source(destination: Path) -> None:
    request = urllib.request.Request(SOURCE_URL, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(request, timeout=90) as response, destination.open("wb") as target:
        shutil.copyfileobj(response, target)


def yaml_quote(value: str) -> str:
    return '"' + value.replace("\\", "\\\\").replace('"', '\\"').replace("\n", " ") + '"'


def humanize(identifier: str) -> str:
    return " ".join(part.capitalize() for part in identifier.split("_"))


def generate_nexo_config(archive: zipfile.ZipFile, names: list[str], output: Path) -> int:
    # Prefer the official Russian localisation. Some block-like models have
    # only a block.* translation key, even though Nexo exposes them as items.
    translations = {}
    fallback_translations = {}
    try:
        translations = json.loads(archive.read("assets/farmersdelight/lang/ru_ru.json"))
    except KeyError:
        pass
    try:
        fallback_translations = json.loads(archive.read("assets/farmersdelight/lang/en_us.json"))
    except KeyError:
        pass

    def find_translation(model: str, preferred_kind: str) -> str | None:
        alternate_kind = "block" if preferred_kind == "item" else "item"
        keys = (
            f"{preferred_kind}.farmersdelight.{model}",
            f"{alternate_kind}.farmersdelight.{model}",
        )
        for dictionary in (translations, fallback_translations):
            for key in keys:
                value = dictionary.get(key)
                if isinstance(value, str) and value.strip():
                    return value
        return None

    manual_russian_names = {
        "debug_pumpkin_pie": "Тестовый тыквенный пирог",
        "mug": "Кружка",
        "skillet_cooking": "Приготовление на сковороде",
    }

    item_models = sorted(
        name.split("/")[-1][:-5] for name in names
        if name.startswith("assets/farmersdelight/models/item/") and name.endswith(".json")
    )
    block_models = sorted(
        name.split("/")[-1][:-5] for name in names
        if name.startswith("assets/farmersdelight/models/block/") and name.endswith(".json")
    )

    entries: dict[str, tuple[str, str, str]] = {}
    for model in item_models:
        display = find_translation(model, "item") or find_translation(model, "block") or manual_russian_names.get(model) or humanize(model)
        material = {
            "flint_knife": "STONE_SWORD",
            "iron_knife": "IRON_SWORD",
            "golden_knife": "GOLDEN_SWORD",
            "diamond_knife": "DIAMOND_SWORD",
            "netherite_knife": "NETHERITE_SWORD",
        }.get(model, "PAPER")
        entries[f"fd_{model}"] = (display, f"farmersdelight:item/{model}", material)

    for model in block_models:
        translation = find_translation(model, "block") or find_translation(model, "item")
        if translation:
            entries.setdefault(f"fd_{model}", (translation, f"farmersdelight:block/{model}", "PAPER"))

    lines = [
        "# Generated from Farmer's Delight 1.20.1-1.3.4. Do not edit by hand.",
        "# Nexo owns item IDs and resource-pack model registration.",
    ]
    # A physical recipe-book item is part of the player-facing feature set.
    # It deliberately uses the vanilla book icon and does not need another texture.
    entries["fd_recipe_book"] = ("Кулинарная книга", None, "BOOK")

    for item_id, (display, model, material) in sorted(entries.items()):
        short_id = item_id.removeprefix("fd_")
        lines += [
            f"{item_id}:",
            f"  itemname: {yaml_quote('<!italic><white>' + display)}",
            f"  material: {material}",
        ]
        if model:
            # Use Minecraft's modern ItemModel component directly (1.21.4+ / 26.2).
            # The referenced source model remains in assets/farmersdelight/models/...
            lines += [
                "  ItemModel:",
                "    type: model",
                f"    model: {model}",
            ]
        if short_id in FOOD_STATS:
            nutrition, saturation_modifier, always_eat, fast = FOOD_STATS[short_id]
            lines += [
                "  Components:",
                "    food:",
                f"      nutrition: {nutrition}",
                f"      saturation: {nutrition * saturation_modifier:.3f}".rstrip("0").rstrip("."),
                f"      can_always_eat: {'true' if always_eat else 'false'}",
                f"      eat_seconds: {'0.8' if fast else '1.6'}",
                "    consumable:",
                f"      consume_duration: {'0.8s' if fast else '1.6s'}",
                f"      sound: {'minecraft:entity.generic.drink' if short_id in {'apple_cider', 'bone_broth'} else 'minecraft:entity.generic.eat'}",
                "      consume_particles: true",
                f"      animation: {'DRINK' if short_id in {'apple_cider', 'bone_broth'} else 'EAT'}",
            ]
            if short_id in FOOD_EFFECTS:
                effect, duration, amplifier, probability = FOOD_EFFECTS[short_id]
                lines += [
                    "      effects:",
                    "        APPLY_EFFECTS:",
                    f"          {effect}:",
                    f"            duration: {duration}",
                    f"            amplifier: {amplifier}",
                    "            ambient: false",
                    "            show_icon: true",
                    "            show_particles: false",
                    f"            probability: {probability}",
                ]

            # Minecraft 1.21.11 / 26.2 uses a separate use_remainder component.
            if short_id in BOWL_FOODS:
                lines += ["    use_remainder:", "      minecraft_type: BOWL"]
            elif short_id in {"apple_cider", "glow_berry_custard"}:
                lines += ["    use_remainder:", "      minecraft_type: GLASS_BOTTLE"]

        if short_id in STATION_FURNITURE or short_id.endswith("_cabinet") or short_id in {
            "bamboo_basket", "wooden_basket", "canvas_rug", "tatami", "full_tatami_mat", "half_tatami_mat",
            "hanging_canvas_sign", "wall_hanging_canvas_sign",
        } or short_id.endswith("_canvas_sign") or short_id.endswith("_hanging_canvas_sign"):
            lines += [
                "  Mechanics:",
                "    furniture:",
                "      hitbox:",
                "        barriers:",
                "          - 0,0,0",
                "      drop:",
                "        silktouch: false",
                "        loots:",
                f"          - nexo_item: {item_id}",
                "            probability: 1.0",
            ]
        elif short_id in PLANT_BLOCKS:
            lines += [
                "  Mechanics:",
                "    custom_block:",
                "      type: STRINGBLOCK",
                f"      model: {item_id}",
                "      drop:",
                "        silktouch: false",
                "        loots:",
                f"          - nexo_item: {item_id}",
                "            probability: 1.0",
            ]
        elif short_id in CUSTOM_BLOCKS:
            lines += [
                "  Mechanics:",
                "    custom_block:",
                "      type: NOTEBLOCK",
                f"      model: {item_id}",
                "      drop:",
                "        silktouch: false",
                "        loots:",
                f"          - nexo_item: {item_id}",
                "            probability: 1.0",
            ]
        elif short_id in block_models and short_id not in item_models:
            lines += [
                "  Mechanics:",
                "    custom_block:",
                "      type: NOTEBLOCK",
                f"      model: {item_id}",
                "      drop:",
                "        silktouch: false",
                "        loots:",
                f"          - nexo_item: {item_id}",
                "            probability: 1.0",
            ]
        lines.append("")
    output.write_text("\n".join(lines), encoding="utf-8")
    return len(entries), entries


def yaml_scalar(value: str) -> str:
    """Quote every CraftEngine string so tags, colons and MiniMessage stay unambiguous."""
    return json.dumps(value, ensure_ascii=False)


def generate_craftengine_pack(
    archive: zipfile.ZipFile,
    names: list[str],
    item_entries: dict[str, tuple[str, str | None, str]],
    output: Path,
) -> int:
    """Generate a native CraftEngine resource pack: custom items, vanilla recipes and assets."""
    item_lines = [
        "# Generated from Farmer's Delight 1.20.1-1.3.4 by Horizon Farmer's Delight.",
        "# Merge this resource folder with existing CraftEngine resources; do not replace unrelated files.",
        "items:",
    ]

    for item_id, (display, model, material) in sorted(item_entries.items()):
        short_id = item_id.removeprefix("fd_")
        ce_id = "farmersdelight:" + short_id
        item_lines += [
            f"  {ce_id}:",
            f"    material: {material.lower()}",
        ]
        if model:
            item_lines.append(f"    model: {model}")
        item_lines += [
            "    data:",
            f"      item_name: {yaml_scalar('<!i><white>' + display)}",
        ]
        if short_id in FOOD_STATS:
            nutrition, saturation_modifier, always_eat, fast = FOOD_STATS[short_id]
            saturation = nutrition * saturation_modifier
            item_lines += [
                "      food:",
                f"        nutrition: {nutrition}",
                f"        saturation: {saturation:.3f}".rstrip("0").rstrip("."),
                f"        can_always_eat: {'true' if always_eat else 'false'}",
                "      components:",
                "        minecraft:consumable:",
                f"          consume_seconds: {'0.8' if fast else '1.6'}",
                f"          animation: {'drink' if short_id in {'apple_cider', 'melon_juice', 'hot_cocoa', 'milk_bottle'} else 'eat'}",
                f"          sound: {'minecraft:entity.generic.drink' if short_id in {'apple_cider', 'melon_juice', 'hot_cocoa', 'milk_bottle'} else 'minecraft:entity.generic.eat'}",
                "          has_consume_particles: true",
            ]
            if short_id in BOWL_FOODS:
                item_lines += [
                    "        minecraft:max_stack_size: 16",
                    "        minecraft:use_remainder:",
                    "          id: minecraft:bowl",
                    "          count: 1",
                ]
            elif short_id in {"apple_cider", "glow_berry_custard"}:
                item_lines += [
                    "        minecraft:max_stack_size: 16",
                    "        minecraft:use_remainder:",
                    "          id: minecraft:glass_bottle",
                    "          count: 1",
                ]
        else:
            item_lines.append("    # Non-food item: original food components are not applied.")

    # CraftEngine recipes can craft this actual item; it is not merely a command-only GUI.
    recipe_lines = [
        "# Generated from the original Farmer's Delight recipe JSON files.",
        "recipes:",
    ]

    dye_colors = (
        "black", "blue", "brown", "cyan", "gray", "green", "light_blue",
        "light_gray", "lime", "magenta", "orange", "pink", "purple", "red",
        "white", "yellow",
    )
    canvas_colors = [f"farmersdelight:{color}_canvas_sign" for color in dye_colors]
    hanging_canvas_colors = [
        f"farmersdelight:{color}_hanging_canvas_sign" for color in dye_colors
    ]

    forge_tags = {
        "forge:crops/wheat": ["minecraft:wheat"],
        "forge:cooked_eggs": ["farmersdelight:fried_egg"],
        "forge:bread": ["minecraft:bread"],
        "forge:cooked_bacon": ["farmersdelight:cooked_bacon"],
        "forge:salad_ingredients": [
            "minecraft:carrot", "minecraft:potato", "minecraft:beetroot",
            "minecraft:sweet_berries", "minecraft:glow_berries",
            "farmersdelight:cabbage", "farmersdelight:cabbage_leaf",
            "farmersdelight:tomato", "farmersdelight:onion",
        ],
        "forge:crops/tomato": ["farmersdelight:tomato"],
        "forge:crops/onion": ["farmersdelight:onion"],
        "forge:cooked_beef": ["minecraft:cooked_beef", "farmersdelight:beef_patty"],
        "forge:cooked_pork": ["minecraft:cooked_porkchop", "farmersdelight:cooked_bacon"],
        "forge:cooked_chicken": ["minecraft:cooked_chicken", "farmersdelight:cooked_chicken_cuts"],
        "forge:cooked_mutton": ["minecraft:cooked_mutton", "farmersdelight:cooked_mutton_chops"],
        "forge:cooked_fishes": [
            "minecraft:cooked_cod", "minecraft:cooked_salmon",
            "farmersdelight:cooked_cod_slice", "farmersdelight:cooked_salmon_slice",
        ],
        "forge:cooked_fishes/salmon": [
            "minecraft:cooked_salmon", "farmersdelight:cooked_salmon_slice",
        ],
        "forge:crops/carrot": ["minecraft:carrot"],
        "forge:crops/beetroot": ["minecraft:beetroot"],
        "forge:eggs": ["minecraft:egg"],
        "forge:milk": ["minecraft:milk_bucket", "farmersdelight:milk_bottle"],
        "forge:ingots/iron": ["minecraft:iron_ingot"],
        "forge:berries": ["minecraft:sweet_berries", "minecraft:glow_berries"],
        "forge:buckets/water": ["minecraft:water_bucket"],
        "forge:crops/cabbage": ["farmersdelight:cabbage", "farmersdelight:cabbage_leaf"],
        "forge:vegetables": [
            "minecraft:carrot", "minecraft:potato", "minecraft:beetroot",
            "farmersdelight:cabbage", "farmersdelight:cabbage_leaf",
            "farmersdelight:tomato", "farmersdelight:onion",
        ],
        "farmersdelight:canvas_signs": ["farmersdelight:canvas_sign", *canvas_colors],
        "farmersdelight:hanging_canvas_signs": [
            "farmersdelight:hanging_canvas_sign", *hanging_canvas_colors
        ],
    }
    for color in dye_colors:
        forge_tags[f"forge:dyes/{color}"] = [f"minecraft:{color}_dye"]

    def ingredient_options(element) -> list[str]:
        if isinstance(element, list):
            output_items: list[str] = []
            for nested in element:
                for option in ingredient_options(nested):
                    if option not in output_items:
                        output_items.append(option)
            return output_items
        if isinstance(element, str):
            if element.startswith("#"):
                return [element]
            return [element if ":" in element else "minecraft:" + element]
        if not isinstance(element, dict):
            return []
        if "item" in element:
            item = str(element["item"])
            return [item if ":" in item else "minecraft:" + item]
        if "tag" in element:
            tag = str(element["tag"])
            if tag in forge_tags:
                return list(forge_tags[tag])
            if tag.startswith("minecraft:"):
                return ["#" + tag]
            return []
        return []

    def result_info(root: dict) -> tuple[str | None, int]:
        result = root.get("result")
        if isinstance(result, str):
            return result, 1
        if isinstance(result, dict):
            item = result.get("item") or result.get("id")
            return (str(item), max(1, int(result.get("count", 1)))) if item else (None, 1)
        return None, 1

    def append_ingredient(lines: list[str], key: str, values: list[str], indent: str = "      ") -> bool:
        if not values:
            return False
        if len(values) == 1:
            lines.append(indent + key + ": " + yaml_scalar(values[0]))
        else:
            lines.append(indent + key + ":")
            for value in values:
                lines.append(indent + "  - " + yaml_scalar(value))
        return True

    recipe_count = 0
    source_recipe_files = [
        name for name in names
        if name.startswith("data/farmersdelight/recipes/") and name.endswith(".json")
    ]
    for source_name in sorted(source_recipe_files):
        root = json.loads(archive.read(source_name))
        source_type = root.get("type", "")
        result_id, result_count = result_info(root)
        if not result_id:
            continue

        relative = source_name.split("data/farmersdelight/recipes/", 1)[1]
        recipe_name = relative[:-5].replace("/", "_").replace(" ", "_")
        recipe_id = "farmersdelight:" + recipe_name
        type_map = {
            "minecraft:crafting_shaped": "shaped",
            "minecraft:crafting_shapeless": "shapeless",
            "minecraft:smelting": "smelting",
            "minecraft:smoking": "smoking",
            "minecraft:blasting": "blasting",
            "minecraft:campfire_cooking": "campfire_cooking",
        }
        ce_type = type_map.get(source_type)
        if ce_type is None:
            continue

        recipe_lines.append(f"  {recipe_id}:")
        recipe_lines.append(f"    type: {ce_type}")
        if ce_type == "shaped":
            pattern = root.get("pattern")
            key_map = root.get("key")
            if not isinstance(pattern, list) or not isinstance(key_map, dict):
                recipe_lines.pop()
                recipe_lines.pop()
                continue
            recipe_lines.append("    pattern:")
            for row in pattern:
                recipe_lines.append("      - " + yaml_scalar(str(row)))
            recipe_lines.append("    ingredients:")
            valid = True
            for symbol, ingredient in key_map.items():
                values = ingredient_options(ingredient)
                if not append_ingredient(recipe_lines, str(symbol), values):
                    valid = False
                    break
            if not valid:
                # Remove this malformed entry instead of shipping a partial recipe.
                while recipe_lines and not recipe_lines[-1].startswith("  "):
                    recipe_lines.pop()
                while recipe_lines and recipe_lines[-1].startswith("    "):
                    recipe_lines.pop()
                continue
        elif ce_type == "shapeless":
            ingredients = root.get("ingredients")
            if not isinstance(ingredients, list) or not ingredients:
                recipe_lines.pop()
                continue
            recipe_lines.append("    ingredients:")
            valid = True
            for ingredient in ingredients:
                values = ingredient_options(ingredient)
                if not values:
                    valid = False
                    break
                if len(values) == 1:
                    recipe_lines.append("      - " + yaml_scalar(values[0]))
                else:
                    recipe_lines.append("      -")
                    for value in values:
                        recipe_lines.append("        - " + yaml_scalar(value))
            if not valid:
                while recipe_lines and recipe_lines[-1].startswith("    "):
                    recipe_lines.pop()
                continue
        else:
            values = ingredient_options(root.get("ingredient"))
            if not values:
                recipe_lines.pop()
                continue
            append_ingredient(recipe_lines, "ingredient", values, indent="    ")
            recipe_lines.append(f"    time: {max(1, int(root.get('cookingtime', 200)))}")
            recipe_lines.append(f"    experience: {float(root.get('experience', 0.0))}")

        recipe_lines += [
            "    result:",
            f"      id: {result_id}",
            f"      count: {result_count}",
            "",
        ]
        recipe_count += 1

    # A shaped recipe for the in-game guide: paper + book + feather.
    recipe_lines += [
        "  farmersdelight:recipe_book:",
        "    type: shaped",
        "    pattern:",
        '      - "PBF"',
        "    ingredients:",
        '      P: "minecraft:paper"',
        '      B: "minecraft:book"',
        '      F: "minecraft:feather"',
        "    result:",
        "      id: farmersdelight:recipe_book",
        "      count: 1",
        "",
    ]
    recipe_count += 1

    pack_yml = (
        "author: HorizonMC\n"
        "version: 0.1.1\n"
        "description: Horizon Farmer's Delight\n"
        "namespace: farmersdelight\n"
        "enable: true\n"
    )

    with zipfile.ZipFile(output, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=8) as pack:
        pack.writestr("farmersdelight/pack.yml", pack_yml)
        pack.writestr(
            "farmersdelight/configuration/items.yml",
            "\n".join(item_lines) + "\n",
        )
        pack.writestr(
            "farmersdelight/configuration/recipes.yml",
            "\n".join(recipe_lines) + "\n",
        )
        for name in names:
            if name.startswith("assets/farmersdelight/") and not name.endswith("/"):
                pack.writestr("farmersdelight/resourcepack/" + name, archive.read(name))

    return recipe_count


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--jar", type=Path, help="Local Farmer's Delight 1.20.1-1.3.4 JAR")
    parser.add_argument("--output", type=Path, default=RESOURCE_ROOT)
    args = parser.parse_args()

    jar_path = args.jar
    if jar_path is None:
        jar_path = Path(".cache/FarmersDelight-1.20.1-1.3.4.jar")
        jar_path.parent.mkdir(parents=True, exist_ok=True)
        if not jar_path.exists() or sha256(jar_path) != EXPECTED_SHA256:
            download_source(jar_path)

    actual = sha256(jar_path)
    if actual != EXPECTED_SHA256:
        raise SystemExit(f"Source JAR SHA-256 mismatch: expected {EXPECTED_SHA256}, got {actual}")

    args.output.mkdir(parents=True, exist_ok=True)
    pack_zip = args.output / "fd-pack.zip"
    nexo_yaml = args.output / "fd-nexo-items.yml"
    recipes_root = args.output / "recipes"
    if recipes_root.exists():
        shutil.rmtree(recipes_root)
    recipes_root.mkdir(parents=True, exist_ok=True)

    index = []
    with zipfile.ZipFile(jar_path) as archive:
        names = archive.namelist()
        assets = [name for name in names if name.startswith("assets/farmersdelight/") and not name.endswith("/")]
        if not assets:
            raise RuntimeError("No Farmer's Delight assets found in source JAR.")
        with zipfile.ZipFile(pack_zip, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=8) as pack:
            for name in assets:
                pack.writestr(name, archive.read(name))

        recipe_files = [
            name for name in names
            if name.startswith("data/farmersdelight/recipes/") and name.endswith(".json")
        ]
        for source_name in recipe_files:
            data = json.loads(archive.read(source_name))
            recipe_type = data.get("type", "")
            if recipe_type not in SUPPORTED_TYPES:
                continue
            relative = source_name.split("data/farmersdelight/recipes/", 1)[1]
            target = recipes_root / relative
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(archive.read(source_name))
            index.append({"type": recipe_type, "file": "fd/recipes/" + relative})

        tags_root = args.output / "tags"
        if tags_root.exists():
            shutil.rmtree(tags_root)
        tag_files = [
            name for name in names
            if name.startswith("data/farmersdelight/tags/items/") and name.endswith(".json")
        ]
        for source_name in tag_files:
            relative = source_name.split("data/farmersdelight/tags/items/", 1)[1]
            target = tags_root / relative
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(archive.read(source_name))

        nexo_items_count, item_entries = generate_nexo_config(archive, names, nexo_yaml)
        craftengine_pack = args.output / "craftengine-pack.zip"
        craftengine_recipes = generate_craftengine_pack(
            archive, names, item_entries, craftengine_pack
        )
        for locale in ("en_us", "ru_ru"):
            lang_path = f"assets/farmersdelight/lang/{locale}.json"
            if lang_path in names:
                (args.output / f"{locale}.json").write_bytes(archive.read(lang_path))

        metadata = {
            "source": "Farmer's Delight 1.20.1-1.3.4",
            "source_sha256": actual,
            "asset_files": len(assets),
            "png_textures": sum(name.endswith(".png") for name in assets),
            "model_files": sum("/models/" in name and name.endswith(".json") for name in assets),
            "sound_files": sum(name.endswith(".ogg") for name in assets),
            "nexo_items": nexo_items_count,
            "craftengine_items": len(item_entries),
            "craftengine_recipes": craftengine_recipes,
            "recipe_files_total": len(recipe_files),
            "recipes_imported": len(index),
            "tags_imported": len(tag_files),
        }
        (recipes_root / "index.json").write_text(
            json.dumps(index, ensure_ascii=False, indent=2), encoding="utf-8"
        )
        (args.output / "import-manifest.json").write_text(
            json.dumps(metadata, ensure_ascii=False, indent=2), encoding="utf-8"
        )

    print(json.dumps(metadata, ensure_ascii=False, indent=2))
    print("Generated Nexo item entries:", metadata["nexo_items"])


if __name__ == "__main__":
    main()

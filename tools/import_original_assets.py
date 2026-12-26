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
VERSION_FILE_API = f"https://api.modrinth.com/v2/version_file/{EXPECTED_SHA256}?algorithm=sha256"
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


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def download_source(destination: Path) -> None:
    request = urllib.request.Request(VERSION_FILE_API, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(request, timeout=30) as response:
        metadata = json.load(response)
    files = metadata.get("files", [])
    if not files:
        raise RuntimeError("Modrinth hash lookup did not return a file.")
    primary = next((entry for entry in files if entry.get("primary")), files[0])
    request = urllib.request.Request(primary["url"], headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(request, timeout=90) as response, destination.open("wb") as target:
        shutil.copyfileobj(response, target)


def yaml_quote(value: str) -> str:
    return '"' + value.replace("\\", "\\\\").replace('"', '\\"').replace("\n", " ") + '"'


def humanize(identifier: str) -> str:
    return " ".join(part.capitalize() for part in identifier.split("_"))


def generate_nexo_config(archive: zipfile.ZipFile, names: list[str], output: Path) -> int:
    translations = {}
    try:
        translations = json.loads(archive.read("assets/farmersdelight/lang/en_us.json"))
    except KeyError:
        pass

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
        display = translations.get(f"item.farmersdelight.{model}", humanize(model))
        material = "IRON_SWORD" if model in {
            "iron_knife", "golden_knife", "diamond_knife", "netherite_knife"
        } else ("STONE_SWORD" if model == "flint_knife" else "PAPER")
        entries[f"fd_{model}"] = (display, f"farmersdelight:item/{model}", material)

    for model in block_models:
        translation = translations.get(f"block.farmersdelight.{model}")
        if translation:
            entries.setdefault(f"fd_{model}", (translation, f"farmersdelight:block/{model}", "PAPER"))

    lines = [
        "# Generated from Farmer's Delight 1.20.1-1.3.4. Do not edit by hand.",
        "# Nexo owns item IDs and resource-pack model registration.",
    ]
    for item_id, (display, model, material) in sorted(entries.items()):
        short_id = item_id.removeprefix("fd_")
        lines += [
            f"{item_id}:",
            f"  itemname: {yaml_quote('<!italic><white>' + display)}",
            f"  material: {material}",
            "  Pack:",
            f"    model: {model}",
        ]
        if short_id in STATION_FURNITURE or short_id.endswith("_cabinet") or short_id in {
            "bamboo_basket", "canvas_rug", "tatami", "full_tatami_mat", "half_tatami_mat",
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
    return len(entries)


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

        generate_nexo_config(archive, names, nexo_yaml)
        for locale in ("en_us", "ru_ru"):
            lang_path = f"assets/farmersdelight/lang/{locale}.json"
            if lang_path in names:
                (args.output / f"{locale}.json").write_bytes(archive.read(lang_path))

        metadata = {
            "source": "Farmer's Delight 1.20.1-1.3.4",
            "source_sha256": actual,
            "asset_files": len(assets),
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
    print("Generated Nexo item entries:", sum(
        1 for line in nexo_yaml.read_text(encoding="utf-8").splitlines()
        if line and not line.startswith("#") and not line.startswith(" ")
    ))


if __name__ == "__main__":
    main()

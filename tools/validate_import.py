#!/usr/bin/env python3
"""Fast offline integrity checks for imported Farmer's Delight resources."""
import json
import re
import zipfile
from pathlib import Path

root = Path("src/main/resources/fd")
manifest = json.loads((root / "import-manifest.json").read_text(encoding="utf-8"))
index = json.loads((root / "recipes/index.json").read_text(encoding="utf-8"))
nexo_config = (root / "fd-nexo-items.yml").read_text(encoding="utf-8")

with zipfile.ZipFile(root / "fd-pack.zip") as pack:
    assets = set(pack.namelist())
    assert "assets/farmersdelight/models/item/tomato.json" in assets, "tomato item model is missing"
    assert "assets/farmersdelight/textures/item/tomato.png" in assets, "tomato texture is missing"
    assert "assets/farmersdelight/lang/ru_ru.json" in assets, "Russian resource-pack language file is missing"
    assert "assets/farmersdelight/sounds.json" in assets, "original sound definitions are missing"
    assert "assets/farmersdelight/sounds/block/cooking_pot/boil_soup1.ogg" in assets, "cooking sound file is missing"
    assert "assets/farmersdelight/sounds/block/cutting_board/knife1.ogg" in assets, "cutting sound file is missing"

assert any(item["type"] == "farmersdelight:cooking" for item in index), "cooking recipes are missing"
assert any(item["type"] == "farmersdelight:cutting" for item in index), "cutting recipes are missing"
assert "fd_tomato:" in nexo_config, "Nexo tomato item is missing"
assert "itemname: \"<!italic><white>Томат\"" in nexo_config, "Nexo tomato name is not Russian"
assert "Кухонный котёл" in nexo_config, "block-name fallback to Russian translation is missing"
assert "  ItemModel:" in nexo_config and "    type: model" in nexo_config, "modern Nexo ItemModel definitions are missing"
assert "Components:" in nexo_config and "food:" in nexo_config, "food components were not generated"
assert "consumable:" in nexo_config, "consumable components were not generated"
assert manifest["source_sha256"], "source checksum is missing"
assert manifest["recipes_imported"] >= 100, "too few recipes were imported"

# Count and guard the expected resource pack payload.
png_count = sum(path.endswith(".png") for path in assets)
model_count = sum(path.startswith("assets/farmersdelight/models/") and path.endswith(".json") for path in assets)
assert png_count >= 300, f"Expected hundreds of original textures, found {png_count}"
assert model_count >= 300, f"Expected hundreds of original models, found {model_count}"

print(
    f"Import OK: {manifest['asset_files']} source assets, {png_count} PNG textures, "
    f"{model_count} models, {manifest['recipes_imported']} recipes, "
    f"{manifest['tags_imported']} item-tag files."
)

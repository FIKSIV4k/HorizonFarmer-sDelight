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

    # Every explicit Farmer's Delight model/texture reference must resolve
    # inside the imported namespace; catch broken paths before Nexo is involved.
    missing_references = []
    for model_path in assets:
        if not model_path.startswith("assets/farmersdelight/models/") or not model_path.endswith(".json"):
            continue
        model = json.loads(pack.read(model_path))
        parent = model.get("parent")
        if isinstance(parent, str) and parent.startswith("farmersdelight:"):
            referenced = "assets/farmersdelight/models/" + parent.split(":", 1)[1] + ".json"
            if referenced not in assets:
                missing_references.append((model_path, parent))
        for texture in model.get("textures", {}).values():
            if isinstance(texture, str) and texture.startswith("farmersdelight:"):
                referenced = "assets/farmersdelight/textures/" + texture.split(":", 1)[1] + ".png"
                if referenced not in assets:
                    missing_references.append((model_path, texture))
    assert not missing_references, f"Broken original model references: {missing_references[:10]}"

assert any(item["type"] == "farmersdelight:cooking" for item in index), "cooking recipes are missing"
assert any(item["type"] == "farmersdelight:cutting" for item in index), "cutting recipes are missing"
assert "fd_tomato:" in nexo_config, "Nexo tomato item is missing"
assert 'itemname: "<!italic><white>Томат"' in nexo_config, "Nexo tomato name is not Russian"
assert "Кухонный котёл" in nexo_config, "block-name fallback to Russian translation is missing"
assert "  ItemModel:" in nexo_config and "    type: model" in nexo_config, "modern Nexo ItemModel definitions are missing"
assert "consumable:" in nexo_config and "food:" in nexo_config, "food components were not generated"
assert "fd_cabbages_stage0:" not in nexo_config, "internal crop-state model must not become a Nexo item"
assert manifest["source_sha256"], "source checksum is missing"
assert manifest["recipes_imported"] >= 100, "too few recipes were imported"
assert manifest["nexo_items"] == 189, f"expected 189 public Nexo items including the recipe book, found {manifest.get('nexo_items')}"

craftengine_pack_path = root / "craftengine-pack.zip"
assert craftengine_pack_path.is_file(), "native CraftEngine resource archive is missing"
with zipfile.ZipFile(craftengine_pack_path) as ce_pack:
    ce_files = set(ce_pack.namelist())
    assert "farmersdelight/pack.yml" in ce_files, "CraftEngine pack.yml is missing"
    assert "farmersdelight/configuration/items.yml" in ce_files, "CraftEngine items.yml is missing"
    assert "farmersdelight/configuration/recipes.yml" in ce_files, "CraftEngine recipes.yml is missing"
    assert "farmersdelight/resourcepack/assets/farmersdelight/textures/item/tomato.png" in ce_files, "CraftEngine tomato texture is missing"
    ce_items = ce_pack.read("farmersdelight/configuration/items.yml").decode("utf-8")
    ce_recipes = ce_pack.read("farmersdelight/configuration/recipes.yml").decode("utf-8")
    assert "farmersdelight:tomato:" in ce_items and "Томат" in ce_items, "CraftEngine tomato definition is missing or not Russian"
    assert "item_name:" in ce_items and "item-name:" not in ce_items, "CraftEngine item name must use item_name"
    assert "minecraft:consumable:" in ce_items, "CraftEngine foods are missing the consumable component"
    assert "can_always_eat:" in ce_items and "can-always-eat:" not in ce_items, "CraftEngine food property key is invalid"
    assert "farmersdelight:recipe_book:" in ce_items and "Кулинарная книга" in ce_items, "CraftEngine recipe book item is missing"
    assert "farmersdelight:recipe_book:" in ce_recipes, "CraftEngine recipe-book crafting recipe is missing"
    assert 'P: "minecraft:paper"' in ce_recipes and 'B: "minecraft:book"' in ce_recipes and 'F: "minecraft:feather"' in ce_recipes, "Recipe book ingredients are incorrect"
    assert manifest.get("craftengine_items") == 189, "CraftEngine item definitions count is incorrect"
    assert manifest.get("craftengine_recipes", 0) >= 166, "Too few native CraftEngine recipes were generated"

# Every Nexo ItemModel path must point to a real imported model JSON.
model_references = re.findall(r"^    model: ([a-z0-9_]+:[a-z0-9_./-]+)$", nexo_config, re.MULTILINE)
missing_models = []
for reference in model_references:
    namespace, model_name = reference.split(":", 1)
    if model_name.endswith(".json"):
        model_name = model_name[:-5]
    path = f"assets/{namespace}/models/{model_name}.json"
    if path not in assets:
        missing_models.append((reference, path))
assert not missing_models, f"Nexo model references do not resolve: {missing_models[:10]}"

png_count = sum(path.endswith(".png") for path in assets)
model_count = sum(path.startswith("assets/farmersdelight/models/") and path.endswith(".json") for path in assets)
assert png_count >= 300, f"Expected hundreds of original textures, found {png_count}"
assert model_count >= 300, f"Expected hundreds of original models, found {model_count}"

print(
    f"Import OK: {manifest['asset_files']} source assets, {png_count} PNG textures, "
    f"{model_count} models, {manifest['nexo_items']} Nexo items, "
    f"{manifest['recipes_imported']} source recipes, {manifest.get('craftengine_recipes', 0)} CraftEngine recipes, "
    f"{manifest['tags_imported']} item-tag files."
)

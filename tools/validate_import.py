#!/usr/bin/env python3
"""Fast offline integrity checks for the imported original resources."""
import json
import zipfile
from pathlib import Path

root = Path("src/main/resources/fd")
manifest = json.loads((root / "import-manifest.json").read_text(encoding="utf-8"))
index = json.loads((root / "recipes/index.json").read_text(encoding="utf-8"))
nexo_config = (root / "fd-nexo-items.yml").read_text(encoding="utf-8")

with zipfile.ZipFile(root / "fd-pack.zip") as pack:
    assets = pack.namelist()
    assert any(p.endswith("models/item/tomato.json") for p in assets), "tomato model is missing"
    assert any(p.endswith("textures/item/tomato.png") for p in assets), "tomato texture is missing"
    assert "assets/farmersdelight/sounds.json" in assets, "original sound definitions are missing"
    assert any(p.endswith("sounds/block/cooking_pot/boil_soup1.ogg") for p in assets), "cooking sound file is missing"
    assert any(p.endswith("sounds/block/cutting_board/knife1.ogg") for p in assets), "cutting sound file is missing"

assert any(item["type"] == "farmersdelight:cooking" for item in index), "cooking recipes are missing"
assert any(item["type"] == "farmersdelight:cutting" for item in index), "cutting recipes are missing"
assert "fd_tomato:" in nexo_config, "Nexo tomato item is missing"
assert "Components:" in nexo_config and "food:" in nexo_config, "food components were not generated"
assert "consumable:" in nexo_config, "consumable components were not generated"
assert manifest["source_sha256"], "source checksum is missing"
assert manifest["recipes_imported"] >= 100, "too few recipes were imported"

print(
    f"Import OK: {manifest['asset_files']} assets, "
    f"{manifest['recipes_imported']} supported recipes, {manifest['tags_imported']} item-tag files."
)

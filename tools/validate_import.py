#!/usr/bin/env python3
import json
import zipfile
from pathlib import Path

root = Path("src/main/resources/fd")
manifest = json.loads((root / "import-manifest.json").read_text(encoding="utf-8"))
index = json.loads((root / "recipes/index.json").read_text(encoding="utf-8"))
with zipfile.ZipFile(root / "fd-pack.zip") as pack:
    assets = pack.namelist()
    assert any(p.endswith("models/item/tomato.json") for p in assets), "tomato model is missing"
    assert any(p.endswith("textures/item/tomato.png") for p in assets), "tomato texture is missing"
assert any(item["type"] == "farmersdelight:cooking" for item in index), "cooking recipes are missing"
assert any(item["type"] == "farmersdelight:cutting" for item in index), "cutting recipes are missing"
assert (root / "fd-nexo-items.yml").stat().st_size > 1000, "Nexo item config looks empty"
assert manifest["source_sha256"], "source checksum is missing"
print(
    f"Import OK: {manifest['asset_files']} assets, "
    f"{manifest['recipes_imported']} supported recipes, {manifest['tags_imported']} item-tag files."
)
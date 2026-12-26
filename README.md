# Horizon Farmer's Delight

Server-side port of Farmer's Delight for **Purpur 26.2 / Java 25**, using **Nexo as a required dependency** for custom items, furniture, blocks and resource-pack delivery.

Original content source: Farmer's Delight 1.20.1-1.3.4 (MIT License). See [LICENSE-FARMERS-DELIGHT.txt](LICENSE-FARMERS-DELIGHT.txt).

## Current development state

This repository is an active port, not yet a feature-complete replacement of the Forge mod.

### Added to the first implementation milestone
- Java 25 Maven project and GitHub Actions build workflow.
- Deterministic importer for the original item/block models, textures, sounds and language files.
- Generated Nexo item definitions for imported item and block models.
- Import of cooking and cutting recipe JSON data.
- Nexo API bridge for item registry readiness and furniture interactions.
- Cooking-pot GUI foundation, cooking-time persistence and one-shot completion tasks.
- Cutting-board processing foundation.
- Event-driven effects: small particle/sound bursts only when cutting, cooking starts or cooking finishes. There are no repeating particle or sound loops.

### Not implemented or not yet verified
- Full farming lifecycle (all crops, wild crops, rice paddies, growth stages, harvest/drop logic).
- All decorative blocks/furniture placement, cabinet storage, signs, baskets, tatami and feast block interactions.
- Complete recipe-book discovery and GUI.
- Full vanilla crafting/smelting recipe registration and all Forge tag equivalents.
- Food nutrition, saturation, container return, feast serving and special effects.
- Fishing recipe-scroll integration.
- In-game testing against the exact patched Nexo build and Purpur 26.2.

Do not deploy this development build to a production world yet.

## Build

GitHub Actions uses Temurin Java 25 and imports the pinned original JAR by SHA-256 before building:

```bash
python tools/import_original_assets.py --jar /path/to/FarmersDelight-1.20.1-1.3.4.jar
python tools/validate_import.py
mvn clean package
```

The resulting plugin JAR is written to `target/`.

## Runtime dependencies

- Purpur 26.2
- Java 25
- Nexo 1.26.x or a compatible patched build

Nexo is intentionally mandatory. The plugin places its generated Nexo item config into Nexo's item folder and its external resource pack into Nexo's external-pack directory. On first install or an asset update it requests one Nexo reload.

## Performance principles

- No repeating particle/sound tasks.
- Cooking is represented by a finish timestamp and a single completion task per active pot.
- Station state is snapshotted and written asynchronously.
- Expensive recipe matching runs only after a station interaction or inventory change.

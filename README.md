# MasterBall Traders API

The Pokémon TCG card library behind **MasterBall Traders Co.** (Fabric and NeoForge, Minecraft 1.21.1). MasterBall Traders Co. requires it. It works on its own, without ScalperTCG.

**Download:**

| Loader | MasterBall Traders Co. | MasterBall Traders API |
|---|---|---|
| Fabric 1.21.1 | [CurseForge](https://www.curseforge.com/minecraft/mc-mods/masterball-traders-co) | [CurseForge](https://www.curseforge.com/minecraft/mc-mods/masterball-traders-api) |
| NeoForge 1.21.1 | [CurseForge](https://www.curseforge.com/minecraft/mc-mods/masterball-traders-co-neoforge) | [CurseForge](https://www.curseforge.com/minecraft/mc-mods/masterball-traders-api-neoforge) |

Source and jars: [GitHub releases](https://github.com/T4V00/masterball-api/releases).

## What it provides
- **11,767 cards and 272 packs** from 68 sets (Base Set 1999 to Delta Reign and 30th Celebration 2026) as items. Only physically sold TCG products are included: `masterball:<set>/cards/<id>`, `masterball:<set>/sealed_<name>`, `riped2_`/`riped3_`/`riped4_` (normal, semi-god, god).
- **Official rarities** (42, from Common to Mega Hyper Rare and RGB Rare), each card's era holo pattern, numeric Secret Rare and **print variants** (reverse holo, Poké Ball/Master Ball/Love/Friend/Quick/Dusk Ball reverse, 1st Edition, Shadowless, 4th print). Data comes from TCGplayer via tcgcsv.com.
- **Pack contents**: 5 cards drawn by official rarity family. Normal, semi-god and god packs come up 98.2 / 0.8 / 1 %, and big hits are rare: about 1 % of opened packs (god packs included) hold a Special Illustration Rare and about 1 % a Hyper Rare. `PackContents.expectedValue` (the base for pack/box prices) uses a separate, more generous reference table, so opening a booster box only rarely pays for itself.
- **Official card art, downloaded only if you want it.** On the first title screen the API asks whether to download the official Pokémon card art (about 3 GB, from GitHub). If you say yes, it is downloaded in the background in bundles of up to ~250 MB (resumable, SHA-256 checked) and installed into `resourcepacks/PKMNTCGART`, which the API reads by itself: you don't need to enable it. Without it, cards use original generated art. The answer is saved as `officialArtPrompt` (`ask` / `yes` / `no`) in `config/masterball-api.json`; MasterBall Traders Co.'s options screen (key Y) can download, cancel or delete the art later.
- **Old ScalperTCG worlds (Fabric, optional add-on)**: since 0.4.0 the API no longer converts anything by itself. To open a world that used ScalperTCG/CobbleTCG, remove ScalperTCG and add the separate *MasterBall Traders ScalperTCG Migration* jar (`masterball-traders-scalpertcg-migration-<version>.jar`, GitHub releases only, sources in `legacy-fabric/`): items saved as `cobbletcg:*` then load as `masterball:*` (inventories, chests, frames and other mods' data) and the contents of placed ScalperTCG albums and pack boxes are rescued into barrels at the same spot. While ScalperTCG is installed the add-on does nothing. Saved `cobbletcg:` items from the removed TCG Pocket sets are also discarded only by the add-on; the API alone never touches another mod's items. Use MasterBall Traders Co. 1.4.0 or newer with API 0.4.0: the `masterball_api` selftest step of 1.3.5 refers to the old built-in conversion and fails on 0.4.0 (gameplay is not affected).
- **No TCG Pocket.** The digital-only TCG Pocket sets (Genetic Apex, Mythical Island, Mega Rising, Crimson Blaze) were removed. Their cards and packs saved in older worlds are discarded quietly on load, and items inside containers are taken out without losing the container. The data tools skip Pocket sets, so regenerating the data does not bring them back.

## Images: where they come from
In this order:
1. `<game>/resourcepacks/PKMNTCGART/assets/masterball/textures`: the official art downloaded by the API (`cards/`, `packs/`, and the card back at `misc/card_back.png`).
2. `<game>/masterball/images`: images downloaded by older versions.
3. `imageFolder` in `config/masterball-api.json`, or `<game>/PNGS POKEMOMN` if that folder exists.
4. ScalperTCG's `CobbleTCG_ResourcePack*.zip` files in `resourcepacks`, if `useScalperResourcePacks` is on.

Folder layout: `cards/<set>/<id>.png` and `packs/<set>/<sealed|riped>_<name>.png` (plus `back of cards/card_back.png` in your own folder). Card images are not stitched into an atlas: each one is loaded on demand, downscaled to 512 px and kept in a small cache, which is what makes 12,000 images workable.

## Publishing the images
```
python tools/build_image_bundles.py "<instance>/PNGS POKEMOMN" release-images --version 2026-11-24
```
1. Upload the zips and `manifest.json` together as files of the latest release of `T4V00/pkmn-tcg-art`. The API reads `https://github.com/T4V00/pkmn-tcg-art/releases/latest/download/manifest.json` (`ApiConfig.DEFAULT_MANIFEST_URL`; a player can override it with `manifestUrl`). Bundles are at most 250 MB each (`--max-mb`).
2. When the images change, publish with a new `--version`. Players who have the art installed are offered the update in the options; only bundles whose SHA-256 changed are downloaded again.

The card images belong to The Pokémon Company, Nintendo, Creatures, Game Freak and their illustrators. Whoever hosts them takes on that responsibility.

## Data (tools/)
| Script | Does |
|---|---|
| `gen_card_catalog.py <cobbletcg-1.7.0.jar> [images]` | catalog (`data/masterball/cards/catalog.json`); the ScalperTCG jar (CC0) is only a reference for names, and every image is a card |
| `fetch_rarities.py [--cache dir]` | official rarity, name and per-variant prices from TCGplayer for every card; extra prices for MasterBall Traders Co. |
| `gen_rarity_data.py` | `data/masterball/rarity/cards.json` and rarity medians |
| `gen_api_lang.py` | every text (card, pack, set, rarity, foil and variant names) |
| `build_image_bundles.py` | downloadable zips + `manifest.json` |
| `GenPlaceholders.java` | the API's own images (card back, generic pack, icon) |

Build: `./gradlew build`. MasterBall Traders Co. is compiled against `build/libs/masterball-traders-api-<version>.jar`.

## Hiding cards from the creative menu and recipe viewers

`showCardsInCreativeAndRecipeViewers` in `config/masterball-api.json` (default `false`). While it is `false`:

- the creative "Cards" tab is empty (so the game hides it) and cards are not in the creative search;
- every card is added to the `c:hidden_from_recipe_viewers` item tag (honoured by REI 16+, JEI and EMI); on a server the server's config decides this part;
- with REI installed, the `rei_client` plugin also removes the cards from REI's list (client config).

Cards can still be obtained by commands (`/give`) and gameplay. Set it to `true` and restart to show them again.

## Hiding booster packs from the creative menu and recipe viewers

`showPacksInCreativeAndRecipeViewers` in `config/masterball-api.json` (default `false`, since 0.4.0). While it is `false`:

- the API "Packs" tab is empty (so the game hides it) and packs are not in the creative search;
- the MasterBall Traders Co. premium pack, and any pack another mod registers with `PackVisibility.registerPack`, is hidden too;
- every pack is added to the `c:hidden_from_recipe_viewers` item tag (honoured by REI 16+, JEI and EMI); on a server the server's config decides this part;
- with REI installed on Fabric, the `rei_client` plugin also removes the packs from REI's list (client config).

Packs still exist, open normally and can be given with `/give`. Set it to `true` and restart (or `/reload` for the recipe-viewer tag) to show them again.

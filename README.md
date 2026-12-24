# MasterBall Traders API

The Pokémon TCG card library behind **MasterBall Traders Co.** (Fabric and NeoForge, Minecraft 1.21.1). MasterBall Traders Co. requires it. It works on its own, without ScalperTCG.

[![Watch the trailer](https://raw.githubusercontent.com/T4V00/cobbletcg-shop/main/docs/images/trailer.jpg)](https://t4v00.github.io/cobbletcg-shop/index.html#trailer)

## ⚠️ CurseForge can't download it? Click DOWNLOAD

| Loader | The mod | The API (required) |
|---|---|---|
| **Fabric** | [⬇ Download](https://github.com/T4V00/cobbletcg-shop/releases/download/v2.7.2/masterball-traders-2.7.2.jar) · [CurseForge](https://www.curseforge.com/minecraft/mc-mods/masterball-traders-co) | **[⬇ DOWNLOAD](https://github.com/T4V00/masterball-api/releases/download/v1.2.2/masterball-traders-api-1.2.2.jar)** · [CurseForge](https://www.curseforge.com/minecraft/mc-mods/masterball-traders-api-fabric) |
| **NeoForge** | [⬇ Download](https://github.com/T4V00/cobbletcg-shop/releases/download/v2.7.2/masterball-traders-neoforge-2.7.2.jar) · [CurseForge](https://www.curseforge.com/minecraft/mc-mods/masterball-traders-co-neoforge) | **[⬇ DOWNLOAD](https://github.com/T4V00/masterball-api/releases/download/v1.2.2/masterball-traders-api-neoforge-1.2.2.jar)** · [CurseForge](https://www.curseforge.com/minecraft/mc-mods/masterball-traders-api-neoforge) |

The file downloads at once. Put it in your `mods` folder, next to the mod for the same loader. Every version: [GitHub releases](https://github.com/T4V00/masterball-api/releases). Guides and help: [documentation](https://t4v00.github.io/cobbletcg-shop/).

## What it provides
- **26,000+ cards from 221 sets**, from Base Set to today, plus TCG Pocket cards as collectibles, as items.
- **Official rarities**, each card's era holo pattern and **print variants** (reverse holo, Poké Ball and Master Ball reverse, 1st Edition, Shadowless and more). Data comes from TCGdex and TCGplayer (via tcgcsv.com).
- **Pack contents** drawn by official rarity family, with rare semi-god and god packs.
- **Official art, only if you want it.** The API asks first. If you accept, each set downloads from public card sites (TCGdex, pokemontcg.io, TCGplayer, Limitless) into `masterball/art` when you look at it. No official art is included in the file.
- **Old ScalperTCG worlds** are not converted.

## Images: where they come from
In this order:
1. `<game>/masterball/art`: official art, if you accepted it.
2. `<game>/masterball/images`: images downloaded by older versions.
3. `imageFolder` in `config/masterball-api.json`, or `<game>/PNGS POKEMOMN` if that folder exists.
4. ScalperTCG's `CobbleTCG_ResourcePack*.zip` files in `resourcepacks`, if `useScalperResourcePacks` is on.

Folder layout: `cards/<set>/<id>.png` and `packs/<set>/<sealed|riped>_<name>.png` (plus `back of cards/card_back.png` in your own folder). Card images are not stitched into an atlas: each one is loaded on demand, downscaled to 512 px and kept in a small cache, which is what makes 12,000 images workable.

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

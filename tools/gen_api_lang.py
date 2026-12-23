#!/usr/bin/env python3
"""All MasterBall Traders API texts (assets/masterball/lang/es_es.json and en_us.json, generated in full):
card, pack and set names (from the catalog; official TCGplayer name where the catalog's does not match),
rarities (dev.masterball.api.card.Rarity), families, foil patterns, print variants and the image download.
Usage: python tools/gen_api_lang.py   (after gen_catalog_v2.py and fetch_rarities.py)
API 1.0: TCG Pocket sets (tcgp_*) get texts too; Spanish names of the sets/cards added by gen_catalog_v2.py come from
tools/catalog_es_names.json. NOTE: gen_catalog_v2.py already merges those names into the lang files; this script
rewrites the files in full (dropping keys of gen_api_lang_10c_art.py / 10d_download.py and the series names), so run
those again afterwards."""
import json
from pathlib import Path

import re

ROOT = Path(__file__).resolve().parent.parent
R = ROOT / "common/src/main/resources/assets/masterball/lang"
CATALOG = ROOT / "common/src/main/resources/data/masterball/cards/catalog.json"
RAW = ROOT / "tools/rarity_raw.json"
BASE_LANG = ROOT.parent / "tcgshop/common/src/main/resources/assets/tcgshop/lang"  # set names already translated in the base mod
# API 1.0: only the purged 0.8 Pocket ids (CardCatalog.REMOVED_SETS) get no texts; the new tcgp_* sets do
POCKET_SETS = {"gapex", "misland", "mrising", "cblaze"}
ES_NAMES = ROOT / "tools/catalog_es_names.json"

# key: (es name, es description, en name, en description)
RARITY = {
    "common": ("Común", "Símbolo: círculo. Pokémon Básicos. Desde Base Set 1999, en todas las eras.",
               "Common", "Symbol: circle. Basic Pokémon. Since Base Set 1999, in every era."),
    "uncommon": ("Infrecuente", "Símbolo: rombo. Pokémon evolucionados y la mayoría de Entrenadores. Desde Base Set 1999.",
                 "Uncommon", "Symbol: diamond. Evolved Pokémon and most Trainer cards. Since Base Set 1999."),
    "rare": ("Rara", "Símbolo: estrella. Pokémon más fuertes y algunos Entrenadores. Desde Base Set 1999.",
             "Rare", "Symbol: star. Stronger Pokémon and some Trainers. Since Base Set 1999."),
    "holo_rare": ("Rara Holo", "Una Rara con foil en la ventana de la ilustración. Desde Base Set 1999; el patrón del foil cambia según la era.",
                  "Holo Rare", "A Rare with foil in the illustration window. Since Base Set 1999; the foil pattern changes by era."),
    "promo": ("Promo Estrella Negra", "Estrella negra con «PROMO». Se reparte en latas, blísteres, eventos, revistas y cajas especiales. Todas las eras.",
              "Black Star Promo", "Black star with “PROMO”. Distributed in tins, blisters, events, magazines and special boxes. All eras."),
    "classic_collection": ("Classic Collection", "Reimpresión especial de cartas míticas en Celebrations (2021), con foil Confetti.",
                           "Classic Collection", "Special reprint of iconic cards in Celebrations (2021), with Confetti foil."),
    "pokemon_ex": ("Pokémon-ex", "Dos estrellas negras junto al nombre. Si queda fuera de combate, el rival toma dos cartas de Premio. Era EX (2003-2007).",
                   "Pokémon-ex", "Two black stars next to the name. If Knocked Out, the opponent takes two Prize cards. EX era (2003-2007)."),
    "gold_star": ("Estrella Dorada", "Pequeña estrella dorada junto al nombre: Pokémon variocolor con arte exclusivo. Probabilidad bajísima. EX Team Rocket Returns 2004 a EX Power Keepers 2007.",
                  "Gold Star", "Small gold star next to the name: Shiny Pokémon with exclusive art. Extremely low pull rate. EX Team Rocket Returns 2004 to EX Power Keepers 2007."),
    "lv_x": ("Pokémon NV.X", "«LV.X» junto al nombre; se coloca sobre un Pokémon para potenciarlo. Era Diamante y Perla (2007-2009).",
             "Pokémon LV.X", "“LV.X” next to the name; placed on an existing Pokémon to power it up. Diamond & Pearl era (2007-2009)."),
    "prime": ("Pokémon Prime", "Símbolo de estrella en la esquina. Era HeartGold & SoulSilver (2010-2011).",
              "Pokémon Prime", "Star symbol in the corner. HeartGold & SoulSilver era (2010-2011)."),
    "legend": ("Pokémon LEYENDA", "Mitad superior e inferior de una misma carta: hacen falta las dos. HeartGold & SoulSilver, Unleashed y otros.",
               "Pokémon LEGEND", "Top and bottom half of one card; both halves are needed. HeartGold & SoulSilver, Unleashed and others."),
    "ace_spec_bw": ("AS TÁCTICO (1ª era)", "Estrella magenta: sólo una copia por mazo. Boundaries Crossed (nov 2012) a Plasma Blast (ago 2013). Trece cartas.",
                    "ACE SPEC (first era)", "Magenta star: only one copy per deck. Boundaries Crossed (Nov 2012) to Plasma Blast (Aug 2013). Thirteen cards."),
    "rare_holo_ex": ("Rara Holo EX", "Rara holo de la mecánica EX (eras EX y XY).", "Rare Holo EX", "Mechanic-specific rare holo for EX (EX and XY eras)."),
    "rare_holo_gx": ("Rara Holo GX", "Rara holo de la mecánica GX (Sol y Luna).", "Rare Holo GX", "Mechanic-specific rare holo for GX (Sun & Moon)."),
    "rare_holo_v": ("Rara Holo V", "Rara holo de la mecánica V (Espada y Escudo).", "Rare Holo V", "Mechanic-specific rare holo for V (Sword & Shield)."),
    "rare_holo_vmax": ("Rara Holo VMAX", "Rara holo de la mecánica VMAX (Espada y Escudo).", "Rare Holo VMAX", "Mechanic-specific rare holo for VMAX (Sword & Shield)."),
    "rare_holo_vstar": ("Rara Holo V-ASTRO", "Rara holo de la mecánica V-ASTRO (Espada y Escudo).", "Rare Holo VSTAR", "Mechanic-specific rare holo for VSTAR (Sword & Shield)."),
    "rare_break": ("Rara TURBO", "Pokémon dorado sobre foil cuadriculado, carta de lado. BREAKthrough 2015 y era XY.",
                   "Rare BREAK", "Gold Pokémon on a square-pattern holofoil, card turned sideways. BREAKthrough 2015 and XY era."),
    "prism_star": ("Prisma Estelar", "Rombo junto al nombre: una por mazo y, si se descarta, va a la Zona Perdida. Ultra Prism (feb 2018) a Team Up (feb 2019). 27 cartas.",
                   "Prism Star", "Diamond next to the name: one per deck; if discarded it goes to the Lost Zone. Ultra Prism (Feb 2018) to Team Up (Feb 2019). 27 cards."),
    "radiant_rare": ("Rara Radiante", "Pokémon variocolor con holo especial; sólo una carta Radiante por mazo. Astral Radiance 2022 a Crown Zenith 2023.",
                     "Radiant Rare", "Shiny Pokémon with special holo; only one Radiant card per deck. Astral Radiance 2022 to Crown Zenith 2023."),
    "amazing_rare": ("Rara Asombrosa", "Fondo de remolino multicolor que sale del marco de la ilustración. Vivid Voltage 2020 y Shining Fates 2021. Nueve cartas.",
                     "Amazing Rare", "Multicolor swirl background that extends outside the art frame. Vivid Voltage 2020 and Shining Fates 2021. Nine cards."),
    "ultra_rare": ("Ultra Rara", "Arte completo (Full Art) o arte alternativo: Pokémon y Partidarios a toda carta. En Scarlet & Violet, dos estrellas plateadas.",
                   "Ultra Rare", "Full Art or alternate art: full-card Pokémon and Supporters. In Scarlet & Violet, two silver stars."),
    "trainer_gallery": ("Galería de Entrenadores", "Cartas de arte completo con su propia numeración (p. ej. TG05/TG30). Lost Origin, Silver Tempest y Crown Zenith (2022-2023).",
                        "Trainer Gallery Rare", "Full-art cards with their own numbering (e.g. TG05/TG30). Lost Origin, Silver Tempest and Crown Zenith (2022-2023)."),
    "galarian_gallery": ("Galería de Galar", "Subset de Crown Zenith (2023) con numeración propia.", "Galarian Gallery", "Crown Zenith (2023) subset with its own numbering."),
    "shiny_rare_gx": ("Rara Variocolor GX", "Pokémon-GX variocolor con estrellas doradas huecas. Hidden Fates 2019.",
                      "Shiny Rare GX", "Shiny Pokémon-GX with hollow gold stars. Hidden Fates 2019."),
    "shiny_rare_v": ("Rara Variocolor V", "Pokémon V variocolor con estrellas doradas huecas. Shining Fates 2021.",
                     "Shiny Rare V", "Shiny V Pokémon with hollow gold stars. Shining Fates 2021."),
    "shiny_rare_vmax": ("Rara Variocolor VMAX", "Pokémon VMAX variocolor con estrellas doradas huecas. Shining Fates 2021.",
                        "Shiny Rare VMAX", "Shiny VMAX Pokémon with hollow gold stars. Shining Fates 2021."),
    "rainbow_rare": ("Rara Arcoíris", "Fondo y borde arcoíris. Desde Sol y Luna 2017 hasta Espada y Escudo.",
                     "Rainbow Rare", "Rainbow background and border pattern. From Sun & Moon 2017 into Sword & Shield."),
    "secret_rare": ("Rara Secreta", "Numerada por encima del total del set (p. ej. 244/198): cartas doradas, arte alternativo secreto y similares de eras anteriores a Scarlet & Violet.",
                    "Secret Rare", "Numbered above the set total (e.g. 244/198): gold cards, alternate art secrets and similar from before Scarlet & Violet."),
    "double_rare": ("Doble Rara", "Dos estrellas negras. Pokémon ex estándar, incluidos los Teracristal ex. Desde Scarlet & Violet (mar 2023).",
                    "Double Rare", "Two black stars. Standard Pokémon ex, including Terastal ex. Since Scarlet & Violet (Mar 2023)."),
    "ace_spec": ("AS TÁCTICO", "Estrella rosa: una por mazo. Desde Temporal Forces (mar 2024).",
                 "ACE SPEC", "Pink star: one per deck. Since Temporal Forces (Mar 2024)."),
    "illustration_rare": ("Ilustración Rara", "Una estrella dorada. Arte alternativo a toda carta de un Pokémon que no es ex. Desde Scarlet & Violet (mar 2023).",
                          "Illustration Rare", "One gold star. Full-art alternate art of a non-ex Pokémon. Since Scarlet & Violet (Mar 2023)."),
    "shiny_rare": ("Rara Variocolor", "Una estrella dorada hueca. Pokémon variocolor. Paldean Fates (ene 2024).",
                   "Shiny Rare", "One hollow gold star. Shiny Pokémon. Paldean Fates (Jan 2024)."),
    "shiny_ultra_rare": ("Ultra Rara Variocolor", "Dos estrellas doradas huecas. Pokémon ex variocolor. Paldean Fates (ene 2024).",
                         "Shiny Ultra Rare", "Two hollow gold stars. Shiny Pokémon ex. Paldean Fates (Jan 2024)."),
    "pikachu_rare": ("Rara Pikachu", "Insignia de Pikachu y numeración 01/30 a 30/30. Una en cada sobre de 30th Celebration (2026).",
                     "Pikachu Rare", "Pikachu badge and numbering 01/30 to 30/30. One in each 30th Celebration pack (2026)."),
    "special_illustration_rare": ("Ilustración Especial Rara", "Dos estrellas doradas. Arte alternativo de un Pokémon ex o un Partidario. Desde Scarlet & Violet (mar 2023).",
                                  "Special Illustration Rare", "Two gold stars. Alternate art of a Pokémon ex or Supporter. Since Scarlet & Violet (Mar 2023)."),
    "mega_attack_rare": ("Mega Ataque Rara", "Estrella rosa y estrella verde. Megaevoluciones ex en estilo pop-art con el nombre del ataque en katakana. Ascended Heroes 2026.",
                         "Mega Attack Rare", "Pink star and green star. Mega Evolution Pokémon ex in pop-art style with the attack name in katakana. Ascended Heroes 2026."),
    "futuristic_rare": ("Rara Futurista", "Gran estrella morada o verde. Mewtwo ex y Mew ex de 30th Celebration (2026).",
                        "Futuristic Rare", "Large purple or green star. Mewtwo ex and Mew ex in 30th Celebration (2026)."),
    "rgb_rare": ("Rara RGB", "Mew en tres versiones (roja, verde y azul) con la marca R/RGB, G/RGB o B/RGB. 30th Celebration (2026).",
                 "RGB Rare", "Mew in three versions (red, green and blue) marked R/RGB, G/RGB or B/RGB. 30th Celebration (2026)."),
    "black_white_rare": ("Rara Blanco y Negro", "Una estrella rellena y una hueca. Black Bolt y White Flare (2025).",
                         "Black White Rare", "One filled star and one hollow star. Black Bolt and White Flare (2025)."),
    "hyper_rare": ("Hiper Rara", "Tres estrellas doradas. Versiones doradas de cartas ex, Entrenadores y Energías. Desde Scarlet & Violet (mar 2023).",
                   "Hyper Rare", "Three gold stars. Gold versions of ex cards, Trainers and Energy. Since Scarlet & Violet (Mar 2023)."),
    "mega_hyper_rare": ("Mega Hiper Rara", "Estrella dorada de cuatro puntas con borde negro. Sustituye a la Hiper Rara en la era Megaevolución. Desde Ascended Heroes 2026.",
                        "Mega Hyper Rare", "Four-point gold star with black outline. Replaces the Hyper Rare in the Mega Evolution era. Since Ascended Heroes 2026."),
    "unknown": ("Desconocida", "Rareza sin identificar.", "Unknown", "Unidentified rarity."),
}

FAMILY = {
    "common": ("Común / Infrecuente", "Común", "Common / Uncommon", "Common"),
    "rare": ("Rara / Holo / Promo", "Rara", "Rare / Holo / Promo", "Rare"),
    "double_rare": ("Doble Rara y mecánicas (ex, GX, V...)", "Doble", "Double Rare & mechanics (ex, GX, V...)", "Double"),
    "ultra_rare": ("Ultra Rara, Variocolor, Radiante...", "Ultra", "Ultra Rare, Shiny, Radiant...", "Ultra"),
    "illustration_rare": ("Ilustración Rara", "Ilustr.", "Illustration Rare", "Illus."),
    "special_illustration_rare": ("Ilustración Especial y Mega Ataque", "Ilustr. esp.", "Special Illustration & Mega Attack", "Sp. illus."),
    "hyper_rare": ("Hiper, Arcoíris, Secreta, Dorada", "Hiper", "Hyper, Rainbow, Secret, Gold", "Hyper"),
}

FOIL = {
    "starlight": ("Starlight", "Destellos dispersos como estrellas. Base Set, Jungle y Fossil (1999).",
                  "Starlight", "Scattered star-like sparkles. Base Set, Jungle, Fossil (1999)."),
    "cosmos": ("Cosmos", "Puntos y círculos de distintos tamaños. Holo por defecto de Base Set 2 a Call of Legends (2000-2011); luego en promos, blísteres y latas.",
               "Cosmos", "Dots and circles of different sizes. Default holo from Base Set 2 to Call of Legends (2000-2011); later in promos, blisters and tins."),
    "tinsel": ("Tinsel", "Líneas horizontales. Era Black & White hasta Legendary Treasures (2011-2013) y Black Bolt / White Flare (2025).",
               "Tinsel", "Horizontal lines. Black & White era through Legendary Treasures (2011-2013) and Black Bolt / White Flare (2025)."),
    "sheen": ("Sheen", "Barrido diagonal suave. Holo raras de la era XY y muchas promos (2014-2016).",
              "Sheen", "Soft diagonal sweep. XY era holo rares and many promos (2014-2016)."),
    "water_web": ("Water Web", "Patrón ondulado como el agua. Sol y Luna hasta Cosmic Eclipse (2017-2019).",
                  "Water Web", "Wavy water-like pattern. Sun & Moon through Cosmic Eclipse (2017-2019)."),
    "line": ("Line", "Finas líneas verticales. Espada y Escudo hasta Crown Zenith (2020-2023).",
             "Line", "Fine vertical lines. Sword & Shield through Crown Zenith (2020-2023)."),
    "mirage": ("Mirage", "Barrido horizontal suave con bordes de foil plateado. Holo raras de Scarlet & Violet (desde 2023).",
               "Mirage", "Soft horizontal sweep with silver foil edges. Scarlet & Violet holo rares (from 2023)."),
    "cracked_ice": ("Cracked Ice", "Grandes fragmentos angulares de foil. Barajas temáticas, blísteres y latas (2009 a ~2020).",
                    "Cracked Ice", "Large angular foil fragments. Theme decks, blisters and tins (2009 to ~2020)."),
    "crosshatch": ("Crosshatch", "Cuadrícula diagonal de líneas. Cartas premio de eventos Play! Pokémon.",
                   "Crosshatch", "Diagonal grid of lines. Play! Pokémon event prize cards."),
    "sequin": ("Sequin", "Pequeñas motas geométricas. Promos de mini-sobres de General Mills (desde 2017).",
               "Sequin", "Small geometric specks. General Mills mini-pack promos (from 2017)."),
    "confetti": ("Confetti / Pixel", "Pequeñas motas cuadradas. Colecciones de McDonald's (desde 2011) y Celebrations Classic Collection (2021).",
                 "Confetti / Pixel", "Small square specks. McDonald's collections (from 2011) and Celebrations Classic Collection (2021)."),
    "reverse_standard": ("Reverse Holo", "Foil en casi toda la carta salvo la ilustración. Sets modernos.",
                         "Reverse Holo", "Foil on most of the card except the main illustration. Modern sets."),
    "fireworks": ("Reverse Fireworks", "El primer reverse holo en inglés. Legendary Collection (2002).",
                  "Fireworks Reverse", "First English reverse holo pattern. Legendary Collection (2002)."),
    "expansion_stamp": ("Reverse con sello", "Reverse holo con el logo del set estampado sobre la ilustración. Era EX (2003-2007).",
                        "Expansion Stamp Reverse", "Reverse holo with the set logo stamped over the illustration. EX era (2003-2007)."),
    "poke_ball": ("Reverse Poké Ball", "Patrón repetido de Poké Balls. 151 japonés; en inglés desde Prismatic Evolutions (ene 2025).",
                  "Poké Ball Reverse", "Repeated Poké Ball pattern. Japanese 151; in English from Prismatic Evolutions (Jan 2025)."),
    "master_ball": ("Reverse Master Ball", "Siluetas de Master Ball con una M. Prismatic Evolutions, Black Bolt y White Flare (2025).",
                    "Master Ball Reverse", "Master Ball silhouettes with an M. Prismatic Evolutions, Black Bolt and White Flare (2025)."),
    "love_ball": ("Reverse Love Ball", "Patrón especial de Love Ball. Ascended Heroes (2026).", "Love Ball Reverse", "Special Love Ball pattern. Ascended Heroes (2026)."),
    "friend_ball": ("Reverse Friend Ball", "Patrón especial de Friend Ball. Ascended Heroes (2026).", "Friend Ball Reverse", "Special Friend Ball pattern. Ascended Heroes (2026)."),
    "quick_ball": ("Reverse Quick Ball", "Patrón especial de Quick Ball. Ascended Heroes (2026).", "Quick Ball Reverse", "Special Quick Ball pattern. Ascended Heroes (2026)."),
    "dusk_ball": ("Reverse Dusk Ball", "Patrón especial de Dusk Ball. Ascended Heroes (2026).", "Dusk Ball Reverse", "Special Dusk Ball pattern. Ascended Heroes (2026)."),
}

PRINT = {
    "standard": ("Estándar", "Impresión normal.", "Standard", "Standard print."),
    "reverse_holo": ("Reverse Holo", "Foil en toda la carta salvo la ilustración.", "Reverse Holo", "Foil on the whole card except the illustration."),
    "fireworks": ("Reverse Fireworks", "Primer reverse holo en inglés (Legendary Collection 2002).", "Fireworks Reverse Holo", "First English reverse holo (Legendary Collection 2002)."),
    "expansion_stamp": ("Reverse con sello", "Reverse holo con el logo del set estampado (era EX).", "Expansion Stamp Reverse Holo", "Reverse holo with the set logo stamped (EX era)."),
    "poke_ball": ("Reverse Poké Ball", "Reverse holo con patrón de Poké Ball.", "Poké Ball Reverse Holo", "Reverse holo with a Poké Ball pattern."),
    "master_ball": ("Reverse Master Ball", "Reverse holo con patrón de Master Ball. Muy difícil de sacar.", "Master Ball Reverse Holo", "Reverse holo with a Master Ball pattern. Very hard to pull."),
    "love_ball": ("Reverse Love Ball", "Reverse holo con patrón de Love Ball.", "Love Ball Reverse Holo", "Reverse holo with a Love Ball pattern."),
    "friend_ball": ("Reverse Friend Ball", "Reverse holo con patrón de Friend Ball.", "Friend Ball Reverse Holo", "Reverse holo with a Friend Ball pattern."),
    "quick_ball": ("Reverse Quick Ball", "Reverse holo con patrón de Quick Ball.", "Quick Ball Reverse Holo", "Reverse holo with a Quick Ball pattern."),
    "dusk_ball": ("Reverse Dusk Ball", "Reverse holo con patrón de Dusk Ball.", "Dusk Ball Reverse Holo", "Reverse holo with a Dusk Ball pattern."),
    "first_edition": ("1ª Edición", "Sello negro circular «Edition 1» a la izquierda de la ilustración. Primeras tiradas de los sets antiguos.",
                      "1st Edition", "Black circular “Edition 1” stamp left of the illustration. Early print runs of old sets."),
    "shadowless": ("Shadowless", "Sin sombra bajo ni a la derecha del marco de la ilustración, y textos de PS y ataques más finos. Primeras tiradas de Base Set 1999.",
                   "Shadowless", "No shadow under or right of the illustration frame, and thinner HP and attack text. Early Base Set 1999 print runs."),
    "unlimited": ("Unlimited", "Impresión estándar posterior: con sombra en el marco y texto más grueso.",
                  "Unlimited", "Standard later print: frame shadow and thicker text."),
    "fourth_print": ("4ª impresión (UK)", "Variante Unlimited de Base Set cuyo copyright dice «© 1999–2000».",
                     "4th Print (UK)", "Unlimited Base Set variant whose copyright says “© 1999–2000”."),
    "no_rarity_symbol": ("Sin símbolo de rareza", "Cartas del Expansion Pack japonés de Base Set (1996) impresas sin símbolo de rareza.",
                         "No Rarity Symbol", "Japanese Base Set Expansion Pack cards (1996) printed without a rarity symbol."),
}

MISC = {
    "masterball.rarity.secret": ("Secreta", "Secret"),
    "masterball.rarity.shift": ("Mantén Shift para ver los detalles de rareza", "Hold Shift for rarity details"),
    "masterball.foil.label": ("Foil %s", "%s foil"),
    "itemGroup.masterball.cards": ("MasterBall Traders: cartas", "MasterBall Traders: cards"),
    "itemGroup.masterball.packs": ("MasterBall Traders: sobres", "MasterBall Traders: packs"),
    "masterball.images.pack_name": ("MasterBall Traders: imágenes de cartas", "MasterBall Traders: card images"),
    "masterball.images.pack_description": ("Imágenes de cartas y sobres (descargadas o locales)", "Card and pack images (downloaded or local)"),
    "masterball.images.checking": ("comprobando imágenes de cartas…", "checking card images…"),
    "masterball.images.downloading": ("descargando imágenes %s/%s: %s%% (%s/%s MB)", "downloading images %s/%s: %s%% (%s/%s MB)"),
    "masterball.images.extracting": ("descomprimiendo imágenes %s/%s…", "extracting images %s/%s…"),
    "masterball.images.done": ("imágenes listas", "images ready"),
    "masterball.images.failed": ("no se pudieron descargar las imágenes (%s). Se reintentará al reiniciar.", "could not download the images (%s). Will retry on restart."),
    "masterball.images.missing": ("faltan las imágenes de cartas: pon manifestUrl o imageFolder en config/masterball-api.json",
                                  "card images missing: set manifestUrl or imageFolder in config/masterball-api.json"),
}
PACKS = {  # tier -> (es, en)
    0: ("Sobre de %s", "%s Booster Pack"),
    1: ("Sobre abierto de %s", "Opened %s Pack"),
    2: ("Sobre abierto de %s (semi-dios)", "Opened %s Pack (Semi-God)"),
    3: ("Sobre abierto de %s (dios)", "Opened %s Pack (God)"),
}


def clean_tcg(name):
    """'Mega Starmie ex - 118/088' -> 'Mega Starmie ex'; 'Wally (107 Full Art)' -> 'Wally (Full Art)'."""
    n = re.sub(r"\s+-\s+[A-Z]*\d+(/[A-Z]*\d+)?", "", name)
    n = re.sub(r"\s+-\s+[A-Z]/RGB", "", n)
    n = re.sub(r"\((\d+)\s+", "(", n)
    n = re.sub(r"\s*\(\d+\)", "", n)
    return n.strip()


def names(lang):
    """item.masterball.<set>.cards.<sheet>, packs and masterball.set.<set>."""
    cat = json.loads(CATALOG.read_text(encoding="utf-8"))["sets"]
    raw = json.loads(RAW.read_text(encoding="utf-8"))["cards"] if RAW.exists() else {}
    # set names already translated: those from the API's own lang (or, the first time, those from the base mod)
    f = "es_es.json" if lang == "es" else "en_us.json"
    base = {}
    for src in (BASE_LANG / f, R / f):
        if src.exists():
            for k, v in json.loads(src.read_text(encoding="utf-8")).items():
                if k.startswith("masterball.set."):
                    base["tcgshop.set." + k[len("masterball.set."):]] = v
                elif k.startswith("tcgshop.set."):
                    base[k] = v
    es = json.loads(ES_NAMES.read_text(encoding="utf-8")) if lang == "es" and ES_NAMES.exists() else {"sets": {}, "cards": {}}
    out = {}
    for set_id, s in cat.items():
        if set_id in POCKET_SETS:  # API 1.0: Pocket sets are back (tcgp_*)
            continue
        set_name = base.get(f"tcgshop.set.{set_id}", es["sets"].get(set_id, s["name"]))
        out[f"masterball.set.{set_id}"] = set_name
        for tier, (es, en) in PACKS.items():
            leaf = ("sealed_" if tier == 0 else f"riped{tier + 1}_") + s["pack"]
            out[f"item.masterball.{set_id}.{leaf}"] = (es if lang == "es" else en) % set_name
        for leaf, c in s["cards"].items():
            r = raw.get(f"{set_id}/{leaf}", {})
            name = es["cards"].get(f"{set_id}/{leaf}") or c.get("n")
            if (not name or r.get("fixed")) and r.get("tcg_name"):
                name = clean_tcg(r["tcg_name"])
            name = (name or leaf).strip()
            no = c.get("no") or ""
            out[f"item.masterball.{set_id}.cards.{leaf}"] = f"{name} ({s['code']} {no})".replace("  ", " ")
    return out


def build(lang):
    i = 0 if lang == "es" else 2
    out = {}
    for k, v in RARITY.items():
        out[f"masterball.rarity.{k}"] = v[i]
        out[f"masterball.rarity.desc.{k}"] = v[i + 1]
    for k, v in FAMILY.items():
        out[f"masterball.rarity.family.{k}"] = v[i]
        out[f"masterball.rarity.short.{k}"] = v[i + 1]
    for k, v in FOIL.items():
        out[f"masterball.foil.{k}"] = v[i]
        out[f"masterball.foil.desc.{k}"] = v[i + 1]
    for k, v in PRINT.items():
        out[f"masterball.print.{k}"] = v[i]
        out[f"masterball.print.desc.{k}"] = v[i + 1]
    for k, v in MISC.items():
        out[k] = v[0 if lang == "es" else 1]
    return out


R.mkdir(parents=True, exist_ok=True)
for f, lang in (("es_es.json", "es"), ("en_us.json", "en")):
    j = build(lang)
    j.update(names(lang))
    (R / f).write_text(json.dumps(dict(sorted(j.items())), ensure_ascii=False, indent=1) + chr(10), encoding="utf-8")
    print(f, len(j), "texts")

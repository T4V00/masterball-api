#!/usr/bin/env python3
"""
API 1.0: card catalog v2 generator (replaces tools/gen_card_catalog.py and its ScalperTCG-jar dependency).

Master data (MIT): TCGdex (https://api.tcgdex.net/v2, English + Spanish names) for every English physical set, and
flibustier/pokemon-tcg-pocket-database (dist/*.json) for TCG Pocket. No card image is downloaded or bundled.
Contract: tcgshop/research_2_0/phase2_contract.md.

What it does
  * The 68 sets of the 0.x/1.x catalog keep their set ids and every leaf id byte-identical (golden list:
    tools/legacy_card_ids.txt, written from the old catalog on the first run). Their card entries are kept as they
    are; TCGdex cards that the legacy set does not have yet are ADDED (leaf = sanitized TCGdex localId).
  * Every other English physical TCGdex set is added as masterball:<setId>/cards/<leaf>, setId = TCGdex id lowercased
    with everything outside [a-z0-9_] removed (subset folded into its parent: see FOLD).
  * Every Pocket set is added as tcgp_<code> (tcgp_a1 ... tcgp_c2, tcgp_pa/pb/pc, tcgp_sp1), "pocket": true.
  * Every set gets series / release / tcgdex / products (+ hidden_until when it is released after today).

Outputs (merged; keys outside this generator's scope are never touched)
  common/src/main/resources/data/masterball/cards/catalog.json   full rewrite (legacy sets first, then new sets)
  common/src/main/resources/data/masterball/rarity/cards.json    adds entries for new cards / sets, keeps the rest
  common/src/main/resources/data/masterball/cards/art.json       adds the generated-art code of new cards
  common/src/main/resources/assets/masterball/lang/en_us.json    adds card / pack / set names of new cards and sets
  common/src/main/resources/assets/masterball/lang/es_es.json    (Spanish names from TCGdex es / Pocket db es)
  tools/catalog_es_names.json        Spanish names of new sets/cards (read by gen_api_lang.py on a full re-run)
  tools/card_facts.json              art codes of new cards (read by gen_card_art_data.py on a full re-run)
  tools/catalog_v2_report.txt        totals per series, per-set counts, rarity mapping table, unmapped strings

Usage:  python tools/gen_catalog_v2.py [--refresh] [--no-lang]
  Downloads are cached in tools/cache/ (git-ignored); --refresh downloads the set lists again (cards stay cached).
"""
import argparse
import collections
import datetime
import json
import re
import sys
import unicodedata
import urllib.parse
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import tcgdex  # noqa: E402
import tcgcsv  # noqa: E402
import fix_card_numbering  # noqa: E402

ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "common/src/main/resources"
CATALOG = RES / "data/masterball/cards/catalog.json"
ART = RES / "data/masterball/cards/art.json"
RARITY = RES / "data/masterball/rarity/cards.json"
LANG = RES / "assets/masterball/lang"
RARITY_JAVA = ROOT / "common/src/main/java/dev/masterball/api/card/Rarity.java"
GOLDEN = ROOT / "tools/legacy_card_ids.txt"
ES_NAMES = ROOT / "tools/catalog_es_names.json"
FACTS = ROOT / "tools/card_facts.json"
REPORT = ROOT / "tools/catalog_v2_report.txt"
TODAY = datetime.date.today().isoformat()

# ---------------------------------------------------------------------------------------------- legacy sets
# legacy set id -> TCGdex sets it holds (main set first; the others are subsets folded into it in 0.x)
LEGACY = {
    "ani30": ["30th", "30th-c"], "aquapolis": ["ecard2"], "aradiance": ["swsh10", "swsh10tg"], "ascended": ["me02.5"],
    "baseset": ["base1"], "bbolt": ["sv10.5b"], "bset2": ["base4"], "bstars": ["swsh9", "swsh9tg"], "bstyles": ["swsh5"],
    "bwhite": ["bw1"], "celebr25": ["cel25", "cel25cc"], "creign": ["swsh6"], "crising": ["me04"],
    "czenith": ["swsh12.5", "swsh12.5gg"], "dpearl": ["dp1"], "dreign": ["me06"], "drivals": ["sv10"], "epowers": ["bw2"],
    "eskies": ["swsh7"], "expedition": ["ecard1"], "ffire": ["xy2"], "fossil": ["base3"], "fstrike": ["swsh8"],
    "gchallange": ["gym2"], "gheroes": ["gym1"], "grising": ["sm2"], "hfates": ["sm115", "sma"], "hsilver": ["hgss1"],
    "jtogether": ["sv09"], "jungle": ["base2"], "lorigin": ["swsh11", "swsh11tg"], "mevolution": ["me01"],
    "mew151": ["sv03.5"], "mtreasoures": ["dp2"], "ndiscovery": ["neo2"], "ngenesis": ["neo1"], "oflames": ["sv03"],
    "paldeanevolved": ["sv02"], "pblack": ["me05"], "pfates": ["sv04.5"], "pflames": ["me02"], "platinium": ["pl1"],
    "porder": ["me03"], "prift": ["sv04"], "prismaticevolutions": ["sv08.5"], "rclash": ["swsh2"], "rrivals": ["pl2"],
    "rsapphire": ["ex1"], "rskies": ["xy6"], "scrown": ["sv07"], "sfable": ["sv06.5"],
    "silvertempest": ["swsh12", "swsh12tg"], "smoon": ["sm1"], "sridge": ["ecard3"], "sshield": ["swsh1"],
    "ssparks": ["sv08"], "sstorm": ["ex2"], "sviolet": ["sv01"], "teamup": ["sm9"], "tforces": ["sv05"],
    "tmasquerade": ["sv06"], "trocket": ["base5"], "ubounds": ["sm10"], "uminds": ["sm11"], "unleashed": ["hgss2"],
    "vvoltage": ["swsh4"], "wflare": ["sv10.5w"], "xy": ["xy1"],
}
# wrong set names in the 0.x catalog (the lang files already had the right ones)
LEGACY_NAME_FIX = {"pflames": "Phantasmal Flames", "mew151": "151", "silvertempest": "Silver Tempest"}
# set codes that would clash with a legacy set's code (TCGdex "TR" for Team Rocket Returns = legacy trocket's)
CODE_FIX = {"ex7": "TRR"}
# new subsets folded into their parent (same packs in real life): subset -> parent TCGdex id
FOLD = {"swsh4.5sv": "swsh4.5"}
# TCGdex sets never added: Pocket (from the Pocket db instead) and sets TCGdex lists without any card
SKIP_SERIES = {"tcgp"}
REMOVED_SETS = {"gapex", "misland", "mrising", "cblaze"}  # CardCatalog.REMOVED_SETS: never reuse

# ---------------------------------------------------------------------------------------------- series
SERIE_TO_SERIES = {"base": "wotc", "gym": "wotc", "neo": "wotc", "lc": "wotc", "ecard": "ecard", "ex": "ex",
                   "pop": "pop", "tk": "kits", "dp": "dp", "pl": "pt", "hgss": "hgss", "col": "col", "bw": "bw",
                   "mc": "mcd", "xy": "xy", "sm": "sm", "swsh": "swsh", "sv": "sv", "me": "me", "misc": "other",
                   "tcgp": "pocket"}
SET_SERIES = {  # per-set overrides
    "basep": "promo", "np": "promo", "dpp": "promo", "hgssp": "promo", "bwp": "promo", "xyp": "promo", "smp": "promo",
    "swshp": "promo", "svp": "promo", "mep": "promo", "miscp": "promo", "sp": "promo", "bog": "promo", "wp": "promo",
    "mfb": "kits", "fut2020": "other", "ex5.5": "other", "jumbo": "other",
}
SERIES_ORDER = ["wotc", "ecard", "ex", "dp", "pt", "hgss", "col", "bw", "xy", "sm", "swsh", "sv", "me", "promo", "mcd",
                "pop", "kits", "pocket", "other"]

# ---------------------------------------------------------------------------------------------- rarities
POCKET_RARITY = {"C": "pocket_diamond_1", "U": "pocket_diamond_2", "R": "pocket_diamond_3", "RR": "pocket_diamond_4",
                 "AR": "pocket_star_1", "SR": "pocket_star_2", "SAR": "pocket_star_2", "IM": "pocket_star_3",
                 "S": "pocket_shiny_1", "SSR": "pocket_shiny_2", "UR": "pocket_crown",
                 "AN": "pocket_crown"}  # Anomaly (3 SP1 Mew): no own key in the contract -> crown (closest)
# TCGdex rarity string (lowercased) -> rarity key; None = decided by rarity_key() from the card itself
TCGDEX_RARITY = {
    "common": "common", "uncommon": "uncommon", "rare": None, "holo rare": None, "rare holo": None,
    "promo": "promo", "none": None,
    "holo rare v": "rare_holo_v", "holo rare vmax": "rare_holo_vmax", "holo rare vstar": "rare_holo_vstar",
    "rare holo lv.x": "lv_x", "rare prime": "prime", "legend": "legend", "rare prism star": "prism_star",
    "double rare": "double_rare", "ultra rare": None, "illustration rare": "illustration_rare",
    "special illustration rare": "special_illustration_rare", "hyper rare": "hyper_rare", "secret rare": None,
    "shiny rare": None, "shiny rare v": "shiny_rare_v", "shiny rare vmax": "shiny_rare_vmax",
    "shiny ultra rare": "shiny_ultra_rare", "ace spec rare": None, "radiant rare": "radiant_rare",
    "amazing rare": "amazing_rare", "full art trainer": "ultra_rare", "classic collection": "classic_collection",
    "black white rare": "black_white_rare", "mega hyper rare": "mega_hyper_rare", "mega attack rare": "mega_attack_rare",
    "rare holo star": "gold_star", "rare shining": "shining", "rare holo crystal": "crystal", "crystal": "crystal",
    "rare break": "rare_break", "rare shiny": None, "rare shiny gx": "shiny_rare_gx", "rare rainbow": "rainbow_rare",
    "rare holo gx": "rare_holo_gx", "rare holo ex": "rare_holo_ex", "rare holo v": "rare_holo_v",
    "rare holo vmax": "rare_holo_vmax", "rare holo vstar": "rare_holo_vstar", "trainer gallery rare holo": "trainer_gallery",
    "pikachu rare": "pikachu_rare", "futuristic rare": "futuristic_rare", "rgb rare": "rgb_rare",
}
MECH = re.compile(r"(?:^|[\s-])(VMAX|VSTAR|V-UNION|V|GX|EX|ex|BREAK|LV\.X|◇|Prism Star|Radiant)(?:\s|$)")
MECH_KEY = {"VMAX": "rare_holo_vmax", "VSTAR": "rare_holo_vstar", "V-UNION": "rare_holo_v", "V": "rare_holo_v",
            "GX": "rare_holo_gx", "EX": "rare_holo_ex", "BREAK": "rare_break", "LV.X": "lv_x", "◇": "prism_star",
            "Prism Star": "prism_star", "Radiant": "radiant_rare"}

# ---------------------------------------------------------------------------------------------- generated art
TYPE_LETTER = {"grass": "G", "fire": "R", "water": "W", "lightning": "L", "psychic": "P", "fighting": "F",
               "darkness": "D", "dark": "D", "metal": "M", "colorless": "C", "fairy": "Y", "dragon": "N"}
ENERGY_WORD = [("Grass", "G"), ("Fire", "R"), ("Water", "W"), ("Lightning", "L"), ("Psychic", "P"),
               ("Fighting", "F"), ("Darkness", "D"), ("Dark", "D"), ("Metal", "M"), ("Fairy", "Y"), ("Dragon", "N")]
TRAINER_LETTER = {"supporter": "S", "item": "I", "tool": "T", "pokémon tool": "T", "pokemon tool": "T",
                  "technical machine": "T", "stadium": "A", "fossil": "I", "rocket's secret machine": "I",
                  "goldenrod game corner": "I"}

# ---------------------------------------------------------------------------------------------- sealed products
PRODUCT_RULES = [  # first match wins; None = not a product we track
    (re.compile(r"\bCase\b|\bDisplay\b|Code Card|\[Set of \d|Art Bundle|Bundle of|Jumbo|Binder|Portfolio|Sleeves|"
                r"Deck Box|Playmat|Card Sleeve|Pin\b|Coin\b|Dice\b|Figure|Plush", re.I), None),
    (re.compile(r"Pok[eé]mon Center Elite Trainer Box", re.I), "pc_etb"),
    (re.compile(r"Elite Trainer Box", re.I), "etb"),
    (re.compile(r"Half Booster Box", re.I), "half_box"),
    (re.compile(r"Booster Box", re.I), "booster_box"),
    (re.compile(r"Booster Bundle", re.I), "booster_bundle"),
    (re.compile(r"Build (&|and) Battle", re.I), "build_battle"),
    (re.compile(r"Sleeved Booster", re.I), "sleeved_pack"),
    (re.compile(r"Checklane", re.I), "checklane"),
    (re.compile(r"3[- ]Pack Blister|Three Pack Blister|3 Booster Blister", re.I), "blister_3"),
    (re.compile(r"Blister", re.I), "blister_1"),
    (re.compile(r"Mini Tin", re.I), "mini_tin"),
    (re.compile(r"\bTins?\b", re.I), "tin"),
    (re.compile(r"Ultra[- ]Premium Collection", re.I), "upc"),
    (re.compile(r"Super[- ]Premium Collection|Special Premium Collection", re.I), "spc"),
    (re.compile(r"Premium Collection", re.I), "premium_collection"),
    (re.compile(r"Advent|Holiday Calendar", re.I), "calendar"),
    (re.compile(r"Theme Deck|Battle Deck|Trainer Kit|Starter|League Battle|\bDeck\b", re.I), "deck"),
    (re.compile(r"Collection|\bBox\b", re.I), "collection"),
    (re.compile(r"Booster Pack|Booster$|\bPack\b", re.I), "booster_pack"),
]
PRODUCT_ORDER = ["booster_pack", "sleeved_pack", "blister_1", "blister_3", "checklane", "booster_bundle", "half_box",
                 "booster_box", "etb", "pc_etb", "build_battle", "mini_tin", "tin", "collection", "premium_collection",
                 "spc", "upc", "calendar", "deck"]


def norm_name(s):
    s = unicodedata.normalize("NFKD", s or "").encode("ascii", "ignore").decode().lower()
    s = s.replace("’", "'").replace("imposter", "impostor")
    s = re.sub(r"\bmega\b", "m", s)
    s = re.sub(r"\b(promo|etb|upc|dck|bs|tr|pokemon|tag team)\b", "", s)
    return re.sub(r"[^a-z0-9]", "", s)


def names_compatible(a, b):
    a, b = norm_name(a), norm_name(b)
    if not a or not b:
        return False
    if a == b or (min(len(a), len(b)) >= 4 and (a in b or b in a)):
        return True
    return sorted(a) == sorted(b)  # "Tsareena Radiant" / "Radiant Tsareena"


def num_key(n):
    """'001' -> '1', 'TG05' -> 'TG5', 'R/RGB' -> 'R', '88a' -> '88A'; anything else upper-cased."""
    n = (n or "").strip().upper().replace(" ", "").split("/")[0]
    m = re.match(r"^([A-Z]*)0*(\d+)([A-Z]?)$", n)
    return (m.group(1) + m.group(2) + m.group(3)) if m else n


def sanitize_id(s):
    return re.sub(r"[^a-z0-9_]", "", s.lower())


def leaf_of(local_id, used):
    local_id = {"!": "exclamation", "?": "question", "%21": "exclamation", "%3F": "question"}.get(local_id, local_id)  # Unown ! / ? (exu)
    base = re.sub(r"[^a-z0-9_]", "_", (local_id or "x").lower()).strip("_") or "x"
    leaf, i = base, 2
    while leaf in used:
        leaf, i = f"{base}_{i}", i + 1
    used.add(leaf)
    return leaf


def printed_no(local_id):
    local_id = urllib.parse.unquote(local_id or "")  # TCGdex stores Unown "?" as "%3F"
    return str(int(local_id)) if re.fullmatch(r"\d+", local_id or "") else (local_id or "")


def valid_rarity_keys():
    text = RARITY_JAVA.read_text(encoding="utf-8")
    return set(re.findall(r'^\s+[A-Z0-9_]+\("([a-z0-9_]+)",\s*Family\.', text, re.M))


def holo_pattern(year):
    if year <= 1999:
        return "starlight"
    if year <= 2011:
        return "cosmos"
    if year <= 2013:
        return "tinsel"
    if year <= 2016:
        return "sheen"
    if year <= 2019:
        return "water_web"
    if year <= 2022:
        return "line"
    return "mirage"


# ---------------------------------------------------------------------------------------------- rarity mapping
UNMAPPED = collections.Counter()
MAPPING_USED = collections.defaultdict(collections.Counter)


BW_ACE_SPEC = {"Computer Search", "Crystal Edge", "Crystal Wall", "Gold Potion", "Dowsing Machine", "Scramble Switch",
               "Victory Piece", "Life Dew", "Rock Guard", "G Booster", "G Scope", "G Spirit", "Master Ball"}


def rarity_key(card, set_official, year, series, first_num):
    """(rarity key, secret, art) of a TCGdex card. TCGdex rarities are coarse for old sets ("Rare" for Gold Star,
    Shining, Pokemon-ex...), so the name, year and variants refine them. first_num: name -> lowest number in the set
    (a later card with the same name and "Ultra Rare" is its full-art version)."""
    raw = card.get("rarity") or "None"
    r = raw.lower()
    name = card.get("name", "")
    variants = card.get("variants") or {}
    mm = MECH.findall(name)
    mech = mm[-1] if mm else None
    local = card.get("localId", "")
    num = int(local) if local.isdigit() else None
    secret = bool(num and set_official and num > set_official)
    art = None
    gold_star = bool(re.search(r"(☆|\bStar)$", name)) and 2004 <= year <= 2010
    shining = name.startswith("Shining ")
    if r == "promo" or (r == "none" and series in ("promo", "mcd", "other")):
        key = "promo"
    elif r == "none":
        key = "common"  # trainer kits, starter sets, Rumble: no rarity symbol
    elif r in TCGDEX_RARITY and TCGDEX_RARITY[r] is not None:
        key = TCGDEX_RARITY[r]
        if key == "ultra_rare":
            art = "full_art"
    elif gold_star:
        key = "gold_star"
    elif shining:
        key = "shining"
    elif re.search(r"\bLV\.X\b", name):
        key = "lv_x"
    elif name in BW_ACE_SPEC and 2012 <= year <= 2013 and r != "uncommon":
        key = "ace_spec_bw"
    elif r in ("rare", "holo rare", "rare holo"):
        if mech in ("ex", "EX") and year < 2011:
            key = "pokemon_ex"
        elif mech in MECH_KEY and year >= 2011:
            key = MECH_KEY[mech]
        elif r == "rare" and variants.get("holo") and not variants.get("normal"):
            key = "holo_rare"
        else:
            key = "rare" if r == "rare" else "holo_rare"
    elif r == "ultra rare":
        if year >= 2023 or secret:
            key = "ultra_rare"
        elif mech in ("ex", "EX") and year < 2011:
            key = "pokemon_ex"
        elif mech in MECH_KEY and not (num and ((first_num.get(name, num) < num and num > 0.75 * (set_official or 0))
                                                or num >= first_num.get("", 10 ** 6))):
            key = MECH_KEY[mech]  # the regular GX / EX / BREAK card (SM and XY call it "Ultra Rare")
        else:
            key = "ultra_rare"
        if key == "ultra_rare" and year < 2023:
            art = "full_art"
    elif r == "secret rare":
        secret = True
        key = "rainbow_rare" if mech in ("GX", "V", "VMAX", "VSTAR") and 2017 <= year < 2023 else "secret_rare"
        art = "gold" if key == "secret_rare" and year >= 2017 else None
    elif r in ("shiny rare", "rare shiny"):
        key = ("shiny_rare_gx" if mech == "GX" else "shiny_rare_v" if mech == "V" else
               "shiny_rare_vmax" if mech == "VMAX" else "shiny_rare")
    elif r == "ace spec rare":
        key = "ace_spec" if year >= 2023 else "ace_spec_bw"
    else:
        UNMAPPED[raw] += 1
        key = "unknown"
    MAPPING_USED[raw][key] += 1
    return key, secret, art


def first_numbers(card_list, cards, official):
    """name -> lowest number in the set; key "" = where the full-art block starts (the first "Ultra Rare" card that
    repeats an earlier name: every later "Ultra Rare" of the set is a full art too)."""
    out = {}
    for c in card_list:
        lid = c.get("localId", "")
        if lid.isdigit():
            out[c["name"]] = min(out.get(c["name"], 10 ** 6), int(lid))
    for c in card_list:
        lid = c.get("localId", "")
        full = cards.get(c["id"]) or {}
        if lid.isdigit() and (full.get("rarity") or "").lower() == "ultra rare" and out.get(c["name"], 10 ** 6) < int(lid) \
                and int(lid) > 0.75 * (official or 0):  # full arts sit at the end (xy8 has two regular Mewtwo EX)
            out[""] = min(out.get("", 10 ** 6), int(lid))
    return out


def art_code_tcgdex(card):
    cat = (card.get("category") or "").lower()
    name = card.get("name") or ""
    if cat == "pokemon":
        types = card.get("types") or []
        t = TYPE_LETTER.get(types[0].lower(), "C") if types else "C"
        hp = card.get("hp")
        return "P" + t + (str(hp) if hp else "")
    if cat == "energy":
        for w, t in ENERGY_WORD:
            if re.search(rf"\b{w}\b", name):
                return "E" + t
        return "EC"
    if cat == "trainer":
        tt = (card.get("trainerType") or "").lower()
        if tt in TRAINER_LETTER:
            return TRAINER_LETTER[tt]
        if re.search(r"('s\b|\bProfessor\b|\bBoss\b|\bResearch\b|\bOrders\b)", name):
            return "S"
        return "I"
    return "X"


def art_code_pocket(extra):
    if not extra:
        return "X"
    kind = (extra.get("type") or "").lower()
    if kind == "pokemon":
        t = TYPE_LETTER.get((extra.get("element") or "colorless").lower(), "C")
        hp = extra.get("health")
        return "P" + t + (str(hp) if hp else "")
    return TRAINER_LETTER.get(kind, "I")


def pocket_fallback_art(name, p_extra_by_name, td_art_by_name):
    """Art code of a Pocket card missing from cards.extra.json (newest sets): same name in older Pocket sets, then the
    base species there (type only), then the same name in the physical TCG (trainer kind / Pokemon type)."""
    if name in p_extra_by_name:
        return art_code_pocket(p_extra_by_name[name])
    base = re.sub(r"^(Mega|Alolan|Galarian|Hisuian|Paldean)\s+|\s+(ex|EX)$", "", name).strip()
    base = re.sub(r"^(Mega|Alolan|Galarian|Hisuian|Paldean)\s+", "", base).strip()
    if base in p_extra_by_name and (p_extra_by_name[base].get("type") or "").lower() == "pokemon":
        return art_code_pocket(p_extra_by_name[base])[:2]
    for n in (name, base):
        code = td_art_by_name.get(n)
        if code:
            return code[:2] if code.startswith("P") else code
    if re.search(r"\b(Temple|Stadium|Tower|Town|City|Ruins|Island|Forest|Mountain|Lake|Cave|Gym|Lab)\b", name):
        return "A"
    if re.search(r"\b(Feather|Ball|Potion|Candy|Fossil|Bomb|Stone|Berry|Scroll|Orb|Plate)\b", name):
        return "I"
    return "PC"


# ---------------------------------------------------------------------------------------------- tcgplayer index
def tcgplayer_index(fx):
    groups = {g["groupId"]: g for g in fx.get("groups")}
    pid_group, sealed = {}, collections.defaultdict(list)
    for gid in groups:
        for p in fx.get(f"{gid}/products"):
            pid_group[p["productId"]] = gid
            if not any(e["name"] == "Number" for e in p.get("extendedData", [])):
                sealed[gid].append(p["name"])
    return groups, pid_group, sealed


# TCGplayer group of new sets whose TCGdex cards carry no tcgplayer productId and whose name does not match
GROUP_FALLBACK = {"dpp": [1421], "bwp": [1407], "xyp": [1451], "tk-xy-n": [1532], "tk-xy-sy": [1532],
                  "tk-xy-b": [1533], "tk-xy-w": [1533], "tk-xy-latia": [1536], "tk-xy-latio": [1536],
                  "tk-xy-p": [1796], "tk-xy-su": [1796]}


def _group_norm(s):
    s = s.lower().replace("&", "and").replace("pokémon", "pokemon")
    s = re.sub(r"^(xy|sm|swsh|sv|me|bw|dp|hgss|ex|pl)\d*[a-z]?\s*[-:]\s*", "", s)
    s = re.sub(r"^ex\s+", "", s)
    return re.sub(r"[^a-z0-9]", "", s)


def group_by_name(td_id, s, groups):
    """TCGplayer group of a set by name (then unique abbreviation) when no card has a tcgplayer productId."""
    if td_id in GROUP_FALLBACK:
        return GROUP_FALLBACK[td_id]
    by_name = [g for g, info in groups.items() if _group_norm(info["name"]) == _group_norm(s["name"])]
    if len(by_name) == 1:
        return by_name
    by_abbr = [g for g, info in groups.items() if (info.get("abbreviation") or "").lower() == s["code"].lower()]
    return by_abbr if len(by_abbr) == 1 else []


def classify_product(name):
    for rx, kind in PRODUCT_RULES:
        if rx.search(name):
            return kind
    return None


# 1.6.0: main sets whose English booster boxes TCGplayer does not list (verified: these were sold in 36-pack boxes)
KNOWN_BOXES = {"expedition", "aquapolis", "sridge", "ndiscovery"}


def products_of(gids, sealed, series, set_id=None):
    """Sealed SKUs that really exist for a set (best effort, for Phase 3): promos have none, McDonald's / POP sell small
    packs, trainer kits are decks; everything else from the TCGplayer sealed products of the set's groups."""
    if series in ("promo", "other"):
        return []
    if series in ("mcd", "pop"):
        return ["booster_pack"]
    if series == "kits":
        return ["deck"]
    kinds = set()
    for gid in gids:
        for n in sealed.get(gid, []):
            k = classify_product(n)
            if k:
                kinds.add(k)
    if set_id in KNOWN_BOXES:
        kinds.add("booster_box")
    if not kinds or "booster_box" in kinds or "half_box" in kinds:
        kinds.add("booster_pack")  # a box implies its packs (TCGplayer often lists only the box for old sets)
    return [k for k in PRODUCT_ORDER if k in kinds]


# ---------------------------------------------------------------------------------------------- main
def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--refresh", action="store_true", help="download the set lists again")
    ap.add_argument("--no-lang", action="store_true", help="do not touch the lang files")
    args = ap.parse_args()

    old = json.loads(CATALOG.read_text(encoding="utf-8"))
    old_sets = old["sets"]
    if not GOLDEN.exists():  # first run: freeze the 0.x/1.x ids
        ids = sorted(f"{s}/{leaf}" for s, info in old_sets.items() if s in LEGACY for leaf in info["cards"])
        GOLDEN.write_text("\n".join(ids) + "\n", encoding="utf-8")
    golden = [x for x in GOLDEN.read_text(encoding="utf-8").split("\n") if x]
    golden_set = set(golden)
    assert len(golden) == 11767, f"golden list has {len(golden)} ids, expected 11767"
    assert set(LEGACY) == {g.split("/")[0] for g in golden}, "LEGACY table must cover exactly the 68 legacy sets"

    rkeys = valid_rarity_keys()
    fx = tcgcsv.Fetcher(str(ROOT / "tools/cache/tcgcsv"))
    groups, pid_group, sealed = tcgplayer_index(fx)

    td_sets = tcgdex.sets(refresh=args.refresh)
    td_detail = {s["id"]: tcgdex.set_detail(s["id"], refresh=args.refresh) for s in td_sets}
    td_es = tcgdex.many(lambda i: tcgdex.set_detail(i, lang="es", refresh=args.refresh), list(td_detail), "es sets")
    want_cards = [c["id"] for sid, d in td_detail.items() if d and d.get("serie", {}).get("id") not in SKIP_SERIES
                  for c in d.get("cards", [])]
    cards = tcgdex.many(tcgdex.card, want_cards, "cards")
    missing = [k for k, v in cards.items() if not v]
    assert not missing, f"{len(missing)} TCGdex cards could not be downloaded, e.g. {missing[:5]}"
    firsts = {tid: first_numbers(d.get("cards", []), cards, d["cardCount"].get("official"))
              for tid, d in td_detail.items() if d}

    es_card_index = {}
    for sid, d in td_es.items():
        for c in (d or {}).get("cards", []):
            es_card_index[(sid, c.get("localId"))] = c.get("name")

    def series_of(td_id):
        d = td_detail[td_id]
        return SET_SERIES.get(td_id) or SERIE_TO_SERIES.get(d.get("serie", {}).get("id"), "other")

    def year_of(td_id):
        return int((td_detail[td_id].get("releaseDate") or "2026")[:4])

    def groups_of_cards(card_ids):
        cnt = collections.Counter()
        for cid in card_ids:
            c = cards.get(cid) or {}
            for v in c.get("variants_detailed") or []:
                pid = (v.get("thirdParty") or {}).get("tcgplayer")
                if pid in pid_group:
                    cnt[pid_group[pid]] += 1
                    break
        n = max(1, len(card_ids))
        return [g for g, k in cnt.most_common() if k >= 3 or k >= 0.1 * n]

    out_sets = {}
    new_cards = {}  # "set/leaf" -> dict(n, es, t, secret, art, code, year, rev)
    es_names = {"sets": {}, "cards": {}}
    per_set_report = []
    added_to_legacy = collections.Counter()
    legacy_only, legacy_added = {}, {}
    consumed = {t for v in LEGACY.values() for t in v}

    # ---------------- legacy sets
    for set_id, info in old_sets.items():
        if set_id not in LEGACY:
            continue
        s = dict(info)
        # only the golden (0.x) cards: cards added by an earlier run of this script are matched and added again
        s["cards"] = {leaf: c for leaf, c in info["cards"].items() if f"{set_id}/{leaf}" in golden_set}
        td_ids = LEGACY[set_id]
        main = td_ids[0]
        s["name"] = LEGACY_NAME_FIX.get(set_id, s["name"])
        s["series"] = series_of(main)
        s["release"] = td_detail[main].get("releaseDate", "")
        s["tcgdex"] = main
        s["products"] = products_of(s.get("tcg_groups", []), sealed, s["series"], set_id)
        if s["release"] > TODAY:
            s["hidden_until"] = s["release"]
        # match TCGdex cards to legacy cards: (number + name), then name, then number
        leg = [(leaf, c) for leaf, c in s["cards"].items()]
        used_leg, used_leaves = set(), set(s["cards"])

        def lkey(c):
            no = c.get("no", "")
            if set_id == "celebr25" and no.isdigit() and int(no) > 25:
                return f"CC{int(no) - 25}"
            if set_id == "ani30" and re.fullmatch(r"C\d+", no):
                return "C" + no[1:]
            return num_key(no)

        def tkey(tid, lid):
            if tid == "30th-c":
                return "C" + str(int(lid))
            k = num_key(lid)
            return re.sub(r"^CC0*", "CC", k)

        tcs = [(tid, c) for tid in td_ids for c in td_detail[tid].get("cards", [])]
        by_key = collections.defaultdict(list)
        for leaf, c in leg:
            by_key[lkey(c)].append(leaf)
        # a legacy "50" stands for TCGdex "50a" when TCGdex has 50a/50b and no plain 50
        tk_all = {tkey(t, c["localId"]) for t, c in tcs}
        for k in list(by_key):
            if k not in tk_all and k + "A" in tk_all:
                by_key[k + "A"] += by_key.pop(k)
        matched = {}
        for tid, c in tcs:  # pass 1: number + compatible name (or a legacy card without a name)
            for leaf in by_key.get(tkey(tid, c["localId"]), []):
                lc = s["cards"][leaf]
                if leaf not in used_leg and (not lc.get("n") or names_compatible(lc["n"], c["name"])):
                    matched[c["id"]] = leaf
                    used_leg.add(leaf)
                    break
        for fuzzy in (False, True):  # pass 2: same (then compatible) name elsewhere in the set (numbering shifted)
            for tid, c in tcs:
                if c["id"] in matched:
                    continue
                cand = [leaf for leaf, lc in leg if leaf not in used_leg and lc.get("n") and
                        (names_compatible(lc["n"], c["name"]) if fuzzy else norm_name(lc["n"]) == norm_name(c["name"]))]
                if cand and (not fuzzy or len(cand) == 1):
                    matched[c["id"]] = cand[0]
                    used_leg.add(cand[0])
        for tid, c in tcs:  # pass 3: same number, whatever the name
            if c["id"] in matched:
                continue
            for leaf in by_key.get(tkey(tid, c["localId"]), []):
                if leaf not in used_leg:
                    matched[c["id"]] = leaf
                    used_leg.add(leaf)
                    break
        for tid, c in tcs:  # whatever is left is missing from the legacy set: add it
            if c["id"] in matched:
                continue
            full = cards[c["id"]]
            leaf = leaf_of(("cc" if tid == "cel25cc" else "") + c["localId"], used_leaves)
            sec_off = td_detail[tid]["cardCount"].get("official")
            key, secret, art = rarity_key(full, sec_off, year_of(tid), s["series"], firsts[tid])
            s["cards"][leaf] = {"n": full["name"], "no": printed_no(c["localId"]), "t": key, "tex": False}
            new_cards[f"{set_id}/{leaf}"] = {"n": full["name"], "es": es_card_index.get((tid, c["localId"])),
                                             "t": key, "s": secret, "a": art, "code": s["code"],
                                             "no": printed_no(c["localId"]), "art": art_code_tcgdex(full),
                                             "reverse": bool((full.get("variants") or {}).get("reverse"))}
            added_to_legacy[set_id] += 1
        assert len(matched) + added_to_legacy[set_id] == len(tcs), set_id
        # 1.2.1: alias leaves (tools/fix_card_numbering.py) are not golden but players may own them: kept as they are
        for leaf, c in info["cards"].items():
            if c.get("alias") and leaf not in s["cards"]:
                s["cards"][leaf] = dict(c)
        out_sets[set_id] = s
        per_set_report.append((set_id, s, len(tcs), len(s["cards"]), added_to_legacy[set_id],
                               len(s["cards"]) - len(matched) - added_to_legacy[set_id]))
        legacy_only[set_id] = [f"{leaf} {lc.get('n')} ({lc.get('no')})" for leaf, lc in leg if leaf not in used_leg]
        legacy_added[set_id] = [f"{k.split('/')[1]} {c['n']} ({c['no']})" for k, c in new_cards.items() if k.startswith(set_id + "/")]

    # ---------------- new physical sets
    taken = set(out_sets) | REMOVED_SETS
    skipped_empty = []
    folded = collections.defaultdict(list)
    for sub, parent in FOLD.items():
        folded[parent].append(sub)
    td_order = sorted((s["id"] for s in td_sets), key=lambda i: (td_detail[i].get("releaseDate") or "", i))
    for td_id in td_order:
        d = td_detail[td_id]
        if td_id in consumed or td_id in FOLD or d.get("serie", {}).get("id") in SKIP_SERIES:
            continue
        if not d.get("cards"):
            skipped_empty.append(f"{td_id} ({d.get('name')}, TCGdex lists {d['cardCount'].get('total')} cards but no card entries)")
            continue
        set_id = sanitize_id(td_id)
        assert set_id and set_id not in taken, f"set id collision: {td_id} -> {set_id}"
        taken.add(set_id)
        series = series_of(td_id)
        year = year_of(td_id)
        code = (d.get("abbreviation") or {}).get("official") or d.get("tcgOnline") or td_id.upper()
        code = CODE_FIX.get(td_id) or re.sub(r"[^A-Za-z0-9-]", "", code.split(":")[0]) or td_id.upper()
        used = set()
        s = {"code": code, "name": d["name"], "pack": set_id, "pocket": False, "tcg_groups": [], "series": series,
             "release": d.get("releaseDate", ""), "tcgdex": td_id, "products": [], "cards": {}}
        members = [td_id] + folded.get(td_id, [])
        all_ids = []
        for tid in members:
            off = td_detail[tid]["cardCount"].get("official")
            for c in td_detail[tid]["cards"]:
                full = cards[c["id"]]
                prefix = "sv" if tid == "swsh4.5sv" and not c["localId"].lower().startswith("sv") else ""
                leaf = leaf_of(prefix + c["localId"], used)
                key, secret, art = rarity_key(full, off, year, series, firsts[tid])
                s["cards"][leaf] = {"n": full["name"], "no": printed_no(c["localId"]), "t": key, "tex": False}
                new_cards[f"{set_id}/{leaf}"] = {"n": full["name"], "es": es_card_index.get((tid, c["localId"])),
                                                 "t": key, "s": secret, "a": art, "code": code,
                                                 "no": printed_no(c["localId"]), "art": art_code_tcgdex(full),
                                                 "reverse": bool((full.get("variants") or {}).get("reverse"))}
                all_ids.append(c["id"])
        s["tcg_groups"] = groups_of_cards(all_ids) or group_by_name(td_id, s, groups)
        s["products"] = products_of(s["tcg_groups"][:1], sealed, series)  # main group only (others can be generic)
        if s["release"] > TODAY:
            s["hidden_until"] = s["release"]
        es_set = (td_es.get(td_id) or {}).get("name")
        es_names["sets"][set_id] = es_set or d["name"]
        out_sets[set_id] = s
        n_td = sum(len(td_detail[t]["cards"]) for t in members)
        assert len(s["cards"]) == n_td, f"{set_id}: {len(s['cards'])} cards vs TCGdex {n_td}"
        per_set_report.append((set_id, s, n_td, len(s["cards"]), len(s["cards"]), 0))

    # ---------------- Pocket
    td_art_by_name = {}
    for cid in want_cards:
        c = cards[cid]
        td_art_by_name.setdefault(c["name"], art_code_tcgdex(c))
    p_sets = tcgdex.pocket("sets.json")
    p_cards = tcgdex.pocket("cards.min.json")
    p_extra_list = tcgdex.pocket("cards.extra.json")
    p_extra = {(c["set"], c["number"]): c for c in p_extra_list}
    p_extra_by_name = {}
    for c in p_extra_list:  # newest sets (C2...) are not in cards.extra.json yet: reuse a same-name card
        p_extra_by_name.setdefault(c["name"], c)
    p_es = {(c["set"], c["number"]): c.get("name") for c in tcgdex.pocket("cards.es.json")}
    by_set = collections.defaultdict(list)
    for c in p_cards:
        by_set[c["set"]].append(c)
    pocket_list = sorted((x for v in p_sets.values() for x in v), key=lambda x: (x.get("releaseDate") or "", x["code"]))
    for ps in pocket_list:
        code = ps["code"]
        short = re.sub(r"^PROMO-", "P", code)  # PROMO-A -> PA
        set_id = "tcgp_" + sanitize_id(short)
        assert set_id not in taken, set_id
        taken.add(set_id)
        disp = re.sub(r"^PROMO-", "P-", code)
        s = {"code": disp, "name": ps["name"]["en"], "pack": set_id, "pocket": True, "tcg_groups": [], "series": "pocket",
             "release": ps.get("releaseDate") or "", "tcgdex": code,
             "products": [] if code.startswith("PROMO") else ["booster_pack"], "cards": {}}
        if s["release"] > TODAY:
            s["hidden_until"] = s["release"]
        used = set()
        for c in sorted(by_set[code], key=lambda c: (c["number"] < 0, abs(c["number"]))):
            n = c["number"]
            leaf = leaf_of(f"{n:03d}" if n >= 0 else f"an{-n}", used)
            no = str(n) if n >= 0 else f"AN{-n}"
            key = POCKET_RARITY.get(c["rarity"])
            if key is None:
                UNMAPPED["pocket:" + c["rarity"]] += 1
                key = "unknown"
            MAPPING_USED["pocket:" + c["rarity"]][key] += 1
            s["cards"][leaf] = {"n": c["name"], "no": no, "t": key, "tex": False}
            new_cards[f"{set_id}/{leaf}"] = {"n": c["name"], "es": p_es.get((code, n)), "t": key, "s": False, "a": None,
                                             "code": disp, "no": no, "art": art_code_pocket(p_extra.get((code, n))),
                                             "reverse": False, "pocket": True}
            if new_cards[f"{set_id}/{leaf}"]["art"] == "X":
                new_cards[f"{set_id}/{leaf}"]["art"] = pocket_fallback_art(c["name"], p_extra_by_name, td_art_by_name)
        assert len(s["cards"]) == len(by_set[code]), set_id
        if ps.get("count"):
            assert ps["count"] == len(s["cards"]), f"{set_id}: {len(s['cards'])} vs Pocket db count {ps['count']}"
        es_names["sets"][set_id] = ps["name"].get("es") or ps["name"]["en"]
        out_sets[set_id] = s
        per_set_report.append((set_id, s, len(by_set[code]), len(s["cards"]), len(s["cards"]), 0))

    # ---------------- 1.2.1: legacy sets whose 0.x numbering was wrong (porder, rskies): real names / numbers / rarities
    fix_card_numbering.apply(out_sets)

    # ---------------- asserts
    all_ids = {f"{s}/{leaf}" for s, info in out_sets.items() for leaf in info["cards"]}
    lost = [g for g in golden if g not in all_ids]
    assert not lost, f"legacy ids lost: {lost[:10]}"
    assert sum(len(i["cards"]) for i in out_sets.values()) == len(all_ids), "duplicate leaves"
    for sid, info in out_sets.items():
        assert re.fullmatch(r"[a-z0-9_]+", sid), sid
        assert sid not in REMOVED_SETS, sid
        assert info["series"] in SERIES_ORDER, (sid, info["series"])
        for leaf, c in info["cards"].items():
            assert re.fullmatch(r"[a-z0-9_.-]+", leaf), (sid, leaf)
            t = c.get("t")
            assert t is None or t in rkeys, f"{sid}/{leaf}: rarity {t!r} is not a Rarity key"
            if f"{sid}/{leaf}" in new_cards:
                assert t is not None, f"{sid}/{leaf}: no rarity"
    assert not UNMAPPED, f"unmapped rarities (add them to TCGDEX_RARITY / POCKET_RARITY): {dict(UNMAPPED)}"

    # ---------------- write catalog
    CATALOG.write_text(json.dumps({"source": "API 1.0 (tools/gen_catalog_v2.py): TCGdex (api.tcgdex.net, MIT) + "
                                             "flibustier/pokemon-tcg-pocket-database (MIT). Legacy ids from cobbletcg-1.7.0 "
                                             "(ScalperTCG, CC0). Data only, no assets.",
                                   "sets": out_sets}, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")

    # ---------------- rarity/cards.json (merge)
    rar = json.loads(RARITY.read_text(encoding="utf-8"))
    prune(rar["cards"], all_ids, out_sets)
    rev_sets = collections.defaultdict(bool)
    for k, c in new_cards.items():
        if c["reverse"]:
            rev_sets[k.split("/")[0]] = True
        e = {"r": c["t"]}  # cards of this generator: rewritten, but variant prices ("v", fetch_prices) are kept
        if c["s"]:
            e["s"] = 1
        if c["a"]:
            e["a"] = c["a"]
        if "v" in rar["cards"].get(k, {}):
            e["v"] = rar["cards"][k]["v"]
        rar["cards"][k] = e
    for sid, info in out_sets.items():
        if sid in LEGACY:
            continue
        year = int((info.get("release") or "2026")[:4])
        e = rar["sets"].get(sid, {})
        e.update({"year": year, "holo": holo_pattern(year), "code": info["code"]})
        e.setdefault("rev", ["reverse_holo"] if rev_sets[sid] else [])
        rar["sets"][sid] = e
    for k in all_ids:  # every catalog card has a valid rarity in rarity/cards.json
        assert rar["cards"].get(k, {}).get("r") in rkeys, f"{k}: rarity/cards.json r={rar['cards'].get(k)}"
    RARITY.write_text(json.dumps(rar, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")

    # ---------------- art.json (merge) + facts sidecar
    art = json.loads(ART.read_text(encoding="utf-8"))
    prune(art["cards"], all_ids, out_sets)
    facts = {}
    for k, c in new_cards.items():
        facts[k] = c["art"]
        art["cards"][k] = c["art"]
    ART.write_text(json.dumps(art, separators=(",", ":"), sort_keys=True) + "\n", encoding="utf-8")
    FACTS.write_text(json.dumps({"source": "API 1.0: art codes of cards added by tools/gen_catalog_v2.py "
                                           "(TCGdex category/types/HP, Pocket db element/health)",
                                 "cards": dict(sorted(facts.items()))}, separators=(",", ":")) + "\n", encoding="utf-8")

    # ---------------- Spanish names sidecar + lang merge
    for k, c in new_cards.items():
        if c.get("es") and c["es"] != c["n"]:
            es_names["cards"][k] = c["es"]
    ES_NAMES.write_text(json.dumps({"source": "API 1.0: Spanish names (TCGdex es, Pocket db cards.es.json) of the "
                                              "sets and cards added by tools/gen_catalog_v2.py",
                                    "sets": dict(sorted(es_names["sets"].items())),
                                    "cards": dict(sorted(es_names["cards"].items()))},
                                   ensure_ascii=False, separators=(",", ":")) + "\n", encoding="utf-8")
    lang_added = {}
    if not args.no_lang:
        lang_added = merge_lang(out_sets, new_cards, es_names)

    write_report(out_sets, per_set_report, added_to_legacy, skipped_empty, lang_added, legacy_only, legacy_added)
    print(REPORT.read_text(encoding="utf-8").split("\n\n")[0])


def prune(cards_map, all_ids, out_sets):
    """Drops "<set>/<leaf>" entries of catalog sets whose leaf is no longer in the catalog (left by an earlier run)."""
    for k in [k for k in cards_map if k.split("/")[0] in out_sets and k not in all_ids]:
        del cards_map[k]


PACKS = {0: ("Sobre de %s", "%s Booster Pack"), 1: ("Sobre abierto de %s", "Opened %s Pack"),
         2: ("Sobre abierto de %s (semi-dios)", "Opened %s Pack (Semi-God)"), 3: ("Sobre abierto de %s (dios)", "Opened %s Pack (God)")}


def merge_lang(out_sets, new_cards, es_names):
    """Adds the names of new sets, their packs and new cards; existing keys are never changed."""
    added = {}
    for f, lang in (("en_us.json", "en"), ("es_es.json", "es")):
        path = LANG / f
        j = json.loads(path.read_text(encoding="utf-8"))
        n0 = len(j)
        for k in list(j):  # card names of leaves no longer in the catalog (left by an earlier run)
            m = re.match(r"^item\.masterball\.([a-z0-9_]+)\.cards\.(.+)$", k)
            if m and m.group(1) in out_sets and m.group(2) not in out_sets[m.group(1)]["cards"]:
                del j[k]
        for sid, s in out_sets.items():
            set_name = s["name"] if lang == "en" else es_names["sets"].get(sid, s["name"])
            k = f"masterball.set.{sid}"
            if sid not in LEGACY:  # legacy set names stay as they are
                j[k] = set_name
            set_name = j[k]
            for tier, (es, en) in PACKS.items():
                leaf = ("sealed_" if tier == 0 else f"riped{tier + 1}_") + s["pack"]
                if sid not in LEGACY:
                    j[f"item.masterball.{sid}.{leaf}"] = (es if lang == "es" else en) % set_name
        for key, c in new_cards.items():
            sid, leaf = key.split("/")
            name = c["n"] if lang == "en" else (c.get("es") or c["n"])
            j[f"item.masterball.{sid}.cards.{leaf}"] = f"{name.strip()} ({c['code']} {c['no']})".replace("  ", " ")
        path.write_text(json.dumps(dict(sorted(j.items())), ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
        added[f] = len(j) - n0
    return added


def write_report(out_sets, per_set, added_to_legacy, skipped_empty, lang_added, legacy_only, legacy_added):
    by_series = collections.defaultdict(lambda: [0, 0])
    for sid, s in out_sets.items():
        by_series[s["series"]][0] += 1
        by_series[s["series"]][1] += len(s["cards"])
    total_cards = sum(len(s["cards"]) for s in out_sets.values())
    legacy_cards = sum(len(out_sets[s]["cards"]) for s in LEGACY)
    pocket_sets = [s for s in out_sets.values() if s["pocket"]]
    lines = [f"{len(out_sets)} sets, {total_cards} cards -> {CATALOG.relative_to(ROOT)} ({TODAY})",
             f"  legacy: {len(LEGACY)} sets, 11767 golden ids kept, +{sum(added_to_legacy.values())} cards added from TCGdex"
             f" ({legacy_cards} now)",
             f"  new physical: {len(out_sets) - len(LEGACY) - len(pocket_sets)} sets, "
             f"{total_cards - legacy_cards - sum(len(s['cards']) for s in pocket_sets)} cards",
             f"  pocket: {len(pocket_sets)} sets, {sum(len(s['cards']) for s in pocket_sets)} cards",
             f"  lang keys added: {lang_added}", "",
             "Totals per series (sets, cards):"]
    for k in SERIES_ORDER:
        if k in by_series:
            lines.append(f"  {k:7s} {by_series[k][0]:4d} {by_series[k][1]:6d}")
    lines += ["", "Cards added to legacy sets (TCGdex has them, the 0.x catalog did not):"]
    for sid, n in sorted(added_to_legacy.items()):
        lines.append(f"  {sid:20s} +{n}: " + "; ".join(legacy_added.get(sid, [])))
    lines += ["", "Legacy cards TCGdex does not list (kept as they are: ETB/UPC promos, stamped or 'a' variants...):"]
    for sid, l in sorted(legacy_only.items()):
        if l:
            lines.append(f"  {sid:20s} {len(l):3d}: " + "; ".join(l[:12]) + (" ..." if len(l) > 12 else ""))
    lines += ["", "TCGdex sets skipped (no card list in TCGdex en):"] + [f"  {x}" for x in skipped_empty]
    lines += ["", "Rarity mapping used (source string -> key: cards):"]
    for raw in sorted(MAPPING_USED, key=str.lower):
        lines.append(f"  {raw!r:34s} " + ", ".join(f"{k}: {n}" for k, n in MAPPING_USED[raw].most_common()))
    lines += ["", f"Unmapped rarity strings: {dict(UNMAPPED) or 'none'}", "",
              "Per set: id, series, code, release, tcgdex, source count, catalog count, added, legacy-only, products, groups"]
    for sid, s, n_src, n_cat, added, leg_only in per_set:
        lines.append(f"  {sid:20s} {s['series']:6s} {s['code']:7s} {s.get('release', ''):10s} {s.get('tcgdex', ''):10s} "
                     f"{n_src:4d} {n_cat:4d} +{added:<4d} {leg_only:3d}  {','.join(s.get('products', []))}  {s.get('tcg_groups')}"
                     + (f"  hidden_until={s['hidden_until']}" if s.get("hidden_until") else ""))
    REPORT.write_text("\n".join(lines) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()

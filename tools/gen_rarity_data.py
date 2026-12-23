#!/usr/bin/env python3
"""
Classifies each card into the MasterBall Traders Co. rarity system (dev.tcgshop.card.Rarity) from
tools/rarity_raw.json (tools/fetch_rarities.py: official TCGplayer rarity, printed number, price per variant).

Outputs:
  common/src/main/resources/data/tcgshop/tcgshop_rarity/cards.json
      {"cards": {"<set>/<leaf>": {"r": rarity key, "s": 1 if numbered Secret Rare, "a": art (full_art,
                 alternate_art, gold, texture), "v": {variant: USD}}},
       "sets":  {"<set>": {"year": 2023, "holo": foil pattern, "rev": [available reverse variants]}},
       "ratios": {variant: {family: real median of variant price / standard price}}}
  common/src/main/resources/data/tcgshop/tcgshop_prices/rarity_medians.json
      real medians (USD) per set and per new rarity, as a fallback for unpriced cards.

Usage: python tools/gen_rarity_data.py   (after fetch_rarities.py)
"""
import collections
import json
import re
import statistics
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RAW = ROOT / "tools/rarity_raw.json"
OUT = ROOT / "common/src/main/resources/data/masterball/rarity/cards.json"
MED = ROOT.parent / "tcgshop/common/src/main/resources/data/tcgshop/tcgshop_prices/rarity_medians.json"  # base mod
UNMATCHED = ROOT / "tools/rarity_unmatched.txt"

# Same table as dev.tcgshop.card.Rarity (key -> family).
FAMILY = {
    "common": "common", "uncommon": "common", "rare": "rare", "holo_rare": "rare", "promo": "rare",
    "classic_collection": "rare", "prime": "rare", "legend": "double_rare",
    "pokemon_ex": "double_rare", "lv_x": "double_rare", "rare_holo_ex": "double_rare", "rare_holo_gx": "double_rare",
    "rare_holo_v": "double_rare", "rare_holo_vmax": "double_rare", "rare_holo_vstar": "double_rare",
    "rare_break": "double_rare", "double_rare": "double_rare", "ace_spec_bw": "double_rare", "ace_spec": "double_rare",
    "prism_star": "double_rare", "radiant_rare": "ultra_rare", "amazing_rare": "ultra_rare",
    "ultra_rare": "ultra_rare", "trainer_gallery": "ultra_rare", "galarian_gallery": "ultra_rare",
    "shiny_rare": "ultra_rare", "shiny_rare_v": "ultra_rare", "shiny_rare_vmax": "ultra_rare",
    "shiny_rare_gx": "ultra_rare", "shiny_ultra_rare": "special_illustration_rare",
    "black_white_rare": "hyper_rare", "illustration_rare": "illustration_rare",
    "special_illustration_rare": "special_illustration_rare", "mega_attack_rare": "special_illustration_rare",
    "futuristic_rare": "special_illustration_rare", "rgb_rare": "hyper_rare", "pikachu_rare": "illustration_rare",
    "hyper_rare": "hyper_rare", "mega_hyper_rare": "hyper_rare", "rainbow_rare": "hyper_rare",
    "gold_star": "hyper_rare", "secret_rare": "hyper_rare", "unknown": "common",
}

DIRECT = {
    "Common": "common", "Uncommon": "uncommon", "Rare": "rare", "Holo Rare": "holo_rare",
    "Double Rare": "double_rare", "Illustration Rare": "illustration_rare",
    "Special Illustration Rare": "special_illustration_rare", "Hyper Rare": "hyper_rare",
    "Shiny Rare": "shiny_rare", "Shiny Ultra Rare": "shiny_ultra_rare", "ACE SPEC Rare": "ace_spec",
    "Black White Rare": "black_white_rare", "Mega Hyper Rare": "mega_hyper_rare", "Mega Attack Rare": "mega_attack_rare",
    "Radiant Rare": "radiant_rare", "Amazing Rare": "amazing_rare", "Prism Rare": "prism_star",
    "Promo": "promo", "Classic Collection": "classic_collection", "Rare BREAK": "rare_break",
    "Rare Ace": "ace_spec_bw", "Rare Prime": "prime", "LEGEND": "legend", "Rare Holo LV.X": "lv_x",
    "Rare Holo Star": "gold_star", "Rare Holo EX": "rare_holo_ex", "Rare Holo GX": "rare_holo_gx",
    "Rare Holo V": "rare_holo_v", "Rare Holo VMAX": "rare_holo_vmax", "Rare Holo VSTAR": "rare_holo_vstar",
    "Rare Rainbow": "rainbow_rare", "Rare Shiny GX": "shiny_rare_gx", "Shiny Holo Rare": "shiny_rare",
    "Trainer Gallery Rare Holo": "trainer_gallery", "Rare Secret": "secret_rare",
    "Pikachu Rare": "pikachu_rare", "Futuristic Rare": "futuristic_rare", "RGB Rare": "rgb_rare",
}

MECH = re.compile(r"\b(VMAX|VSTAR|V|GX|EX|ex|BREAK|LV\.X|Prism Star)\b")
MECH_KEY = {"VMAX": "rare_holo_vmax", "VSTAR": "rare_holo_vstar", "V": "rare_holo_v", "GX": "rare_holo_gx",
            "EX": "rare_holo_ex", "BREAK": "rare_break", "LV.X": "lv_x", "Prism Star": "prism_star"}

# Holo foil pattern per set (by era; Black Bolt / White Flare reuse Tinsel).
def holo_pattern(set_id, year):
    if set_id in ("baseset", "jungle", "fossil"):
        return "starlight"
    if set_id in ("bbolt", "wflare"):
        return "tinsel"
    if year <= 2011:
        return "cosmos"
    if year <= 2013:
        return "tinsel"
    if year <= 2016:
        return "sheen"
    if year <= 2019:
        return "water_web"
    if year <= 2022 or set_id == "czenith":
        return "line"
    return "mirage"

# In-game variant -> TCGplayer subtype with a real price.
VARIANT_SUB = {
    "reverse_holo": ["Reverse Holofoil", "Energy Symbol"],
    "poke_ball": ["Poke Ball"], "master_ball": ["Master Ball"], "love_ball": ["Love Ball"],
    "friend_ball": ["Friend Ball"], "quick_ball": ["Quick Ball"], "dusk_ball": ["Dusk Ball"],
    "first_edition": ["1st Edition Holofoil", "1st Edition", "Shadowless 1st Edition Holofoil", "Shadowless 1st Edition"],
    "shadowless": ["Shadowless Unlimited Holofoil", "Shadowless Unlimited"],
}
STANDARD_SUB = ["Normal", "Holofoil", "Unlimited Holofoil", "Unlimited"]
PREMIUM = {"first_edition", "shadowless", "master_ball", "poke_ball", "love_ball", "friend_ball", "quick_ball", "dusk_ball"}
MAX_RATIO = {"master_ball": 80.0, "first_edition": 40.0, "shadowless": 30.0}  # cap against absurd listings
DEFAULT_MAX_RATIO = 25.0


def parse_num(n):
    m = re.match(r"^([A-Z]*)0*(\d+)\s*/\s*([A-Z]*)0*(\d+)$", n or "")
    return (m.group(1), int(m.group(2)), int(m.group(4))) if m else None


# API 1.0: only the purged 0.8 Pocket ids (CardCatalog.REMOVED_SETS) are skipped. The new tcgp_* Pocket sets have no
# TCGplayer data (no rarity_raw entry): their rarities come from tools/gen_catalog_v2.py and are kept by the merge below.
POCKET_SETS = {"gapex", "misland", "mrising", "cblaze"}
POCKET_YEAR = {"gapex": 2024, "misland": 2024, "mrising": 2025, "cblaze": 2025}


def set_year(set_id, s):
    if s.get("published"):
        return int(s["published"][:4])
    return POCKET_YEAR.get(set_id, 2026)


def classify(short, e, sinfo, old):
    year = set_year(short.split("/")[0], sinfo)
    r = e.get("rarity", "")
    name = e.get("tcg_name") or e["cobble_name"]
    cob = e["cobble_name"]
    tags = " ".join(re.findall(r"\(([^)]*)\)", name))
    mech = MECH.findall(name)
    mech = mech[-1] if mech else None
    num = parse_num(e.get("number"))
    total = sinfo.get("printed_total") or 0
    secret = bool(num and not num[0] and total and num[1] > total)
    art = None
    if "Texture Full Art" in tags:
        art = "texture"
    elif "Alternate" in tags:
        art = "alternate_art"
    elif "Full Art" in tags:
        art = "full_art"

    if num and num[0] == "TG":
        return "trainer_gallery", secret, art
    if num and num[0] == "GG":
        return "galarian_gallery", secret, art
    if num and num[0] == "SV" and year <= 2019:
        return ("shiny_rare_gx" if mech == "GX" else "shiny_rare"), secret, art
    if r == "Classic Collection" or sinfo["code"] == "C25" and not r:
        return "classic_collection", False, None
    if re.search(r"L[Vv]\.X", name):
        return "lv_x", secret, art
    if "(Prime)" in name:
        return "prime", secret, art
    if re.search(r"LEGEND", name):
        return "legend", secret, art
    if re.search(r"(Star|☆)", name) and year < 2011 and r in ("Ultra Rare", "Secret Rare", "Rare Holo Star"):
        return "gold_star", secret, art
    if mech == "ex" and year < 2011 and r in ("Ultra Rare", "Holo Rare", "Rare"):
        return "pokemon_ex", secret, art
    if num and num[0] == "SV":
        return ("shiny_rare_vmax" if mech == "VMAX" else "shiny_rare_v" if mech == "V" else "shiny_rare"), secret, art
    if re.search(r"\bMAR\b", cob):
        return "mega_attack_rare", secret, art

    pre_sv = year < 2023 or sinfo["code"] == "CRZ"  # Crown Zenith (Jan 2023) is still Sword & Shield
    if r in ("Ultra Rare", "Secret Rare") and pre_sv or (r == "Secret Rare"):
        if r == "Secret Rare":
            if "Alternate Art Secret" in tags:
                return "secret_rare", True, "alternate_art"
            if mech in ("GX", "V", "VMAX", "VSTAR"):
                return "rainbow_rare", True, art
            return "secret_rare", True, art or ("gold" if year >= 2017 else None)
        if art:  # Full Art / Alternate Full Art / Texture
            return "ultra_rare", secret, art
        if mech in MECH_KEY:
            return MECH_KEY[mech], secret, art
        return "ultra_rare", secret, art
    if r in DIRECT:
        k = DIRECT[r]
        if k == "holo_rare" and mech in MECH_KEY:
            k = MECH_KEY[mech]
        return k, secret, art
    if r == "Ultra Rare":
        return "ultra_rare", secret, art

    # No TCGplayer product: cobbletcg name suffixes and, failing that, the old tags.
    if sinfo["code"] == "C25" or (sinfo["code"] == "30A" and str(e.get("no", "")).startswith("C")):
        return "classic_collection", False, None
    if e.get("promo") or re.search(r"\b(ETB|UPC|Promo)\b", cob):
        return "promo", False, None
    for suf, k in (("MHR", "mega_hyper_rare"), ("SIR", "special_illustration_rare"), ("IR", "illustration_rare"), ("UR", "ultra_rare"),
                   ("HR", "hyper_rare"), ("ACE", "ace_spec")):
        if re.search(rf"\b{suf}\b", cob):
            return k, False, None
    # without a product the printed number is unknown: never marked as numbered Secret Rare
    o = old.get(short)
    if o and o != "common" and year < 2011:
        return "holo_rare", False, None
    if o in ("ultra_rare", "illustration_rare", "special_illustration_rare", "hyper_rare") and year < 2023:
        return "ultra_rare", False, None  # full art from earlier eras (e.g. Mega Rayquaza EX Full Art)
    if mech == "ex":
        return ("double_rare" if year >= 2023 else "pokemon_ex"), False, None
    if mech in MECH_KEY:
        return MECH_KEY[mech], False, None
    if o and o != "common":
        return o, False, None
    return ("unknown" if not o else "common"), False, None


def main():
    raw = json.loads(RAW.read_text(encoding="utf-8"))
    sets = {k: s for k, s in raw["sets"].items() if k not in POCKET_SETS and not s.get("pocket")}  # Pocket: no TCGplayer
    cards = {k: e for k, e in raw["cards"].items() if k.split("/")[0] in sets}
    old = {k: e["tag"] for k, e in cards.items() if e.get("tag")}  # ScalperTCG tags, stored in the catalog
    out_cards, out_sets, unmatched = {}, {}, []
    ratio_samples = collections.defaultdict(lambda: collections.defaultdict(list))
    price_buckets = collections.defaultdict(list)

    for set_id, s in sets.items():
        year = set_year(set_id, s)
        out_sets[set_id] = {"year": year, "holo": holo_pattern(set_id, year), "code": s["code"]}

    rev_by_set = collections.defaultdict(collections.Counter)
    for short, e in sorted(cards.items()):
        set_id = short.split("/")[0]
        key, secret, art = classify(short, e, sets[set_id], old)
        if "rarity" not in e:
            unmatched.append(f"{short}\t{e['cobble_name']}\t-> {key}")
        fam = FAMILY[key]
        variants = e.get("variants", {})
        std = next((variants[s] for s in STANDARD_SUB if s in variants), None)
        v = {}
        for var, subs in VARIANT_SUB.items():
            price = next((variants[s] for s in subs if s in variants), None)
            if price is None:
                continue
            rev_by_set[set_id][var] += 1
            if std:
                ratio = price / std
                if var in PREMIUM and ratio < 1:  # inconsistent data (few sales): use the typical ratio
                    continue
                ratio = min(ratio, MAX_RATIO.get(var, DEFAULT_MAX_RATIO))
                price = round(std * ratio, 2)
                ratio_samples[var][fam].append(ratio)
            v[var] = price
        entry = {"r": key}
        if secret:
            entry["s"] = 1
        if art:
            entry["a"] = art
        if v:
            entry["v"] = v
        out_cards[short] = entry
        if std:
            price_buckets[(set_id, key)].append(std)
            price_buckets[("*", key)].append(std)

    for set_id, cnt in rev_by_set.items():
        out_sets[set_id]["rev"] = sorted(k for k in cnt if k not in ("first_edition", "shadowless"))
    ratios = {var: {fam: round(statistics.median(vals), 3) for fam, vals in fams.items() if len(vals) >= 3}
              for var, fams in ratio_samples.items()}

    # API 1.0: keep the entries this run did not produce (tcgp_* Pocket cards and any card without a rarity_raw entry,
    # written by tools/gen_catalog_v2.py), so a re-run never drops cards of the v2 catalog
    if OUT.exists():
        prev = json.loads(OUT.read_text(encoding="utf-8"))
        for k, e in prev.get("cards", {}).items():
            if k not in out_cards and k.split("/")[0] not in POCKET_SETS:
                out_cards[k] = e
        for k, e in prev.get("sets", {}).items():
            if k not in out_sets and k not in POCKET_SETS:
                out_sets[k] = e
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps({"source": "TCGplayer via tcgcsv.com (tools/fetch_rarities.py)",
                               "cards": out_cards, "sets": out_sets, "ratios": ratios},
                              ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
    medians = collections.defaultdict(dict)
    for (set_id, key), vals in price_buckets.items():
        if set_id == "*" or len(vals) >= 3:
            medians[set_id][key] = round(statistics.median(vals), 2)
    old_prices = ROOT.parent / "tcgshop/common/src/main/resources/data/tcgshop/tcgshop_prices/cards.json"
    if old_prices.exists():
        stale = json.loads(old_prices.read_text(encoding="utf-8")).get("rarity_median_usd", {})
        for set_id, keys in stale.items():
            for key in keys:
                if key not in medians.get(set_id, {}) and key in medians["*"]:
                    medians[set_id][key] = medians["*"][key]
    MED.write_text(json.dumps({"rarity_median_usd": dict(sorted(medians.items()))}, indent=1, ensure_ascii=False),
                   encoding="utf-8")
    UNMATCHED.write_text("\n".join(unmatched) + "\n", encoding="utf-8")

    cnt = collections.Counter(c["r"] for c in out_cards.values())
    print(f"{len(out_cards)} cards -> {OUT}")
    for k, n in cnt.most_common():
        print(f"  {n:5d}  {k}")
    print("Numbered Secret Rares:", sum(1 for c in out_cards.values() if c.get("s")))
    print("Variant ratios:", json.dumps(ratios))
    print(f"No TCGplayer product: {len(unmatched)} (see {UNMATCHED.name})")


if __name__ == "__main__":
    main()

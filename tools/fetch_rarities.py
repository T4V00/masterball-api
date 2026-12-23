#!/usr/bin/env python3
"""
Official rarities, official name and per-print-variant prices for MasterBall Traders Co.

Reads our catalog (data/masterball/cards/catalog.json, tools/gen_card_catalog.py) and matches each card
to its TCGplayer product via tcgcsv.com (public mirror, no key). For each product it stores:
  - "rarity":   TCGplayer's Rarity field as-is ("Holo Rare", "Special Illustration Rare"...)
  - "number":   the printed number ("244/198", "TG05/TG30", "SV107/SV122", "H30/H32")
  - "variants": market price per subtype ("Normal", "Holofoil", "Reverse Holofoil", "1st Edition Holofoil",
                "Poke Ball", "Master Ball", "Shadowless Unlimited Holofoil"...)
  - "tcg_name": product name (to detect ex/GX/V/Radiant/Full Art... and fix catalog names)

Matching, in order:
  1. printed number (with prefix: TG, GG, SV, H, SH, RT...) + similar name;
  2. name only, if unique and it agrees on being Secret Rare or not (numbered above the total);
  3. secret card whose catalog name doesn't match: the high-rarity version with that name
     (Wally Full Art from Roaring Skies) or, if none, the only product with that number (Perfect Order);
  4. unnamed cards: by position within the subset (Trainer Gallery, Galarian Gallery, Shiny Vault) or by number
     in the main set if the set's ids follow the printed numbering;
  5. promos (ETB, UPC, Promo, DCK): by name in the promo groups, the cheapest one.

Outputs:
  tools/rarity_raw.json                                            (for tools/gen_rarity_data.py)
  ../tcgshop/common/src/main/resources/data/tcgshop/tcgshop_prices/extra_cards.json  prices of cards missing (or wrong) in
                                                                   tcgshop_prices/cards.json; loaded afterwards

Usage:  python tools/fetch_rarities.py [--cache folder]
"""
import argparse
import collections
import json
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import tcgcsv as fp  # noqa: E402

ROOT = Path(__file__).resolve().parent.parent
CATALOG = ROOT / "common/src/main/resources/data/masterball/cards/catalog.json"
# prices belong to the base mod (MasterBall Traders Co.), which sits next to this one
OLD_PRICES = ROOT.parent / "tcgshop/common/src/main/resources/data/tcgshop/tcgshop_prices/cards.json"
EXTRA = ROOT.parent / "tcgshop/common/src/main/resources/data/tcgshop/tcgshop_prices/extra_cards.json"
RAW = ROOT / "tools/rarity_raw.json"
# Extra groups with other print runs of the same set (Base Set Shadowless has 1st Edition and Shadowless).
PRINT_GROUPS = {"BS": [1663]}
# API 1.0: the purged 0.8 Pocket ids (CardCatalog.REMOVED_SETS). The new tcgp_* sets ("pocket": true) are skipped
# because TCGplayer has no Pocket products; their rarities come from tools/gen_catalog_v2.py.
POCKET_SETS = {"gapex", "misland", "mrising", "cblaze"}
HIGH = {"Ultra Rare", "Secret Rare", "Special Illustration Rare", "Illustration Rare", "Hyper Rare", "Mega Hyper Rare",
        "Shiny Rare", "Shiny Ultra Rare", "Mega Attack Rare"}
PROMO_NO = re.compile(r"\b(ETB|UPC|DCK|Promo|PROMO)\b")


def ed(p):
    return {e["name"]: e["value"] for e in p.get("extendedData", [])}


def num_key(token):
    """'TG05/TG30' -> 'TG5'; '025/198' -> '25'; 'H30' -> 'H30'; 'ONE' -> 'ONE'; None if there is no number."""
    if not token:
        return None
    t = token.split("/")[0].strip().upper()
    m = re.match(r"^([A-Z]*)0*(\d+)$", t)
    if m:
        return m.group(1) + m.group(2)
    return t if t in ("ONE", "TWO") else None


def num_int(token):
    m = re.match(r"^[A-Za-z]*0*(\d+)", (token or "").split("/")[0].strip())
    return int(m.group(1)) if m else 0


def leaf_int(leaf):
    m = re.search(r"(\d+)$", leaf)
    return int(m.group(1)) if m else -1


def product_info(p, prices):
    e = ed(p)
    variants = {}
    for pr in prices.get(p["productId"], []):
        v = pr.get("marketPrice") or pr.get("lowPrice")
        if v:
            variants[pr.get("subTypeName") or "Normal"] = round(v, 2)
    return {"tcg_name": p["name"], "rarity": e.get("Rarity", ""), "number": e.get("Number", ""),
            "card_type": e.get("CardType", ""), "variants": variants, "group": p.get("groupId")}


def name_ok(base, product_name):
    pn = fp.norm(product_name)
    return bool(base) and (pn.startswith(base) or base.startswith(pn[:max(4, len(pn) - 2)]) or base in pn)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--cache")
    args = ap.parse_args()
    fx = fp.Fetcher(args.cache)
    catalog = json.loads(CATALOG.read_text(encoding="utf-8"))["sets"]
    groups = {g["groupId"]: g for g in fx.get("groups")}
    old_priced = set(json.loads(OLD_PRICES.read_text(encoding="utf-8")).get("cards_usd", {})) if OLD_PRICES.exists() else set()

    promo_index, promo_prices, promo_prod = collections.defaultdict(list), {}, {}
    for g in groups.values():
        if fp.PROMO_GROUP_NAME.search(g["name"]) and g["publishedOn"] >= "2019":
            for p in fx.get(f"{g['groupId']}/products"):
                promo_index[fp.norm(p["name"])].append(p["productId"])
                promo_prod[p["productId"]] = p
            for pr in fx.get(f"{g['groupId']}/prices"):
                promo_prices.setdefault(pr["productId"], []).append(pr)

    out, set_info, misses, extra_prices = {}, {}, [], {}
    for set_id, s in sorted(catalog.items()):
        if s.get("pocket") or set_id in POCKET_SETS:  # Pocket: no TCGplayer products
            continue
        code, gids = s["code"], s["tcg_groups"]
        info = {"code": code, "name": s["name"], "pocket": s.get("pocket", False), "tcg_group": "", "published": "",
                "printed_total": 0}
        set_info[set_id] = info
        if not gids:  # no TCGplayer group
            for leaf, c in s["cards"].items():
                out[f"{set_id}/{leaf}"] = {"cobble_name": c.get("n") or "", "code": code, "no": c["no"],
                                           "num": num_int(c["no"]), "promo": False, "tag": c.get("t")}
            continue
        main_gid = gids[0]
        g0 = groups.get(main_gid, {})
        info["tcg_group"], info["published"] = g0.get("name", ""), g0.get("publishedOn", "")[:10]
        prices, by_key, by_name, sub_by_idx = {}, collections.defaultdict(list), collections.defaultdict(list), {}
        total = 0
        for gid in gids:
            for pr in fx.get(f"{gid}/prices"):
                prices.setdefault(pr["productId"], []).append(pr)
            for p in fx.get(f"{gid}/products"):
                n = ed(p).get("Number")
                if not n:
                    continue
                k = num_key(n)
                if k:
                    by_key[k].append(p)
                    if gid != main_gid:
                        sub_by_idx.setdefault(num_int(n), []).append(p)
                by_name[fp.norm(p["name"])].append(p)
                t = re.match(r"^0*(\d+)/0*(\d+)$", n)
                if t and gid == main_gid:
                    total = max(total, int(t.group(2)))
        info["printed_total"] = total
        print_by_num = {}
        for gid in PRINT_GROUPS.get(code, []):
            pp = {}
            for pr in fx.get(f"{gid}/prices"):
                pp.setdefault(pr["productId"], []).append(pr)
            for p in fx.get(f"{gid}/products"):
                k = num_int(ed(p).get("Number", ""))
                if k:
                    print_by_num.setdefault(k, {}).update(product_info(p, pp)["variants"])

        cards = s["cards"]
        named = [(leaf, c) for leaf, c in cards.items() if c.get("n") and (num_key(c["no"]) or "").isdigit()]
        aligned = bool(named) and sum(1 for leaf, c in named if leaf_int(leaf) == int(num_key(c["no"]))) >= 0.95 * len(named)
        nolang = sorted(leaf_int(leaf) for leaf, c in cards.items() if c.get("nolang"))
        nolang_start = nolang[0] if nolang else 0

        for leaf, c in cards.items():
            short, cid = f"{set_id}/{leaf}", f"masterball:{set_id}/cards/{leaf}"
            name = c.get("n") or ""
            promo = bool(PROMO_NO.search(c["no"])) or bool(fp.PROMO_RE.search(name))
            key = num_key(c["no"])
            num = num_int(c["no"])
            secret_c = bool(total) and bool(key) and key.isdigit() and num > total
            base = fp.norm(fp.clean_name(fp.PROMO_RE.sub("", name)))
            hit, fixed = None, False
            if c.get("tcg"):  # exact product (catalog: TCG_EXACT)
                eg, enum_ = c["tcg"]
                ep = {}
                for pr in fx.get(f"{eg}/prices"):
                    ep.setdefault(pr["productId"], []).append(pr)
                cand = [p for p in fx.get(f"{eg}/products") if (ed(p).get("Number") or "").split("/")[0] == enum_.split("/")[0]
                        and (ed(p).get("Number") or "") .endswith(enum_.split("/")[-1])]
                cand = [p for p in cand if "Staff" not in p["name"]] or cand
                if cand:
                    hit, fixed = (cand[0], ep), True
                    promo = "Promo" in (ed(cand[0]).get("Rarity") or "")
            elif c.get("nolang"):
                idx = leaf_int(leaf)
                cand = sub_by_idx.get(idx - nolang_start + 1) if len(gids) > 1 else None
                if not cand and aligned:
                    cand = by_key.get(str(idx))
                if cand:
                    hit = (([p for p in cand if fp.product_price(prices, p["productId"])] or cand)[0], prices)
            elif promo:
                pids = [pid for k, pids in promo_index.items() if k.startswith(base) for pid in pids] if base else []
                priced = sorted((fp.product_price(promo_prices, pid) or 1e9, pid) for pid in pids)
                if priced:
                    hit = (promo_prod[priced[0][1]], promo_prices)
            else:
                for p in by_key.get(key, []) if key else []:
                    if name_ok(base, p["name"]):
                        if hit is None or fp.product_price(prices, p["productId"]):
                            hit = (p, prices)
                            if fp.product_price(prices, p["productId"]):
                                break
                if hit is None:
                    same = [p for k, ps in by_name.items() if k.startswith(base) for p in ps] if base else []
                    high = [p for p in same if ed(p).get("Rarity") in HIGH]
                    if len(same) == 1 and (not total or (num_int(ed(same[0]).get("Number")) > total) == secret_c):
                        hit = (same[0], prices)
                    elif secret_c and high:
                        hit, fixed = (max(high, key=lambda p: num_int(ed(p).get("Number"))), prices), True
                    elif secret_c and len(by_key.get(key, [])) == 1:
                        hit, fixed = (by_key[key][0], prices), True
            entry = {"cobble_name": name, "code": code, "no": c["no"], "num": num, "promo": promo, "tag": c.get("t")}
            if c.get("nolang"):
                entry["no_lang"] = True
            if fixed:
                entry["fixed"] = True  # catalog name doesn't match: use TCGplayer's
            if hit:
                entry.update(product_info(*hit))
                if not promo:  # patterned reverse (Poké Ball, Master Ball...): sibling products with the same number
                    root = re.sub(r"\s*\(.*$", "", hit[0]["name"]).strip()
                    for p in by_key.get(num_key(entry["number"]) or "", []):
                        m = re.match(re.escape(root) + r"\s*\(([^)]*(?:Ball|Pattern)[^)]*)\)", p["name"])
                        if m and p["productId"] != hit[0]["productId"]:
                            for sub, v in product_info(p, prices)["variants"].items():
                                entry["variants"][m.group(1).replace(" Pattern", "")] = v
                usd = fp.product_price(hit[1], hit[0]["productId"])
                if usd and (fixed or cid not in old_priced):
                    extra_prices[cid] = round(usd, 2)
            else:
                misses.append(short)
            if not promo and (key or "").isdigit() and num in print_by_num:
                for sub, v in print_by_num[num].items():
                    entry.setdefault("variants", {})["Shadowless " + sub] = v
            out[short] = entry

    RAW.write_text(json.dumps({"sets": set_info, "cards": out}, indent=1, ensure_ascii=False), encoding="utf-8")
    EXTRA.write_text(json.dumps({"source": "TCGplayer via tcgcsv.com (tools/fetch_rarities.py): cards with no price (or a "
                                           "mismatched price) in cards.json, including the new ScalperTCG 1.7.0 sets",
                                 "cards_usd": dict(sorted(extra_prices.items()))}, indent=1, ensure_ascii=False), encoding="utf-8")
    tcg_cards = sum(1 for k in out if not set_info[k.split("/")[0]]["pocket"])
    cnt = collections.Counter(e.get("rarity", "?") for e in out.values())
    print(f"{len(out)} cards ({tcg_cards} from the physical TCG), {tcg_cards - len(misses)} matched, {len(misses)} without product -> {RAW.name}")
    print(f"Extra prices: {len(extra_prices)} -> {EXTRA.name}")
    for k, v in cnt.most_common():
        print(f"  {v:5d}  {k}")


if __name__ == "__main__":
    main()

#!/usr/bin/env python3
"""API 2.0 art: writes common/src/main/resources/data/masterball/cards/art_sources.json, the ordered list of public CDN
URLs of the official image of every catalog card, booster pack (pack item) and sealed product.

art: the jar ships only this URL list; the client downloads (opt-in) and caches the images itself. No image is ever
shipped or re-hosted.

Steps (every HTTP status is cached in tools/cache/art_probe.json by probe_art.head, so reruns are cheap):
  1. cards: probe the exact candidates of probe_art.build_cards() in rounds until 2 answer 200 (or none is left);
  2. cards with no exact image: the "ref" card (same physical card in another catalog set) or, last, same-name TCGdex
     images = approximate art (listed in "approx");
  3. products: TCGplayer photos (2 verified when possible), sibling product photos (probe_art.SIBLINGS) when a product
     has none, the set logo as last resort (booster_pack always ends with it; it is also listed in "logos");
  4. tools/art_overrides.json merged last ("<set>/<leaf or product key>" -> list, entries "<host>:<path>" or full URLs);
  5. "gaps" documents what is still without any entry (ArtSourcesSelfTest allows exactly those).
art: cards matched by name only among several candidates, and stamped ETB / UPC / promo leaves that share the exact URL
list of another leaf of their set, are listed in "approx"; other same-list collisions are reported in the meta file.
Entries a probe saw as 403/404 are dropped; untested ones are kept as fallbacks; at most 3 per card, 4 per product.

Also writes tools/cache/art_sources_meta.json (how each entry was chosen) for tools/art_coverage.py.

Usage: python tools/gen_art_sources.py [--offline]
"""
import collections
import datetime
import json
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import probe_art as pa  # noqa: E402

ROOT = pa.ROOT
OUT = ROOT / "common/src/main/resources/data/masterball/cards/art_sources.json"
META = pa.CACHE / "art_sources_meta.json"
OVERRIDES = ROOT / "tools/art_overrides.json"
REFRESH = ROOT / "tools/fix_card_numbering.json"
MAX_CARD, MAX_PRODUCT, WANT = 3, 4, 2
DEAD = (403, 404, 410)


def ok(url):
    return pa.status.get(url) == 200


def dead(url):
    return pa.status.get(url) in DEAD


def probe_rounds(chains, want=WANT):
    """chains: key -> [(src, url)]. Probes position by position until `want` entries of a key answered 200."""
    depth = max((len(c) for c in chains.values()), default=0)
    # art: the first `want` positions are probed together (they are needed anyway and sit on different hosts, so the
    # per-host pause does not serialize them), then one position per round
    for i in range(want - 1, depth):
        lo = 0 if i == want - 1 else i
        urls = [u for c in chains.values() if sum(1 for _, u in c[:lo] if ok(u)) < want for _, u in c[lo:i + 1]]
        if urls:
            print(f"  round {i + 1}: {len(urls)} urls ({sum(1 for u in urls if u not in pa.status)} new)", flush=True)
            pa.head_many(urls)


def pick(chain, limit, want=WANT):
    """Verified entries first (chain order, at most `want`... then more verified), untested fallbacks after."""
    good = [(s, u) for s, u in chain if ok(u)]
    rest = [(s, u) for s, u in chain if not ok(u) and not dead(u)]
    return (good + rest)[:limit], good


def main():
    t0 = datetime.datetime.now()
    cards, cmeta, unjoined = pa.build_cards()
    print(f"cards: {len(cards)}, no exact candidate: {sum(1 for c in cards.values() if not c)}", flush=True)
    probe_rounds(cards)

    out_cards = collections.defaultdict(dict)
    approx, meta_cards = [], {}
    for key, chain in cards.items():
        lst, good = pick(chain, MAX_CARD)
        if good:
            out_cards[key] = lst
            meta_cards[key] = {"src": good[0][0], "verified": len(good), "entries": len(lst)}
    # ref: exact art of the same card in another set
    for key, m in cmeta.items():
        if key in out_cards or "ref" not in m:
            continue
        ref = out_cards.get(m["ref"])
        if ref:
            out_cards[key] = list(ref)
            meta_cards[key] = {"src": "ref", "ref": m["ref"], "verified": sum(1 for _, u in ref if ok(u)), "entries": len(ref)}
    # aliases (approximate) for the rest
    idx = pa.build_alias_index()
    need = {k: [("alias", u) for u in pa.alias_candidates(idx, *k.split("/", 1))]
            for k in cards if k not in out_cards and not cmeta[k].get("pocket")}
    probe_rounds(need)
    for key, chain in need.items():
        lst, good = pick(chain, MAX_CARD)
        if good:
            out_cards[key] = good[:MAX_CARD]
            approx.append(key)
            meta_cards[key] = {"src": "alias", "verified": len(good), "entries": len(good[:MAX_CARD])}
    # untested-only lists (no verified entry, but candidates not known dead): kept, flagged
    for key, chain in cards.items():
        if key not in out_cards:
            lst, _ = pick(chain, MAX_CARD)
            if lst:
                out_cards[key] = lst
                meta_cards[key] = {"src": "unverified", "verified": 0, "entries": len(lst)}

    # art: matched by name only among several same-name cards (the printed number points at another card): approximate
    for key, m in cmeta.items():
        if m.get("approx") and key in out_cards and meta_cards.get(key, {}).get("src") != "ref" and key not in approx:
            approx.append(key)
            meta_cards[key]["src"] = "alias"
    # art: two leaves of one set with the very same URL list show the same picture. A stamped ETB / UPC / promo print or a
    # leaf found by name only is the approximate one when an unmarked leaf owns that art; other collisions are reported.
    marker = re.compile(r"\b(ETB|UPC)\b|promo|stamp", re.I)
    groups = collections.defaultdict(list)
    for key, lst in out_cards.items():
        groups[(key.split("/", 1)[0], tuple(u for _, u in lst))].append(key)
    collisions = []
    for (sid, _), keys in groups.items():
        if len(keys) < 2:
            continue
        marked = [k for k in keys if cmeta.get(k, {}).get("by_name")
                  or marker.search(pa.catalog[sid]["cards"].get(k.split("/", 1)[1], {}).get("n") or "")]
        if marked and len(marked) < len(keys):
            for k in marked:
                if k not in approx:
                    approx.append(k)
                    meta_cards[k]["src"] = "alias"
        else:
            collisions.append(sorted(keys))
    print(f"same-art collisions left: {len(collisions)} groups", flush=True)

    # ---------------------------------------------------------------- products
    prods, logo_cands, keys_of, pmeta = pa.build_products()
    probe_rounds(prods)
    pa.head_many([u for v in logo_cands.values() for u in v])
    logos = {sid: next((u for u in v if ok(u)), None) for sid, v in logo_cands.items()}
    ov = json.loads(OVERRIDES.read_text(encoding="utf-8")) if OVERRIDES.exists() else {}
    # art: sets without a logo of their own (promo / energy / alt-print sets) can borrow their series' logo
    for sid, e in (ov.get("logos") or {}).items():
        u = pa.expand(e) if not e.startswith("http") else e
        pa.head_many([u])
        if ok(u) and not logos.get(sid):
            logos[sid] = u
    own = {k: pick(c, MAX_PRODUCT)[1] for k, c in prods.items()}
    out_prods, meta_prods = collections.defaultdict(dict), {}
    for sid, keys in keys_of.items():
        for k in keys:
            pk = f"{sid}/{k}"
            photos, how = own.get(pk, []), "photo"
            if not photos:
                for sib in pa.SIBLINGS.get(k, []):
                    if own.get(f"{sid}/{sib}"):
                        photos, how = own[f"{sid}/{sib}"], "sibling:" + sib
                        break
            lst = [u for _, u in photos][: MAX_PRODUCT - 1 if k == "booster_pack" else MAX_PRODUCT]
            if logos.get(sid) and (k == "booster_pack" or not lst):
                lst.append(logos[sid])
                if not photos:
                    how = "logo"
            if not lst:
                how = "none"
            out_prods[pk] = lst
            meta_prods[pk] = {"how": how, "src": photos[0][0] if photos else ("logo" if lst else None),
                              "candidates": pmeta.get(pk, [])}

    # ---------------------------------------------------------------- overrides
    for key, entries in (ov.get("entries") or {}).items():
        urls = [pa.expand(e) if ":" in e and not e.startswith("http") else e for e in entries]
        pa.head_many(urls)
        urls = [u for u in urls if not dead(u)]
        sid, leaf = key.split("/", 1)
        if leaf in pa.catalog.get(sid, {}).get("cards", {}):
            out_cards[key] = [("override", u) for u in urls][:MAX_CARD]
            meta_cards[key] = {"src": "override", "verified": sum(1 for u in urls if ok(u)), "entries": len(urls[:MAX_CARD])}
            if key in approx and key not in (ov.get("approx") or []):
                approx.remove(key)
        else:
            out_prods[key] = urls[:MAX_PRODUCT]
            meta_prods[key] = {"how": "override", "src": "override", "candidates": []}
    for key in ov.get("approx") or []:
        if key not in approx:
            approx.append(key)
            if key in meta_cards:
                meta_cards[key]["src"] = "alias"

    # ---------------------------------------------------------------- write
    def enc(u):
        s = pa.short(u)
        if s is None:
            raise SystemExit(f"URL outside the host table: {u}")
        return s

    data = {"format": 1, "version": datetime.date.today().isoformat(), "hosts": pa.HOSTS, "cards": {}, "approx": sorted(approx),
            "products": {}, "logos": {sid: enc(u) for sid, u in sorted(logos.items()) if u},
            "gaps": {"cards": [], "products": []}}
    # 1.2.1: "refresh" = cards whose picture changed, per version: clients whose cache predates that version delete the
    # image they saved for them (ArtCache / OfficialArt.refreshChangedCards), so the corrected art is downloaded again.
    # Kept from the previous file, plus tools/fix_card_numbering.json, plus every card whose URL list changed now.
    ref = collections.defaultdict(set)
    prev = json.loads(OUT.read_text(encoding="utf-8")) if OUT.exists() else {}
    for v, keys in (prev.get("refresh") or {}).items():
        ref[v].update(keys)
    if REFRESH.exists():
        for v, keys in (json.loads(REFRESH.read_text(encoding="utf-8")).get("refresh") or {}).items():
            ref[v].update(keys)
    for sid, row in (prev.get("cards") or {}).items():
        for leaf, old in row.items():
            lst = out_cards.get(f"{sid}/{leaf}")
            if lst is not None and [enc(u) for _, u in lst] != old:
                ref[data["version"]].add(f"{sid}/{leaf}")
    data["refresh"] = {v: sorted(k for k in keys if k.split("/", 1)[1] in pa.catalog.get(k.split("/", 1)[0], {}).get("cards", {}))
                       for v, keys in sorted(ref.items()) if keys}
    for sid, s in pa.catalog.items():
        row = {}
        for leaf in s["cards"]:
            lst = out_cards.get(f"{sid}/{leaf}")
            if lst:
                row[leaf] = [enc(u) for _, u in lst]
            else:
                data["gaps"]["cards"].append(f"{sid}/{leaf}")
        if row:
            data["cards"][sid] = row
        prow = {}
        for k in keys_of[sid]:
            lst = out_prods.get(f"{sid}/{k}")
            if lst:
                prow[k] = [enc(u) for u in lst]
            else:
                data["gaps"]["products"].append(f"{sid}/{k}")
        if prow:
            data["products"][sid] = prow
    txt = json.dumps(data, ensure_ascii=False, separators=(",", ":"))
    # one set per line: diff-friendly, still small
    txt = txt.replace(',"cards":{', ',\n"cards":{\n').replace(']},"', ']},\n"').replace(',"products":{', ',\n"products":{\n')
    OUT.write_text(txt + "\n", encoding="utf-8", newline="\n")
    META.write_text(json.dumps({"generated": t0.isoformat(timespec="minutes"), "cards": meta_cards, "approx": sorted(approx),
                                "products": meta_prods, "logos": logos, "unjoined": unjoined, "collisions": collisions}, indent=0, ensure_ascii=False),
                    encoding="utf-8")
    pa.save()
    n = len(cards)
    print(f"\nwrote {OUT.relative_to(ROOT)} ({OUT.stat().st_size // 1024} KB): cards {n - len(data['gaps']['cards'])}/{n} "
          f"({len(approx)} approx), products {sum(len(v) for v in data['products'].values())}/{sum(len(v) for v in keys_of.values())}, "
          f"gaps {len(data['gaps']['cards'])} cards / {len(data['gaps']['products'])} products in "
          f"{(datetime.datetime.now() - t0).seconds}s")


if __name__ == "__main__":
    main()

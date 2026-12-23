#!/usr/bin/env python3
"""API 2.0 art: coverage report of data/masterball/cards/art_sources.json (written by tools/gen_art_sources.py).

art: reads the URL list, the generator's meta (tools/cache/art_sources_meta.json) and the cached HTTP statuses
(tools/cache/art_probe.json); makes no request. Prints and writes tools/art_coverage_report.txt: totals, per source,
per product kind and per set.

  --check   exit 1 when coverage < 100 % (approximate cards and logo-only packs / products count as covered, but are
            reported), or when a list has no entry that is verified or still untested.

Usage: python tools/art_coverage.py [--check]
"""
import collections
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
OFF = "--offline"
if OFF not in sys.argv:
    sys.argv.append(OFF)  # art: never probe from the report
import probe_art as pa  # noqa: E402

ROOT = pa.ROOT
SRC = ROOT / "common/src/main/resources/data/masterball/cards/art_sources.json"
META = pa.CACHE / "art_sources_meta.json"
REPORT = ROOT / "tools/art_coverage_report.txt"
SRC_NAMES = {"td": "TCGdex", "pt": "pokemontcg.io", "tp": "TCGplayer", "ll": "Limitless", "ref": "same card in another set",
             "alias": "APPROX same-name reprint", "override": "manual override", "unverified": "untested only"}


def main():
    data = json.loads(SRC.read_text(encoding="utf-8"))
    meta = json.loads(META.read_text(encoding="utf-8")) if META.exists() else {"cards": {}, "products": {}}
    hosts = data["hosts"]
    lines = []

    def out(s=""):
        lines.append(s)

    def url(e):
        k, _, p = e.partition(":")
        return hosts[k] + p

    approx = set(data.get("approx", []))
    tot = found = verified_first = two = 0
    pocket = [0, 0]
    webp_only = collections.Counter()  # art: set -> cards whose every URL is .webp (no art without the webp decoder)
    by_src = collections.Counter()
    per_set = {}
    bad_lists = []
    for sid, s in pa.catalog.items():
        row = data["cards"].get(sid, {})
        st = per_set[sid] = {"total": 0, "found": 0, "src": collections.Counter()}
        for leaf in s["cards"]:
            key = f"{sid}/{leaf}"
            tot += 1
            st["total"] += 1
            lst = row.get(leaf)
            if s.get("pocket"):
                pocket[1] += 1
            if not lst:
                continue
            found += 1
            st["found"] += 1
            if s.get("pocket"):
                pocket[0] += 1
            if all(e.lower().endswith(".webp") for e in lst):
                webp_only[sid] += 1
            codes = [pa.status.get(url(e)) for e in lst]
            if codes[0] == 200:
                verified_first += 1
            if sum(1 for c in codes if c == 200) >= 2:
                two += 1
            if all(c in (403, 404, 410) for c in codes):
                bad_lists.append(key)
            src = (meta["cards"].get(key) or {}).get("src") or lst[0].split(":")[0]
            if key in approx:
                src = "alias"
            by_src[src] += 1
            st["src"][src] += 1
    out(f"art_sources.json version {data.get('version')}: {SRC.stat().st_size // 1024} KB")
    out()
    out(f"CARDS: {found}/{tot} ({100.0 * found / tot:.3f} %) have at least one URL")
    out(f"  exact official art: {found - len(approx)} | approximate (reprint art): {len(approx)}")
    out(f"  first URL verified 200: {verified_first} | 2+ verified URLs: {two} | lists with every URL dead: {len(bad_lists)}")
    out(f"  Pocket {pocket[0]}/{pocket[1]}, non-Pocket {found - pocket[0]}/{tot - pocket[1]}")
    out(f"  webp-only lists (need the bundled webp decoder): {sum(webp_only.values())}"
        + (" (" + ", ".join(f"{k} {v}" for k, v in sorted(webp_only.items())) + ")" if webp_only else ""))
    out("  by source of the first verified URL:")
    for k, v in by_src.most_common():
        out(f"    {k:<11} {v:>6}  {SRC_NAMES.get(k, k)}")
    gaps = data.get("gaps", {})
    if gaps.get("cards"):
        out(f"  documented card gaps ({len(gaps['cards'])}): {', '.join(gaps['cards'])}")

    # products
    kinds = collections.defaultdict(collections.Counter)
    pack_how = {}
    for sid, s in pa.catalog.items():
        keys = list(s.get("products") or [])
        if "booster_pack" not in keys:
            keys = ["booster_pack"] + keys
        for k in keys:
            m = meta["products"].get(f"{sid}/{k}") or {}
            lst = data["products"].get(sid, {}).get(k)
            how = m.get("how") or ("photo" if lst else "none")
            if not lst:
                how = "none"
            kind = "pack item (booster_pack)" if k == "booster_pack" else k
            kinds[kind][how.split(":")[0]] += 1
            if k == "booster_pack":
                pack_how[sid] = how
            per_set[sid].setdefault("products", collections.Counter())[how.split(":")[0]] += 1
    out()
    out("PACKS AND SEALED PRODUCTS (photo = own official photo, sibling = photo of a related product of the set, "
        "logo = set logo composed on the generated art, none = generated art only)")
    out(f"  {'kind':<26}{'slots':>6}{'photo':>7}{'sibling':>8}{'logo':>6}{'override':>9}{'none':>6}")
    totc = collections.Counter()
    for kind in sorted(kinds, key=lambda x: (x != "pack item (booster_pack)", x)):
        c = kinds[kind]
        totc.update(c)
        out(f"  {kind:<26}{sum(c.values()):>6}{c['photo']:>7}{c['sibling']:>8}{c['logo']:>6}{c['override']:>9}{c['none']:>6}")
    out(f"  {'TOTAL':<26}{sum(totc.values()):>6}{totc['photo']:>7}{totc['sibling']:>8}{totc['logo']:>6}{totc['override']:>9}{totc['none']:>6}")
    if gaps.get("products"):
        out(f"  documented product gaps ({len(gaps['products'])}): {', '.join(gaps['products'])}")

    out()
    out("PER SET")
    out(f"  {'set':<22}{'code':<7}{'cards':>11}  {'card sources':<34}{'pack art':<22}products")
    for sid, s in pa.catalog.items():
        st = per_set[sid]
        srcs = ", ".join(f"{k} {v}" for k, v in st["src"].most_common())
        pc = st.get("products", collections.Counter())
        pcs = ", ".join(f"{k} {v}" for k, v in sorted(pc.items()))
        out(f"  {sid:<22}{s.get('code', ''):<7}{st['found']:>5}/{st['total']:<5}  {srcs:<34}{pack_how.get(sid, ''):<22}{pcs}")
    txt = "\n".join(lines) + "\n"
    REPORT.write_text(txt, encoding="utf-8", newline="\n")
    print(txt)
    if "--check" in sys.argv:
        if found < tot or totc["none"] > 0 or bad_lists:
            print(f"CHECK FAILED: cards {found}/{tot}, products without any art {totc['none']}, dead lists {len(bad_lists)}")
            sys.exit(1)
        print("CHECK OK: 100 % (approximate and logo entries counted as covered)")


if __name__ == "__main__":
    main()

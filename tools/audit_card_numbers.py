#!/usr/bin/env python3
"""1.2.1: audit of the card catalog against TCGdex (cached in tools/cache/tcgdex, see tcgdex.py) and of art_sources.json.

For every physical set it compares each catalog card (name + printed number) with the TCGdex card(s) at that number,
and reports: cards whose name does not match the TCGdex card at their number (legacy padding), name duplicates the
real set does not have, non-golden leaves of legacy sets that duplicate a number another leaf already holds (strays),
art sources whose TCGdex image number differs from the card number, the same image URL used by different cards, and
"approx" entries.

Usage: python tools/audit_card_numbers.py [--json out.json] [--md out.md]
"""
import argparse
import collections
import json
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import gen_catalog_v2 as g  # noqa: E402
import tcgdex  # noqa: E402

ROOT = g.ROOT
ART_SOURCES = g.RES / "data/masterball/cards/art_sources.json"


def lkey(set_id, no):
    if set_id == "celebr25" and no.isdigit() and int(no) > 25:
        return f"CC{int(no) - 25}"
    if set_id == "ani30" and re.fullmatch(r"C\d+", no):
        return "C" + no[1:]
    return g.num_key(no)


def tkey(tid, lid):
    if tid == "30th-c":
        return "C" + str(int(lid)) if lid.isdigit() else g.num_key(lid)
    return re.sub(r"^CC0*", "CC", g.num_key(lid))


def td_ids_of(set_id, s):
    tids = list(g.LEGACY.get(set_id) or [s.get("tcgdex")])
    return tids + [sub for sub, par in g.FOLD.items() if par in tids]


def td_by_num(set_id, s):
    out = collections.defaultdict(list)
    for tid in td_ids_of(set_id, s):
        d = tcgdex.set_detail(tid) if tid else None
        for c in (d or {}).get("cards", []):
            out[tkey(tid, c.get("localId", ""))].append((tid, c))
    return out


TD_IMG = re.compile(r"^td:en/[^/]+/([^/]+)/([^/]+)/")


def audit():
    cat = json.loads(g.CATALOG.read_text(encoding="utf-8"))["sets"]
    art = json.loads(ART_SOURCES.read_text(encoding="utf-8"))
    golden = {x for x in g.GOLDEN.read_text(encoding="utf-8").split("\n") if x}
    approx = set(art.get("approx", []))
    res = {"sets": {}, "dup_urls": [], "approx": sorted(approx)}
    url_owner = collections.defaultdict(list)
    for set_id, s in cat.items():
        for leaf, lst in art["cards"].get(set_id, {}).items():
            for u in lst:
                url_owner[u].append(f"{set_id}/{leaf}")
    for set_id, s in cat.items():
        if s.get("pocket"):
            continue
        by_num = td_by_num(set_id, s)
        if not by_num:
            continue
        r = {"legacy": set_id in g.LEGACY, "mismatch": [], "no_number": [], "strays": [], "art_number": [],
             "dup_names": [], "approx": sorted(k for k in approx if k.startswith(set_id + "/"))}
        holders = collections.defaultdict(list)
        for leaf, c in s["cards"].items():
            k = lkey(set_id, c.get("no", ""))
            holders[k].append(leaf)
            tds = by_num.get(k) or by_num.get(k + "A") or []
            if not tds:
                r["no_number"].append((leaf, c.get("n"), c.get("no")))
            elif not any(g.names_compatible(c.get("n") or "", t["name"]) for _, t in tds):
                r["mismatch"].append((leaf, c.get("n"), c.get("no"), " / ".join(t["name"] for _, t in tds)))
            for u in art["cards"].get(set_id, {}).get(leaf, [])[:1]:
                m = TD_IMG.match(u)
                if m and m.group(1) in td_ids_of(set_id, s) and tkey(m.group(1), m.group(2)) != k:
                    r["art_number"].append((leaf, c.get("n"), c.get("no"), u))
        for k, leaves in holders.items():
            if len(leaves) > 1 and len(by_num.get(k, [])) < len(leaves):
                extra = [lf for lf in leaves if set_id in g.LEGACY and f"{set_id}/{lf}" not in golden]
                r["strays"].append((k, leaves, extra))
        names = collections.Counter(g.norm_name(c.get("n")) for c in s["cards"].values())
        td_names = collections.Counter(g.norm_name(t["name"]) for v in by_num.values() for _, t in v)
        for n, cnt in names.items():
            if cnt > max(1, td_names.get(n, 0)):
                r["dup_names"].append((n, cnt, td_names.get(n, 0)))
        if any(r[x] for x in ("mismatch", "no_number", "strays", "art_number", "dup_names", "approx")):
            res["sets"][set_id] = r
    for u, owners in url_owner.items():
        if len(owners) > 1:
            res["dup_urls"].append((u, owners))
    return res


def classify_dup(owners, cat):
    """legit: same physical card in two catalog sets (ref / reprint set) or trainer-kit reprints; error otherwise."""
    sets = {o.split("/")[0] for o in owners}
    if len(sets) > 1:
        return "cross-set"
    return "same-set"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--json")
    ap.add_argument("--md")
    a = ap.parse_args()
    res = audit()
    cat = json.loads(g.CATALOG.read_text(encoding="utf-8"))["sets"]
    tot = collections.Counter()
    lines = ["| set | legacy | name≠TCGdex@number | number not in TCGdex | stray dup numbers | art # ≠ card # | dup names | approx |",
             "|---|---|---|---|---|---|---|---|"]
    for sid, r in sorted(res["sets"].items()):
        row = [len(r[x]) for x in ("mismatch", "no_number", "strays", "art_number", "dup_names", "approx")]
        for x, n in zip(("mismatch", "no_number", "strays", "art_number", "dup_names", "approx"), row):
            tot[x] += n
        lines.append(f"| {sid} | {'y' if r['legacy'] else ''} | " + " | ".join(map(str, row)) + " |")
    kinds = collections.Counter(classify_dup(o, cat) for _, o in res["dup_urls"])
    print("totals:", dict(tot), "dup urls:", len(res["dup_urls"]), dict(kinds))
    if a.json:
        Path(a.json).write_text(json.dumps(res, ensure_ascii=False, indent=1), encoding="utf-8")
    if a.md:
        Path(a.md).write_text("\n".join(lines) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()

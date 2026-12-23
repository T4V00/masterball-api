#!/usr/bin/env python3
"""1.2.1: repairs legacy sets whose 0.x (ScalperTCG) card list did not follow the real printed numbering, so the card
names, numbers, rarities and official art of their ids pointed at other cards (wrong or repeated art).

  porder (Perfect Order, TCGdex me03, 124 cards): the legacy list padded por073..por125 with the names of cards 1..53
      (por073 "Spinarak", ...). Each porNNN now is the real card number NNN. gen_catalog_v2.py had also added 8 leaves
      for real cards it could not match ("080", "082", ... "124"): they stay (players may own them) as ALIASES of the
      golden leaf of the same card, and por125 (there is no card 125) is an alias of por105 (Yveltal ex Ultra Rare).
  rskies (Roaring Skies, TCGdex xy6, 112 cards): the legacy list numbered the cards by position (77a and 92a counted as
      78 and 94), so from ros078 on the number was one or two off. Each rosNNN now is the NNN-th TCGdex card.

Card ids never change. An alias leaf ("alias": "<leaf>" in catalog.json) keeps its item (old saves load it) and the same
card data as its target, but CardCatalog leaves it out of SetInfo.cards() (no pack pulls, no binder slot) and the item
turns into the target card in a player's inventory (CardItem.inventoryTick).

What it writes (only the cards of the sets above; every other key is left as it is):
  data/masterball/cards/catalog.json   n / no / t (+ alias)
  data/masterball/cards/art.json       generated-art code
  assets/masterball/lang/en_us.json, es_es.json   card names (TCGdex en / es)
  tools/fix_card_numbering.json        ids whose name / number changed (gen_art_sources.py merges them into
                                       art_sources "refresh", next to every card whose URL list changed, so clients
                                       delete the image they cached for those ids)
Rarities, prices and art URLs follow from the fixed catalog: run tools/fetch_rarities.py + tools/gen_rarity_data.py and
tools/gen_art_sources.py afterwards (see the 1.2.1 notes in those scripts' callers). Idempotent.
gen_catalog_v2.py calls apply() too, so a catalog regeneration keeps these fixes.

Usage: python tools/fix_card_numbering.py
"""
import json
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import tcgdex  # noqa: E402

ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "common/src/main/resources"
CATALOG = RES / "data/masterball/cards/catalog.json"
ART = RES / "data/masterball/cards/art.json"
LANG = RES / "assets/masterball/lang"
CHANGED = ROOT / "tools/fix_card_numbering.json"
VERSION = "2026-12-21"  # art_sources "refresh" key of this repair

# set -> (TCGdex set, how a leaf maps to a TCGdex card): "number" = leaf digits = localId, "position" = n-th card
RENUMBER = {"porder": ("me03", "number"), "rskies": ("xy6", "position")}
# set -> alias leaf -> target leaf (same real card)
ALIASES = {"porder": {"080": "por080", "082": "por082", "084": "por084", "086": "por086", "088": "por088",
                      "110": "por110", "119": "por119", "124": "por124", "por125": "por105"}}


def _g():
    import gen_catalog_v2 as g  # noqa: E402 (lazy: gen_catalog_v2 imports this module)
    return g


def _leaf_num(leaf):
    m = re.search(r"(\d+)$", leaf)
    return int(m.group(1)) if m else None


def apply(sets, es_names=None):
    """Fixes the RENUMBER / ALIASES sets of a catalog "sets" dict in place. Returns {"set/leaf": card dict} of every
    entry it set (with "es" = Spanish name and "art" = art code, for the lang / art.json writers)."""
    g = _g()
    out = {}
    for set_id, (tid, mode) in RENUMBER.items():
        s = sets.get(set_id)
        if not s:
            continue
        d = tcgdex.set_detail(tid)
        es = {c["localId"]: c.get("name") for c in (tcgdex.set_detail(tid, lang="es") or {}).get("cards", [])}
        td = d["cards"]
        by_num = {}
        for c in td:
            if c["localId"].isdigit():
                by_num.setdefault(int(c["localId"]), c)
        full = {c["id"]: tcgdex.card(c["id"]) for c in td}
        official = d["cardCount"].get("official")
        firsts = g.first_numbers(td, full, official)
        year = int((d.get("releaseDate") or "2026")[:4])
        aliases = ALIASES.get(set_id, {})
        golden_leaves = [leaf for leaf in s["cards"] if leaf not in aliases and re.fullmatch(r"[a-z]+\d+", leaf)]
        for i, leaf in enumerate(golden_leaves):
            n = _leaf_num(leaf)
            c = by_num.get(n) if mode == "number" else (td[n - 1] if n and n <= len(td) else None)
            if c is None:
                continue
            f = full[c["id"]]
            key, secret, art = g.rarity_key(f, official, year, s.get("series", ""), firsts)
            old = s["cards"][leaf]
            new = dict(old)
            name = f["name"]
            # the legacy spelling stays when it names the same card ("Mega Rayquaza EX" vs TCGdex "M Rayquaza EX"),
            # unless it is a glued suffix ("Mega Clefableex")
            if old.get("n") and g.names_compatible(old["n"], name) and not re.search(r"[a-z](ex|EX|GX)$", old["n"]):
                name = old["n"]
            new.update({"n": name, "no": g.printed_no(c["localId"]), "t": key})
            s["cards"][leaf] = new
            out[f"{set_id}/{leaf}"] = dict(new, es=es.get(c["localId"]) or f["name"], art=g.art_code_tcgdex(f),
                                           code=s["code"], tcgdex=c["id"])
        for alias, target in aliases.items():
            if alias not in s["cards"] or target not in s["cards"]:
                continue
            t = out.get(f"{set_id}/{target}")
            new = {k: v for k, v in s["cards"][target].items() if k != "alias"}
            new["alias"] = target
            s["cards"][alias] = new
            if t:
                out[f"{set_id}/{alias}"] = dict(new, es=t["es"], art=t["art"], code=t["code"], tcgdex=t["tcgdex"])
    return out


def main():
    cat = json.loads(CATALOG.read_text(encoding="utf-8"))
    before = json.loads(json.dumps(cat["sets"]))
    fixed = apply(cat["sets"])
    def ident(c):
        return (c or {}).get("n"), (c or {}).get("no")
    # only a new name or number means another picture (a rarity-only fix keeps the art)
    changed = sorted(k for k in fixed if ident(before[k.split("/")[0]]["cards"].get(k.split("/")[1]))
                     != ident(cat["sets"][k.split("/")[0]]["cards"][k.split("/")[1]]))
    CATALOG.write_text(json.dumps(cat, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")

    art = json.loads(ART.read_text(encoding="utf-8"))
    for k, c in fixed.items():
        art["cards"][k] = c["art"]
    ART.write_text(json.dumps(art, separators=(",", ":"), sort_keys=True) + "\n", encoding="utf-8")

    for f, lang in (("en_us.json", "en"), ("es_es.json", "es")):
        path = LANG / f
        j = json.loads(path.read_text(encoding="utf-8"))
        for k, c in fixed.items():
            sid, leaf = k.split("/", 1)
            name = c["n"] if lang == "en" else (c.get("es") or c["n"])
            j[f"item.masterball.{sid}.cards.{leaf}"] = f"{name.strip()} ({c['code']} {c['no']})".replace("  ", " ")
        path.write_text(json.dumps(j, ensure_ascii=False, indent=1) + "\n", encoding="utf-8", newline="\r\n")

    prev = json.loads(CHANGED.read_text(encoding="utf-8")) if CHANGED.exists() else {}
    ids = sorted(set(prev.get("refresh", {}).get(VERSION, [])) | set(changed))
    prev.setdefault("refresh", {})[VERSION] = ids
    prev["source"] = "tools/fix_card_numbering.py: ids whose card data changed (clients re-download their art)"
    CHANGED.write_text(json.dumps(prev, indent=1) + "\n", encoding="utf-8")
    print(f"fixed {len(fixed)} entries, {len(changed)} changed now, {len(ids)} listed for {VERSION}")


if __name__ == "__main__":
    main()

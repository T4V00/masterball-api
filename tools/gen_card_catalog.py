#!/usr/bin/env python3
"""
MasterBall Traders API card catalog: which cards and packs exist, their name, printed number and set.

The ScalperTCG jar (cobbletcg 1.7.0, CC0 license) is used ONLY as a reference to get the names and ids;
no asset is copied. Everything else (rarity, prices) comes from TCGplayer via tools/fetch_rarities.py.

The images (folder with cards/<set>/<leaf>.png and packs/<set>/*.png) take precedence: every card image is a catalog
card even if ScalperTCG doesn't have it (e.g. Destined Rivals 245), and cards without an image are reported.

Output: common/src/main/resources/data/masterball/cards/catalog.json
  {"sets": {"<set>": {"code": "JUN", "name": "Jungle", "pack": "jungle", "pocket": false, "tcg_groups": [635],
                      "cards": {"<leaf>": {"n": "Clefable", "no": "1", "t": rarity from the ScalperTCG tags,
                                            "tex": false if there is no image}}}}}
Report: tools/catalog_report.txt

Usage: python tools/gen_card_catalog.py <cobbletcg-1.7.0.jar> [images folder, default <instance>/PNGS POKEMOMN] [--with-pocket]

TCG Pocket sets (digital-only game) are always skipped unless --with-pocket: since 0.9 there are only cards that
are sold physically, and the API wouldn't load them either (CardCatalog.REMOVED_SETS).
"""
import collections
import json
import re
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "common/src/main/resources/data/masterball/cards/catalog.json"
REPORT = ROOT / "tools/catalog_report.txt"
DEFAULT_IMAGES = ROOT.parent.parent / "PNGS POKEMOMN"  # cards/<set>/<leaf>.png and packs/<set>/*.png

# Set code (the one in the ScalperTCG lang) -> TCGplayer groups (main + subsets). Verified against
# https://tcgcsv.com/tcgplayer/3/groups on 2026-11-22. TCG Pocket sets are not on TCGplayer.
TCG_GROUPS = {
    "BS": [604], "TR": [1373], "GYM": [1440], "ROS": [1534],
    "HIF": [2480, 2594], "TEU": [2377], "UNB": [2420], "UNM": [2464],
    "VIV": [2701], "BAS": [2765], "CRE": [2807], "EVS": [2848], "C25": [2867, 2931], "FST": [2906],
    "BRS": [2948, 3020], "ASR": [3040, 3068], "LOR": [3118, 3172], "STE": [3170, 17674], "CRZ": [17688, 17689],
    "SVI": [22873], "PAL": [23120], "OFL": [23228], "MEW": [23237], "PAR": [23286], "PAF": [23353],
    "TEF": [23381], "TWM": [23473], "SFA": [23529], "SCR": [23537], "SSP": [23651], "PRE": [23821],
    "JTG": [24073], "DRI": [24269], "BLK": [24325], "WHT": [24326], "MEG": [24380], "PFL": [24448],
    "ASC": [24541], "POR": [24587], "CRI": [24655], "PBL": [24688],
    # new in ScalperTCG 1.7.0
    "JUN": [635], "FOS": [630], "2BS": [605], "GHY": [1441], "NGE": [1396], "NDI": [1434],
    "EXP": [1375], "AQU": [1397], "SKY": [1372], "RUB": [1393], "SAN": [1392],
    "DPE": [1430], "MTR": [1368], "PLA": [1406], "RIR": [1367], "HGS": [1402], "UNL": [1399],
    "BLW": [1400], "EPO": [1424], "XY": [1387], "FLF": [1464], "SUM": [1863], "GRI": [1919],
    "SSH": [2585], "RCL": [2626], "DLR": [24831], "30A": [24722, 24837],
}
# Cards with an image that ScalperTCG doesn't name; identified by looking at the image.
MANUAL = {
    "drivals/dri245": ("Team Rocket's Wobbuffet", "Promo 203"),
    # "a/b" variants (league/championship stamps or new art) unnamed in ScalperTCG, identified by the image
    "ffire/flf089": ("Blacksmith", "88a"),
    "grising/gri020": ("Alolan Sandshrew", "19a"),
    "grising/gri023": ("Alolan Vulpix", "21a"),
    "grising/gri054": ("Garbodor", "51a"),
    "grising/gri064": ("Tapu Lele GX", "60a"),
    "grising/gri097": ("Sylveon GX", "92a"),
    "grising/gri127": ("Choice Band", "121a"),
    "grising/gri131": ("Enhanced Hammer", "124a"),
    "grising/gri133": ("Field Blower", "125a"),
    "grising/gri137": ("Max Potion", "128a"),
    "grising/gri140": ("Rescue Stretcher", "130a"),
    "grising/gri168": ("Metagross GX", "157a"),
    "smoon/sum102": ("Eevee", "101a"),
    "ssparks/ssp253": ("Magneton", "Promo 159"),
    "ubounds/unb183": ("Pok\u00e9gear 3.0", "182a"),
    "ubounds/unb184": ("Pok\u00e9gear 3.0", "182b"),
    "ubounds/unb192": ("Welder", "189a"),
    "ubounds/unb199": ("Dedenne GX", "195a"),
    "uminds/unm080": ("Jirachi GX", "79a"),
    "uminds/unm193": ("Cherish Ball", "191a"),
}
# exact TCGplayer product (group, number) for cards that can't be matched by name or set number
TCG_EXACT = {"ssparks/ssp253": (22872, "159"), "ani30/30a189": (24722, "R/RGB"), "ani30/30a190": (24722, "G/RGB"), "ani30/30a191": (24722, "B/RGB")}
TCG_EXACT.update({f"ani30/30a{i}": (24451, f"{i - 163:03d}") for i in range(192, 227)})  # MEP 029-063 promos with the 30 stamp
POCKET = {"A1", "A1A", "B1", "b1a", "B1A"}
# TCG Pocket set ids in ScalperTCG (in case the lang code changes); must match CardCatalog.REMOVED_SETS
POCKET_SETS = {"gapex", "misland", "mrising", "cblaze"}

# ScalperTCG per-set rarity tags -> fallback rarity key (only if TCGplayer doesn't have the card).
TAG_RARITY = {"commons": "common", "double": "double_rare", "alternative": "ultra_rare", "ilustration": "illustration_rare",
              "special": "special_illustration_rare", "hyper": "hyper_rare"}
TAG_ORDER = ["common", "double_rare", "ultra_rare", "illustration_rare", "hyper_rare", "special_illustration_rare"]

# "<CODE> <number> <name>" with irregular spacing; the number can be "TG1", "SV41", "H30", "ETB 142", "Promo UPC", "ONE"...
NUM_TOKEN = re.compile(r"^(\d+|[A-Z]{1,3}\d+|ETB|DCK|PROMO|Promo|UPC|ONE|TWO)$")


def parse_lang(value):
    tok = value.split()
    if len(tok) < 3:
        return None
    code, i = tok[0], 1
    while i < len(tok) - 1 and NUM_TOKEN.match(tok[i]):
        i += 1
    if i == 1:
        return None
    return code, " ".join(tok[1:i]), " ".join(tok[i:])


def main():
    args = [a for a in sys.argv[1:] if a != "--with-pocket"]
    with_pocket = "--with-pocket" in sys.argv[1:]
    jar = Path(args[0])
    images = Path(args[1]) if len(args) > 1 else DEFAULT_IMAGES
    z = zipfile.ZipFile(jar)
    en = json.loads(z.read("assets/cobbletcg/lang/en_us.json").decode("utf-8"))

    # real card ids (the loot tables; the lang sometimes uses another set name, e.g. "tforce")
    ids = set()
    for n in z.namelist():
        if n.startswith("data/cobbletcg/loot_table/") and n.endswith(".json"):
            ids.update(re.findall(r'"cobbletcg:([a-z0-9_]+)/cards/([a-z0-9_-]*\d+)"', z.read(n).decode("utf-8", "ignore")))
    lang_by_leaf = {}
    set_names, pack_names = {}, {}
    for k, v in en.items():
        m = re.match(r"^item\.cobbletcg\.([a-z0-9_]+)\.cards\.([a-z0-9_-]+)$", k)
        if m:
            lang_by_leaf[m.group(2)] = v
        m = re.match(r"^item\.cobbletcg\.([a-z0-9_]+)\.sealed_([a-z0-9_]+)$", k)
        if m:
            set_names[m.group(1)] = re.sub(r"\s*\(TCG Pocket\)+", "", v.replace("Sealed Pack Pack from ", "")).strip()
            pack_names[m.group(1)] = m.group(2)

    # rarity from the ScalperTCG per-set tags (fallback)
    tag_rarity = {}
    for n in z.namelist():
        m = re.match(r"data/cobbletcg/tags/item/([a-z0-9_]+)/([a-z]+)\.json$", n)
        if m and m.group(2) in TAG_RARITY:
            key = TAG_RARITY[m.group(2)]
            for v in json.loads(z.read(n))["values"]:
                v = v["id"] if isinstance(v, dict) else v
                if v.startswith("#"):
                    continue
                cid = v.split(":", 1)[1].replace("/cards/", "/")
                prev = tag_rarity.get(cid)
                if prev is None or TAG_ORDER.index(key) > TAG_ORDER.index(prev):
                    tag_rarity[cid] = key

    tex = collections.defaultdict(set)
    for f in (images / "cards").glob("*/*.png"):
        tex[f.parent.name].add(f.stem)
    for set_id, leaves in tex.items():  # cards with an image that ScalperTCG doesn't register
        for leaf in leaves:
            if re.search(r"\d+$", leaf):
                ids.add((set_id, leaf))
    pack_files = {f.parent.name: f.stem for f in (images / "packs").glob("*/sealed_*.png")}

    sets = {}
    unnamed, notex = collections.Counter(), collections.Counter()
    codes = {}  # set -> code (from the named cards), for those that don't have one
    for set_id, leaf in ids:
        p = parse_lang(lang_by_leaf.get(leaf, ""))
        if p:
            codes.setdefault(set_id, p[0])
    skipped_pocket = collections.Counter()
    for set_id, leaf in sorted(ids):
        if not with_pocket and (set_id in POCKET_SETS or codes.get(set_id) in POCKET):
            skipped_pocket[set_id] += 1  # TCG Pocket: digital only, out of the game
            continue
        parsed = parse_lang(lang_by_leaf.get(leaf, ""))
        if not parsed:  # no name in the lang: stored anyway (TCGplayer will fill in the name by number)
            unnamed[set_id] += 1
            parsed = (codes.get(set_id, "?"), re.search(r"(\d+)$", leaf).group(1).lstrip("0") or "0", None)
        code, no, name = parsed
        pack = pack_names.get(set_id) or pack_files.get(set_id, "sealed_" + set_id)[len("sealed_"):]
        s = sets.setdefault(set_id, {"code": code, "name": set_names.get(set_id, set_id), "pack": pack, "pocket": code in POCKET,
                                     "tcg_groups": TCG_GROUPS.get(code, []), "cards": {}})
        if f"{set_id}/{leaf}" in MANUAL:
            name, no = MANUAL[f"{set_id}/{leaf}"]
        card = {"n": name, "no": no}
        if f"{set_id}/{leaf}" in TCG_EXACT:
            card["tcg"] = list(TCG_EXACT[f"{set_id}/{leaf}"])
            if set_id == "ani30":
                card["no"] = TCG_EXACT[f"{set_id}/{leaf}"][1] if "RGB" in TCG_EXACT[f"{set_id}/{leaf}"][1] else "MEP " + TCG_EXACT[f"{set_id}/{leaf}"][1]
        if name is None:
            card["nolang"] = True
        t = tag_rarity.get(f"{set_id}/{leaf}")
        if t:
            card["t"] = t
        has_tex = leaf in tex.get(set_id, ())
        if not has_tex:
            card["tex"] = False
            notex[set_id] += 1
        s["cards"][leaf] = card

    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps({"source": f"Reference names and ids: {jar.name} (ScalperTCG, CC0). No assets.",
                               "sets": sets}, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
    total = sum(len(s["cards"]) for s in sets.values())
    lines = [f"{len(sets)} sets, {total} cards -> {OUT.relative_to(ROOT)}",
             f"No TCGplayer group: {sorted(k for k, s in sets.items() if not s['tcg_groups'])}",
             f"No image in the images folder: {dict(notex)}",
             f"Ids without a name in the lang (included, name from TCGplayer): {dict(unnamed)}",
             f"TCG Pocket sets skipped (digital only): {dict(skipped_pocket)}", ""]
    for k, s in sorted(sets.items(), key=lambda x: x[0]):
        lines.append(f"{k:20s} {s['code']:5s} {len(s['cards']):4d}  {s['name']}")
    REPORT.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print("\n".join(lines[:5]))


if __name__ == "__main__":
    main()

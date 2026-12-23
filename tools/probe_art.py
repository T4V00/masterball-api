#!/usr/bin/env python3
"""API 2.0 art: where the official image of every catalog card, booster pack and sealed product lives on a public CDN.

art: this file is a library (imported by tools/gen_art_sources.py and tools/art_coverage.py) plus a small CLI that
probes only the first candidate of every card / product (quick health check of the CDNs).

It measures, it never downloads images: HTTP HEAD (one-byte ranged GET when a host refuses HEAD), generic User-Agent
(no user data), WORKERS requests in flight, a short pause per host. Results are cached in tools/cache/art_probe.json
(url -> HTTP status, 0 = network error) so a rerun only asks for URLs it has never seen.

Card candidates (in the order the client will try them):
  non-Pocket  td  https://assets.tcgdex.net/en/<serie>/<set>/<localId>/high.jpg  (from the TCGdex set listing; when the
                  listing has no "image" field the same URL is still built: TCGdex serves many images it does not list)
              pt  images.large of PokemonTCG/pokemon-tcg-data (only when the set mapping is certain and names match)
              tp  https://tcgplayer-cdn.tcgplayer.com/product/<productId>_in_1000x1000.jpg (TCGdex variant id, else the
                  tcgcsv product with the same number + name and imageCount > 0)
              ref the same physical card listed in another catalog set (catalog "tcg" hint), exact art
              alias  a TCGdex image of the same-name card in another set: APPROXIMATE (reprint / alternate print)
  Pocket      ll  https://limitlesstcg.nyc3.cdn.digitaloceanspaces.com/pocket/<SET>/<SET>_<nnn>_EN.webp (then .png)
              td  https://assets.tcgdex.net/en/tcgp/<SET>/<nnn>/high.jpg
Products: TCGplayer product photos of the set's tcgcsv groups (gen_catalog_v2.PRODUCT_RULES buckets minus
fetch_prices.SEALED_PRICE_SKIP, imageCount > 0); Pocket packs: flibustier wrappers; last resort the set logo.

Usage: python tools/probe_art.py [--offline]
"""
import collections
import concurrent.futures as cf
import itertools
import json
import re
import sys
import threading
import time
import unicodedata
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import tcgdex  # noqa: E402
import gen_catalog_v2 as g  # noqa: E402  (LEGACY, FOLD, num_key, leaf_of, names_compatible, norm_name, PRODUCT_RULES)

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / "tools/cache"
PROBE = CACHE / "art_probe.json"
CATALOG = ROOT / "common/src/main/resources/data/masterball/cards/catalog.json"
UA = {"User-Agent": "Mozilla/5.0 (compatible; MasterBallArtProbe/1.0)"}  # art: generic, no user data
WORKERS = 12
HOST_GAP = 0.05  # art: minimum seconds between two requests to the same host (all workers together)
OFFLINE = "--offline" in sys.argv

# art: short host prefixes used by data/masterball/cards/art_sources.json (ArtSources.java reads the same table)
HOSTS = {
    "td": "https://assets.tcgdex.net/",
    "pt": "https://images.pokemontcg.io/",
    "tp": "https://tcgplayer-cdn.tcgplayer.com/product/",
    "ll": "https://limitlesstcg.nyc3.cdn.digitaloceanspaces.com/pocket/",
    "fb": "https://raw.githubusercontent.com/flibustier/pokemon-tcg-pocket-database/main/dist/images/packs/",
    "ls": "https://s3.limitlesstcg.com/pocket/sets/",
    # art: pokemontcg.io's own image host for its newest sets (images.large of me2pt5..me6 in pokemon-tcg-data)
    "sx": "https://images.scrydex.com/pokemon/",
}

PTCGIO_SETS = "https://raw.githubusercontent.com/PokemonTCG/pokemon-tcg-data/master/sets/en.json"
PTCGIO_CARDS = "https://raw.githubusercontent.com/PokemonTCG/pokemon-tcg-data/master/cards/en/{id}.json"
TCGP_IMG = HOSTS["tp"] + "{pid}_in_1000x1000.jpg"
LIMITLESS_POCKET = HOSTS["ll"] + "{code}/{code}_{num}_EN.{ext}"
TCGDEX_POCKET = HOSTS["td"] + "en/tcgp/{code}/{num}/high.{ext}"
FLIB_PACK = HOSTS["fb"] + "{name}.webp"
FLIB_TREE = "https://api.github.com/repos/flibustier/pokemon-tcg-pocket-database/git/trees/main?recursive=1"
LIMITLESS_SET_LOGO = HOSTS["ls"] + "{code}.webp"

# art: fetch_prices.SEALED_PRICE_SKIP (tcgshop/tools/fetch_prices.py, 1.7.0), copied: products that are not the SKU
SEALED_PRICE_SKIP = re.compile(
    r"Japanese|\bJP\b|\b(PSA|CGC|BGS|SGC)\b|Graded|Set of|Bundle of|\bSet \[|\d-Pack\b(?! Blister)|Carton|"
    r"\b2[- ]Pack Blister|Collection Pack|Battle Stadium|Hanger|Fun Pack|Poster|Sticker|Costco|Sam's Club|Walmart|Target Exclusive", re.I)
CODE_CARD = re.compile(r"Code Card|Online Code", re.I)

# art: pokemontcg.io set ids that the date + name heuristic cannot find (checked by hand against the ptcgio set list)
PTCGIO_SET_FIX = {"svp": "svp", "sve": "sve"}
# art: TCGdex sets known not to exist in pokemontcg.io (the old heuristic mapped mep to me1 by release date: wrong cards)
PTCGIO_NONE = {"mep", "mee", "mfb", "30th-c"}

# ------------------------------------------------------------------------------------------------ HTTP + cache
_lock = threading.Lock()
_host_lock = collections.defaultdict(threading.Lock)
_host_next = collections.defaultdict(float)
_dirty = 0


def _load_status():
    """art: tolerant reader: an older hand-merged cache nested a second {"note", "urls"} object inside "urls"."""
    out = {}

    def walk(d):
        for k, v in d.items():
            if isinstance(v, dict):
                walk(v)
            elif isinstance(v, int) and k.startswith("https://"):
                out[k] = v

    if PROBE.exists():
        walk(json.loads(PROBE.read_text(encoding="utf-8")).get("urls", {}))
    return out


status = _load_status()


def save():
    tmp = PROBE.with_suffix(".tmp")
    with _lock:
        data = {"note": "url -> HTTP status of a HEAD request (tools/probe_art.py); 0 = network error", "urls": dict(status)}
    tmp.write_text(json.dumps(data, indent=0, sort_keys=True), encoding="utf-8")
    tmp.replace(PROBE)


def _polite(url):
    host = urllib.parse.urlsplit(url).netloc
    with _host_lock[host]:
        now = time.monotonic()
        wait = _host_next[host] - now
        if wait > 0:
            time.sleep(wait)
        _host_next[host] = max(now, _host_next[host]) + HOST_GAP


def head(url, offline=None):
    """HTTP status of url (cached). -1 = unknown (offline mode)."""
    if url in status:
        return status[url]
    if OFFLINE if offline is None else offline:
        return -1
    code = 0
    for attempt in range(3):
        _polite(url)
        try:
            req = urllib.request.Request(url, headers=UA, method="HEAD")
            with urllib.request.urlopen(req, timeout=30) as r:
                code = r.status
            break
        except urllib.error.HTTPError as e:
            code = e.code
            if code in (429, 500, 502, 503, 504):
                time.sleep(2 + attempt * 5)
                continue
            if code == 405:  # HEAD not allowed: one byte GET
                try:
                    req = urllib.request.Request(url, headers={**UA, "Range": "bytes=0-0"})
                    with urllib.request.urlopen(req, timeout=30) as r:
                        code = 200 if r.status in (200, 206) else r.status
                except urllib.error.HTTPError as e2:
                    code = e2.code
            break
        except Exception:  # noqa: BLE001
            code = 0
            time.sleep(1 + attempt * 3)
    global _dirty
    with _lock:
        status[url] = code
        _dirty += 1
        n = _dirty
    if n % 500 == 0:
        print(f"  ... {n} new urls probed ({len(status)} cached)", flush=True)
    if n % 500 == 0:
        save()
    return code


def head_many(urls):
    """Probe every url not cached yet (parallel). Returns {url: status}."""
    todo = sorted({u for u in urls if u not in status})
    # art: interleave hosts (a sorted list would send every request of one host first, serialized by _polite)
    by_host = collections.defaultdict(list)
    for u in todo:
        by_host[urllib.parse.urlsplit(u).netloc].append(u)
    todo = [u for group in itertools.zip_longest(*by_host.values()) for u in group if u]
    if todo and not OFFLINE:
        with cf.ThreadPoolExecutor(WORKERS) as ex:
            list(ex.map(head, todo))
        save()
    return {u: status.get(u, -1) for u in urls}


def get_json(url, path):
    if path.exists():
        return json.loads(path.read_text(encoding="utf-8"))
    if OFFLINE:
        return None
    try:
        with urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=60) as r:
            data = r.read()
    except urllib.error.HTTPError as e:
        if e.code == 404:
            return None
        raise
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data)
    return json.loads(data)


def short(url):
    """'https://assets.tcgdex.net/en/x' -> 'td:en/x' (None when the host is not in HOSTS)."""
    for k, base in HOSTS.items():
        if url.startswith(base):
            return f"{k}:{url[len(base):]}"
    return None


def expand(entry):
    k, _, path = entry.partition(":")
    return HOSTS[k] + path


# ------------------------------------------------------------------------------------------------ data
catalog = json.loads(CATALOG.read_text(encoding="utf-8"))["sets"]
td_sets_dir = CACHE / "tcgdex/en/sets"
td_cards_dir = CACHE / "tcgdex/en/cards"
_td_set_cache = {}


def td_set(tid):
    if tid not in _td_set_cache:
        p = td_sets_dir / f"{tid}.json"
        _td_set_cache[tid] = json.loads(p.read_text(encoding="utf-8")) if p.exists() else None
    return _td_set_cache[tid]


def td_card_pid(card_id):
    p = td_cards_dir / (tcgdex.safe(card_id) + ".json")
    if not p.exists():
        return None
    txt = p.read_text(encoding="utf-8")
    if txt == "null":
        return None
    d = json.loads(txt)
    for v in d.get("variants_detailed") or []:
        pid = (v.get("thirdParty") or {}).get("tcgplayer")
        if pid:
            return int(pid)
    tp = (d.get("pricing") or {}).get("tcgplayer") or {}
    for v in tp.values():
        if isinstance(v, dict) and v.get("productId"):
            return int(v["productId"])
    return None


def norm(s):
    return re.sub(r"[^a-z0-9]", "", (s or "").lower())


ptcg_sets = get_json(PTCGIO_SETS, CACHE / "ptcgio_sets.json") or []


def ptcgio_set_for(td):
    """pokemontcg.io set id of a TCGdex set: same release date AND (similar name or same PTCGO code), or exact name."""
    if not td or td.get("id") in PTCGIO_NONE:
        return None
    if td.get("id") in PTCGIO_SET_FIX:
        return PTCGIO_SET_FIX[td["id"]]
    date = (td.get("releaseDate") or "").replace("-", "/")
    name = norm(td.get("name"))
    code = (td.get("abbreviation") or {}).get("official")
    same_day = [s for s in ptcg_sets if s["releaseDate"] == date]
    best, score = None, 0
    for s in same_day or ptcg_sets:
        n = norm(s["name"])
        sc = 3 if n == name else 2 if (n and name and (n in name or name in n)) else 0
        if code and s.get("ptcgoCode") == code:
            sc += 2
        if sc > score:
            best, score = s, sc
    if score < 2 or (not same_day and score < 3):  # art: a date-only match is never trusted (mep -> me1 bug)
        return None
    return best["id"] if best else None


_ptcg_cards = {}


def ptcgio_cards(pid):
    if pid not in _ptcg_cards:
        _ptcg_cards[pid] = get_json(PTCGIO_CARDS.format(id=pid), CACHE / "ptcgio" / f"{pid}.json") or []
    return _ptcg_cards[pid]


_csv = {}


def tcgcsv_products(gid):
    if gid not in _csv:
        p = CACHE / "tcgcsv" / f"{gid}_products.json"
        d = json.loads(p.read_text(encoding="utf-8")) if p.exists() else []
        _csv[gid] = d.get("results", d) if isinstance(d, dict) else d
    return _csv[gid]


def csv_number(p):
    return next((e.get("value") for e in p.get("extendedData", []) if e.get("name") == "Number"), None)


_csv_images = None
_csv_names = None


def _load_csv():
    global _csv_images, _csv_names
    if _csv_images is None:
        _csv_images, _csv_names = {}, {}
        for f in (CACHE / "tcgcsv").glob("*_products.json"):
            d = json.loads(f.read_text(encoding="utf-8"))
            for p in (d.get("results", d) if isinstance(d, dict) else d):
                _csv_images[p["productId"]] = p.get("imageCount")
                _csv_names[p["productId"]] = p.get("name") or ""


def csv_image_count(pid):
    """imageCount of a TCGplayer product id from any cached tcgcsv group (None when unknown)."""
    _load_csv()
    return _csv_images.get(pid)


def csv_product_name(pid):
    """art: product name of a TCGplayer product id from the cached tcgcsv groups (None when unknown)."""
    _load_csv()
    return _csv_names.get(pid)


def csv_base_name(name):
    """art: 'Pidove - 78/108' / 'Torchic - 017 (Target Promo)' -> the card name part."""
    return re.sub(r"\s+-\s.*$|\s*\(.*$", "", name or "") or (name or "")  # art: keeps 'Ho-Oh', 'Porygon-Z'


_SKIP_WORDS = {"m", "mega", "dark", "light", "shining", "radiant", "team", "rocket", "s", "galactic", "alolan", "galarian",
               "hisuian", "paldean", "erika", "misty", "brock", "giovanni", "blaine", "koga", "sabrina", "lt", "surge"}


def species_word(name):
    """art: first meaningful word of a card name, lower-case ('MegaRayquaza EX' / 'M Rayquaza-EX' -> 'rayquaza',
    'Pheromosa & BuzzwoleTag Team GX' -> 'pheromosa', 'Bronzong 4' -> 'bronzong')."""
    folded = unicodedata.normalize("NFKD", name or "").encode("ascii", "ignore").decode().lower()
    for w in re.findall(r"[a-z]+", folded):
        if w.startswith("mega") and len(w) > 7:
            w = w[4:]
        if w not in _SKIP_WORDS and len(w) >= 3:
            return w
    return ""


def same_species(a, b):
    """art: looser than names_compatible, for a card found by its number: same first meaningful word
    (formatting differences like 'Bronzong 4' / 'Bronzong G' or a glued 'Tag Team' are fine, another card is not)."""
    if g.names_compatible(a, b):
        return True
    wa, wb = species_word(a), species_word(b)
    return bool(wa) and wa == wb


def num_value(n):
    """art: numeric part of a card number ('078' -> 78, 'TG05' -> 5, 'C12' -> 12); 10**6 when there is none."""
    m = re.search(r"\d+", n or "")
    return int(m.group(0)) if m else 10 ** 6


def product_key(name, set_name):
    if SEALED_PRICE_SKIP.search(name) or CODE_CARD.search(name):
        return None
    names = [re.sub(re.escape(set_name), "", name, flags=re.I).strip(), name] if set_name else [name]
    for n in names:
        if not n:
            continue
        for rx, kind in g.PRODUCT_RULES:
            if rx.search(n):
                return kind
    return None


def td_logo_candidates(set_id, s):
    """Logo URLs of a set, best first."""
    out = []
    if s.get("pocket"):
        tid = s.get("tcgdex")
        td_code = {"PROMO-A": "P-A", "PROMO-B": "P-B", "PROMO-C": "P-C"}.get(tid, tid)
        out.append(f"{HOSTS['td']}en/tcgp/{td_code}/logo.png")
        out.append(LIMITLESS_SET_LOGO.format(code=s.get("code") or td_code))
        return out
    for tid in (g.LEGACY.get(set_id) or [s.get("tcgdex")])[:1]:
        d = td_set(tid)
        if d and d.get("logo"):
            out.append(d["logo"] + ".png")
        elif d and (d.get("serie") or {}).get("id"):
            out.append(f"{HOSTS['td']}en/{d['serie']['id']}/{tid}/logo.png")
        pid = ptcgio_set_for(d)
        if pid:
            out.append(f"{HOSTS['pt']}{pid}/logo.png")
    return out


# ------------------------------------------------------------------------------------------------ card candidates
def build_cards():
    """card key "<set>/<leaf>" -> list of (src, url) in client order; plus meta and unjoined.
    src: td / pt / tp / ll (exact), ref (exact art of the same card in another catalog set), alias (approximate)."""
    chains, meta, unjoined = {}, {}, collections.defaultdict(list)
    for set_id, s in catalog.items():
        cards = s["cards"]
        if s.get("pocket"):
            code = s["code"]
            tcode = s.get("tcgdex")
            td_code = {"PROMO-A": "P-A", "PROMO-B": "P-B", "PROMO-C": "P-C"}.get(tcode, tcode)
            numbered = [int(x) for x in cards if x.isdigit()]
            for leaf in cards:
                num = leaf if leaf.isdigit() else None
                if not num:  # SP1 anomaly cards an1..an3: Limitless numbers them after the last numbered card (028..030)
                    m = re.fullmatch(r"an(\d+)", leaf)
                    num = f"{max(numbered) + int(m.group(1)):03d}" if m else leaf.upper()
                chains[f"{set_id}/{leaf}"] = [
                    ("ll", LIMITLESS_POCKET.format(code=code, num=num, ext="webp")),
                    ("td", TCGDEX_POCKET.format(code=td_code, num=num, ext="jpg")),
                    ("ll", LIMITLESS_POCKET.format(code=code, num=num, ext="png")),
                ]
                meta[f"{set_id}/{leaf}"] = {"set": set_id, "pocket": True}
            continue
        tids = g.LEGACY.get(set_id) or [s.get("tcgdex")]
        tids = tids + [sub for sub, par in g.FOLD.items() if par in tids]
        td_cards = []
        for tid in tids:
            d = td_set(tid)
            if d:
                for c in d.get("cards", []):
                    td_cards.append((tid, d, c))
        by_leaf, by_num, used = {}, collections.defaultdict(list), set()
        for tid, d, c in td_cards:
            lid = c.get("localId", "")
            prefix = "sv" if tid == "swsh4.5sv" and not lid.lower().startswith("sv") else "cc" if tid == "cel25cc" else ""
            by_leaf.setdefault(g.leaf_of(prefix + lid, used), (tid, d, c))
            k = g.num_key(lid)
            if tid == "30th-c":
                k = "C" + str(int(lid)) if lid.isdigit() else k
            k = re.sub(r"^CC0*", "CC", k)
            by_num[k].append((tid, d, c))
        pt_by_num = collections.defaultdict(list)
        for tid in tids:
            pid = ptcgio_set_for(td_set(tid))
            if pid:
                for pc in ptcgio_cards(pid):
                    pt_by_num[(tid, g.num_key(pc.get("number", "")))].append(pc)
        csv_by_num = collections.defaultdict(list)
        for gid in s.get("tcg_groups") or []:
            for p in tcgcsv_products(gid):
                num = csv_number(p)
                if num:
                    csv_by_num[g.num_key(num)].append(p)
        for leaf, c in cards.items():
            key = f"{set_id}/{leaf}"
            cname = c.get("n", "")
            hit = by_leaf.get(leaf)
            approx_hit = by_name = False
            if hit and not g.names_compatible(cname, hit[2].get("name", "")) and set_id in g.LEGACY:
                hit = None
            if hit is None:
                no = c.get("no", "")
                k = g.num_key(no)
                if set_id == "celebr25" and no.isdigit() and int(no) > 25:
                    k = f"CC{int(no) - 25}"
                if set_id == "ani30" and re.fullmatch(r"C\d+", no):
                    k = "C" + no[1:]
                cands = by_num.get(k, [])
                named = [x for x in cands if g.names_compatible(cname, x[2].get("name", ""))]
                # art: a number-only candidate is accepted only when the catalog card has no name to check: catalog
                # numbers that drifted from TCGdex (rskies, ani30 C-subset, porder legacy leaves) gave another card's art
                hit = (named or (cands if len(cands) == 1 and (not cname or same_species(cname, cands[0][2].get("name", "")))
                                 else [None]))[0]
                if hit is None:
                    named_any = [x for x in td_cards if g.names_compatible(cname, x[2].get("name", ""))]
                    if len(named_any) == 1 and not cands:
                        hit = named_any[0]
                    elif cands and named_any:
                        # art: the number points at another card: the same name elsewhere in the set, in the same
                        # TCGdex subset as the number candidates first, then the closest number. Exact when the name is
                        # unique in that subset (ani30 Pikachu C1 = 30th-c 014, rskies Pidove), else approximate.
                        sub = {x[0] for x in cands}
                        pool = [x for x in named_any if x[0] in sub] or named_any
                        n0 = num_value(no)
                        nn = g.norm_name(cname)
                        hit = min(pool, key=lambda x: (g.norm_name(x[2].get("name", "")) != nn,  # same name first
                                                       abs(num_value(x[2].get("localId", "")) - n0), x[2].get("localId", "")))
                        pool = [x for x in pool if g.norm_name(x[2].get("name", "")) == nn] or pool
                        by_name = True
                        approx_hit = len(pool) > 1 or not any(x[0] in sub for x in named_any)
                        if approx_hit and c.get("tcg"):
                            hit, by_name, approx_hit = None, False, False  # the exact "ref" card below is better
            chain, m = [], {"set": set_id, "pocket": False}
            if approx_hit:
                m["approx"] = True  # art: matched by name only, several candidates (the printed number points elsewhere)
            if by_name:
                m["by_name"] = True  # art: found by name, not by its number (gen_art_sources: collision check)
            if hit:
                tid, d, tc = hit
                m["tcgdex"] = tc["id"]
                base = tc.get("image")
                if not base and (d.get("serie") or {}).get("id"):  # art: unlisted images are often served anyway
                    base = f"{HOSTS['td']}en/{d['serie']['id']}/{tid}/{urllib.parse.quote(tc.get('localId', ''))}"
                    m["td_unlisted"] = True
                if base:
                    chain.append(("td", base + "/high.jpg"))
                pts = pt_by_num.get((tid, g.num_key(tc.get("localId", ""))), [])
                pt = next((p for p in pts if g.names_compatible(p.get("name", ""), cname)
                           or g.names_compatible(p.get("name", ""), tc.get("name", ""))), None)
                if pt and short((pt.get("images") or {}).get("large") or ""):
                    chain.append(("pt", pt["images"]["large"]))
                    m["ptcgio"] = pt["id"]
                pid = td_card_pid(tc["id"])
                pname = csv_product_name(pid) if pid else None
                # art: TCGdex's TCGplayer id is not always the same card (ru1/5 Starmie -> Ninetales): name-checked like
                # the tcgcsv number path (unknown product = kept)
                if pid and pname is not None and not (same_species(cname, csv_base_name(pname))
                                                      or same_species(tc.get("name", ""), csv_base_name(pname))):
                    pid = None
                if pid and csv_image_count(pid) != 0:
                    chain.append(("tp", TCGP_IMG.format(pid=pid)))
                    m["tcgplayer"] = pid
            else:
                unjoined[set_id].append(f"{leaf} {cname} #{c.get('no')}")
            if not any(src == "tp" for src, _ in chain):
                ps = [p for p in csv_by_num.get(g.num_key(c.get("no", "")), [])
                      if p.get("imageCount", 1) and g.names_compatible(cname, csv_base_name(p.get("name", "")))]
                if ps:
                    chain.append(("tp", TCGP_IMG.format(pid=ps[0]["productId"])))
                    m["tcgplayer"] = ps[0]["productId"]
            hint = c.get("tcg")  # [groupId, number]: the card is listed by TCGplayer in another group (ani30 -> MEP)
            if hint:
                for sid2, s2 in catalog.items():
                    if hint[0] in (s2.get("tcg_groups") or []):
                        for leaf2, c2 in s2["cards"].items():
                            if g.num_key(c2.get("no", "")) == g.num_key(str(hint[1])):
                                m["ref"] = f"{sid2}/{leaf2}"
                                break
                    if "ref" in m:
                        break
            chains[key] = chain
            meta[key] = m
    return chains, meta, unjoined


def build_alias_index():
    """normalized name -> [(release, image base, tcgdex id)] of every listed TCGdex card image (non-Pocket)."""
    idx = collections.defaultdict(list)
    for f in td_sets_dir.glob("*.json"):
        d = json.loads(f.read_text(encoding="utf-8"))
        if (d.get("serie") or {}).get("id") == "tcgp":
            continue
        for c in d.get("cards", []):
            if c.get("image"):
                idx[g.norm_name(c.get("name"))].append((d.get("releaseDate") or "", c["image"], c["id"]))
    return idx


def alias_candidates(idx, set_id, leaf, n=3):
    """Same-name TCGdex images, closest release on or before the card's set first."""
    s = catalog[set_id]
    name = re.sub(r"\b(ETB|UPC|DCK|Promo|MA)\b", "", s["cards"][leaf].get("n") or "").strip()
    rel = s.get("release") or "9999-12-31"

    def k(x):
        r = x[0] or "0000"
        return (r > rel, abs(int(r[:4]) - int(rel[:4])), x[2])

    return [base + "/high.jpg" for r, base, cid in sorted(idx.get(g.norm_name(name), []), key=k)[:n]]


# ------------------------------------------------------------------------------------------------ product candidates
SIBLINGS = {  # art: contract 2 gap 4, sibling photo when a product has none of its own
    "half_box": ["booster_box"], "checklane": ["booster_pack"], "sleeved_pack": ["booster_pack"],
    "blister_1": ["booster_pack"], "pc_etb": ["etb"], "etb": ["pc_etb"], "mini_tin": ["tin"], "tin": ["mini_tin"],
    "spc": ["collection"], "upc": ["collection"], "premium_collection": ["collection"],
    "collection": ["premium_collection", "spc", "upc"],
}


def build_products():
    """product key "<set>/<key>" -> list of (src, url) photos (no logos, no siblings); plus logo candidates per set and
    the product keys per set (catalog products + booster_pack)."""
    flib = set()
    tree = get_json(FLIB_TREE, CACHE / "flib_tree.json")
    for t in (tree or {}).get("tree", []):
        m = re.match(r"dist/images/packs/(.+)\.webp$", t["path"])
        if m:
            flib.add(m.group(1))
    pocket_sets = {x["code"]: x for v in json.loads((CACHE / "pocket/sets.json").read_text(encoding="utf-8")).values() for x in v}
    chains, logos, keys_of, meta = {}, {}, {}, {}
    for set_id, s in catalog.items():
        logos[set_id] = td_logo_candidates(set_id, s)
        keys = list(s.get("products") or [])
        if "booster_pack" not in keys:
            keys = ["booster_pack"] + keys
        keys_of[set_id] = keys
        if s.get("pocket"):
            ps = pocket_sets.get(s.get("tcgdex")) or pocket_sets.get(s.get("code")) or {}
            chains[f"{set_id}/booster_pack"] = [("fb", FLIB_PACK.format(name=urllib.parse.quote(p))) for p in ps.get("packs") or [] if p in flib]
            continue
        by_key = collections.defaultdict(list)
        sealed_any = []
        for gid in s.get("tcg_groups") or []:
            for p in tcgcsv_products(gid):
                if csv_number(p) or not p.get("imageCount"):
                    continue
                if not (SEALED_PRICE_SKIP.search(p["name"]) or CODE_CARD.search(p["name"])):
                    sealed_any.append(p)
                k = product_key(p["name"], s.get("name", ""))
                if k:
                    by_key[k].append(p)
        if s.get("series") == "kits":  # art: a trainer kit / My First Battle box is the kit's only product
            by_key["deck"] = by_key.get("deck") or sealed_any
        set_name = s.get("name", "")
        for k in keys:
            def rank(p, k=k):
                n = p["name"]
                exact = k == "booster_pack" and norm(n) in (norm(set_name + " Booster Pack"), norm(set_name + " Booster"))
                return (not exact, "[" in n, "(" in n, len(n))
            ps = sorted(by_key.get(k, []), key=rank)
            chains[f"{set_id}/{k}"] = [("tp", TCGP_IMG.format(pid=p["productId"])) for p in ps[:3]]
            meta[f"{set_id}/{k}"] = [(p["productId"], p["name"]) for p in ps[:3]]
        if s.get("series") == "kits":
            chains[f"{set_id}/booster_pack"] = list(chains.get(f"{set_id}/deck", []))  # the kit box is its "pack"
    return chains, logos, keys_of, meta


# ------------------------------------------------------------------------------------------------ quick CLI
def main():
    cards, _, unjoined = build_cards()
    prods, logos, _, _ = build_products()
    firsts = [c[0][1] for c in cards.values() if c] + [c[0][1] for c in prods.values() if c]
    res = head_many(firsts)
    ok = sum(1 for u in firsts if res[u] == 200)
    print(f"first candidates: {ok}/{len(firsts)} answer 200; cards without any candidate: "
          f"{sum(1 for c in cards.values() if not c)}; unjoined: {sum(len(v) for v in unjoined.values())}")


if __name__ == "__main__":
    main()

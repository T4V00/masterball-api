#!/usr/bin/env python3
"""Access to tcgcsv.com (free public mirror of the TCGplayer API) and name utilities, shared by
the MasterBall Traders API scripts. Standard library only."""
import json
import re
import sys
import time
import urllib.request
from pathlib import Path

BASE = "https://tcgcsv.com/tcgplayer/3"  # category 3 = Pokémon
UA = {"User-Agent": "masterball-api-tools/1.0"}

PROMO_GROUP_NAME = re.compile(r"(Promo|Black Star)", re.I)

SUFFIXES = r"(ETB|UPC|PROMO|PC|IR|SIR|SR|HR|UR|ACE|BS|BSP|TR|GC|NEO|RAINBOW|GOLD|FA|TG|GG|SV)"
# Only suffixes at the end of the name ("Zorua ETB", "Snorlax Promo ETB"); "Surprise Box" is NOT a promo.
PROMO_RE = re.compile(r"\s+(Promo\s+)?(ETB|UPC|PC|Promo)\s*$", re.I)


class Fetcher:
    def __init__(self, cache):
        self.cache = Path(cache) if cache else None
        if self.cache:
            self.cache.mkdir(parents=True, exist_ok=True)

    def get(self, path):
        f = self.cache / (path.replace("/", "_") + ".json") if self.cache else None
        if f and f.exists():
            return json.loads(f.read_text(encoding="utf-8"))["results"]
        for attempt in range(5):
            try:
                with urllib.request.urlopen(urllib.request.Request(f"{BASE}/{path}", headers=UA), timeout=60) as r:
                    raw = r.read()
                if f:
                    f.write_bytes(raw)
                time.sleep(0.15)  # be nice to the server
                return json.loads(raw)["results"]
            except Exception as e:  # noqa: BLE001
                print(f"  {path}: {e} (retry {attempt + 1})", file=sys.stderr)
                time.sleep(2 ** attempt)
        raise RuntimeError(path)


def norm(s):
    s = s.lower().replace("é", "e").replace("’", "'")
    s = re.sub(r"\bmega\s+", "m ", s)
    s = re.sub(r"\(.*?\)", "", s)
    return re.sub(r"[^a-z0-9]", "", s)


def clean_name(name):
    """'Iono SIR' -> 'Iono'; 'Tsareena Radiant' -> 'Radiant Tsareena'."""
    n = re.sub(rf"\s+\b{SUFFIXES}\b\s*$", "", name.strip(), flags=re.I)
    n = re.sub(rf"\s+\b{SUFFIXES}\b\s*$", "", n, flags=re.I)
    m = re.match(r"^(.*)\s+Radiant$", n)
    if m:
        n = "Radiant " + m.group(1)
    return n.strip()


# Preferred variant of each card: normal/holo (and Unlimited in old sets) before reverse
# holo or 1st edition, which are worth something else. Previously the max of all was taken and old sets came out at
# 1st edition prices.
SUB_RANK = {"Normal": 0, "Holofoil": 0, "Unlimited": 0, "Unlimited Holofoil": 0,
            "Reverse Holofoil": 1, "1st Edition": 2, "1st Edition Holofoil": 2}


def product_price(prices, pid):
    """Market price (real sales). No sales: the cheapest listing, never the average listing price."""
    best = {}
    for p in prices.get(pid, []):
        v = p.get("marketPrice") or p.get("lowPrice")
        if v:
            best.setdefault(SUB_RANK.get(p.get("subTypeName"), 1), []).append(v)
    if not best:
        return None
    return max(best[min(best)])



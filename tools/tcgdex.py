#!/usr/bin/env python3
"""API 1.0: cached access to the TCGdex REST API (https://api.tcgdex.net/v2, MIT data) and to the TCG Pocket
database (github.com/flibustier/pokemon-tcg-pocket-database, MIT). Standard library only.

Everything is cached under tools/cache/ (git-ignored) so a re-run does not hit the network again:
  tools/cache/tcgdex/<lang>/sets.json, sets/<setId>.json, cards/<cardId>.json
  tools/cache/pocket/<file>.json
Delete the cache folder (or pass refresh=True) to download fresh data.

Be polite: at most 4 requests in flight, with retries and a small pause.
"""
import concurrent.futures
import json
import sys
import threading
import time
import urllib.parse
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / "tools/cache"
API = "https://api.tcgdex.net/v2"
POCKET_RAW = "https://raw.githubusercontent.com/flibustier/pokemon-tcg-pocket-database/main/dist/"
UA = {"User-Agent": "masterball-api-tools/1.0 (catalog generator)"}
MAX_WORKERS = 4
_lock = threading.Lock()


def _download(url, retries=5):
    last = None
    for attempt in range(retries):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=90) as r:
                data = r.read()
            time.sleep(0.05)
            return data
        except urllib.error.HTTPError as e:  # 404: the object does not exist, no retry
            if e.code == 404:
                return None
            last = e
        except Exception as e:  # noqa: BLE001
            last = e
        time.sleep(1.5 * (attempt + 1))
    raise RuntimeError(f"{url}: {last}")


def _cached(path, url, refresh=False):
    if path.exists() and not refresh:
        txt = path.read_text(encoding="utf-8")
        return None if txt == "null" else json.loads(txt)
    data = _download(url)
    path.parent.mkdir(parents=True, exist_ok=True)
    if data is None:
        path.write_text("null", encoding="utf-8")
        return None
    obj = json.loads(data.decode("utf-8"))
    path.write_text(json.dumps(obj, ensure_ascii=False), encoding="utf-8")
    return obj


def safe(card_id):
    """File name for a TCGdex id (some contain characters Windows does not accept)."""
    return "".join(ch if ch.isalnum() or ch in "-_." else "%%%02X" % ord(ch) for ch in card_id)


def sets(lang="en", refresh=False):
    return _cached(CACHE / f"tcgdex/{lang}/sets.json", f"{API}/{lang}/sets", refresh)


def set_detail(set_id, lang="en", refresh=False):
    return _cached(CACHE / f"tcgdex/{lang}/sets/{safe(set_id)}.json",
                   f"{API}/{lang}/sets/{urllib.parse.quote(set_id, safe='')}", refresh)


def card(card_id, lang="en", refresh=False):
    return _cached(CACHE / f"tcgdex/{lang}/cards/{safe(card_id)}.json",
                   f"{API}/{lang}/cards/{urllib.parse.quote(card_id, safe='')}", refresh)


def many(fn, keys, label="", **kw):
    """Runs fn(key, **kw) for every key with at most MAX_WORKERS in flight; returns {key: result}."""
    keys = list(keys)
    out, done = {}, 0
    with concurrent.futures.ThreadPoolExecutor(MAX_WORKERS) as ex:
        futs = {ex.submit(fn, k, **kw): k for k in keys}
        for f in concurrent.futures.as_completed(futs):
            k = futs[f]
            try:
                out[k] = f.result()
            except Exception as e:  # noqa: BLE001
                print(f"  {label} {k}: {e}", file=sys.stderr)
                out[k] = None
            done += 1
            if done % 500 == 0:
                with _lock:
                    print(f"  {label}: {done}/{len(keys)}", file=sys.stderr)
    return out


def pocket(name, refresh=False):
    """flibustier dist file, e.g. pocket('sets.json')."""
    path = CACHE / "pocket" / name
    if path.exists() and not refresh:
        return json.loads(path.read_text(encoding="utf-8"))
    data = _download(POCKET_RAW + name)
    if data is None:
        raise RuntimeError("missing pocket file " + name)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data)
    return json.loads(data.decode("utf-8"))

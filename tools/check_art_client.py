#!/usr/bin/env python3
"""art: static check of the opt-in official art client (2.0 art contract, CLIENT row). No game, no gradle.

  python tools/check_art_client.py [--tcgshop ../tcgshop] [--probe N]

1. data/masterball/cards/art_sources.json: every URL is https, on ArtSources.ALLOWED_HOSTS, and has a format the client
   decodes (jpg/jpeg/png/webp, or no extension: ArtDecoder sniffs the bytes). Counts per host and format, coverage of
   the catalog cards, pack items and products.
2. Java invariants: generic User-Agent and Accept only (no cookie / referer / player data), redirects never followed by
   the HTTP client itself, 8 MB response cap, daemon threads, decoders for PNG/JPEG/WEBP, opt-in default ("ask"),
   the image pack fallback hook, the cache folder as an image source.
3. Lang keys used by the art code exist in en_us and es_es (API, and tcgshop when --tcgshop is given).
4. --probe N: GET N sample URLs per host (generic User-Agent, 1 request/s) and check the magic bytes decode.
Exit code 1 on any failure.
"""
import argparse
import json
import os
import random
import re
import sys
import time
import urllib.request
from collections import Counter

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
JAVA = os.path.join(ROOT, "common", "src", "main", "java", "dev", "masterball", "api")
RES = os.path.join(ROOT, "common", "src", "main", "resources")
FAILS = []


def fail(msg):
    FAILS.append(msg)
    print("FAIL", msg)


def read(path):
    with open(path, encoding="utf-8") as f:
        return f.read()


def allowed_hosts():
    src = read(os.path.join(JAVA, "card", "ArtSources.java"))
    m = re.search(r"ALLOWED_HOSTS\s*=\s*Set\.of\((.*?)\);", src, re.S)
    return set(re.findall(r'"([^"]+)"', m.group(1))) if m else set()


def check_sources(hosts):
    data = json.load(open(os.path.join(RES, "data", "masterball", "cards", "art_sources.json"), encoding="utf-8"))
    catalog = json.load(open(os.path.join(RES, "data", "masterball", "cards", "catalog.json"), encoding="utf-8"))["sets"]
    prefixes = data.get("hosts", {})
    per = Counter()
    urls = {}
    def expand(entry, what):
        h, _, path = entry.partition(":")
        base = prefixes.get(h)
        if base is None:
            fail(f"{what}: unknown host prefix {h!r}")
            return None
        url = base + path
        m = re.match(r"^https://([^/:@]+)/", url)
        if not m:
            fail(f"{what}: not a plain https URL: {url}")
            return None
        if m.group(1).lower() not in hosts:
            fail(f"{what}: host off the allowlist: {url}")
        last = url.rsplit("/", 1)[-1]
        ext = last.rsplit(".", 1)[-1].lower() if "." in last else "sniffed"
        if ext not in ("jpg", "jpeg", "png", "webp", "sniffed"):
            fail(f"{what}: no decode path for .{ext}: {url}")
        per[(m.group(1), ext)] += 1
        urls.setdefault(m.group(1), []).append(url)
        return url
    cards = cards_with = packs = packs_with = prods = prods_with = 0
    for sid, s in catalog.items():
        cmap = data.get("cards", {}).get(sid, {})
        for leaf in s.get("cards", {}):
            cards += 1
            lst = cmap.get(leaf, [])
            if lst:
                cards_with += 1
            if len(lst) > 4:
                fail(f"{sid}/{leaf}: more than 4 URLs")
            for e in lst:
                expand(e, f"{sid}/{leaf}")
        pmap = data.get("products", {}).get(sid, {})
        packs += 1
        if pmap.get("booster_pack"):
            packs_with += 1
        for key, lst in pmap.items():
            if key != "booster_pack":
                prods += 1
                if lst:
                    prods_with += 1
            for e in lst:
                expand(e, f"{sid}/{key}")
    print(f"art_sources {data.get('version')}: cards {cards_with}/{cards}, pack items {packs_with}/{packs}, "
          f"products {prods_with}/{prods}")
    for (h, ext), n in sorted(per.items()):
        print(f"  {h:48s} {ext:8s} {n}")
    if cards and cards_with * 100 // cards < 99:
        fail(f"only {cards_with}/{cards} cards have a source")
    return urls


def check_java():
    img = os.path.join(JAVA, "client", "images")
    fetcher = read(os.path.join(img, "ArtFetcher.java"))
    official = read(os.path.join(img, "OfficialArt.java"))
    decoder = read(os.path.join(img, "ArtDecoder.java"))
    headers = set(re.findall(r'\.header\("([^"]+)"', fetcher))
    if headers != {"User-Agent", "Accept"}:
        fail(f"ArtFetcher sends headers {headers}, expected only User-Agent and Accept")
    for name, src in (("ArtFetcher", fetcher), ("OfficialArt", official)):
        code = re.sub(r"/\*.*?\*/", "", src, flags=re.S)
        code = re.sub(r"//[^\n]*", "", code).lower()  # comments may say what is NOT sent
        for bad in ("cookie", "referer", "uuid", "getgameprofile", "getuser()", "getsessionid", "playername", "mc.player", "getplayer"):
            if bad in code:
                fail(f"{name} code mentions {bad!r} (no user data may be sent)")
    if "Redirect.NEVER" not in fetcher:
        fail("HttpClient must not follow redirects by itself (they are checked against the allowlist)")
    if "MAX_BYTES = 8L << 20" not in fetcher:
        fail("response cap is not 8 MB")
    if fetcher.count("setDaemon(true)") < 2:
        fail("art threads must be daemons (pool + dispatcher)")
    if '"MasterBallTradersAPI/"' not in official:
        fail("User-Agent is not the generic MasterBallTradersAPI/<version>")
    for case in ("case PNG", "case JPEG", "case WEBP"):
        if case not in decoder:
            fail(f"ArtDecoder has no {case} path")
    if "stbi_load_from_memory" not in decoder or "WebPImageReaderSpi().createReaderInstance()" not in decoder:
        fail("ArtDecoder must use stb_image for JPEG and the TwelveMonkeys SPI directly for WEBP")
    cfg = read(os.path.join(JAVA, "ApiConfig.java"))
    if not re.search(r'"no"\.equalsIgnoreCase\(officialArtPrompt\) \? "off" : "ask"', cfg):
        fail("ApiConfig: a new config must default to officialArt = ask (opt-in)")
    pack = read(os.path.join(img, "ImageResourcePack.java"))
    if "requestOfficial(" not in pack or "OriginalArt.png" not in pack:
        fail("ImageResourcePack: missing the official request / generated fallback")
    if "artCacheDir()" not in read(os.path.join(img, "ImageSources.java")):
        fail("ImageSources: the art cache folder is not a source")
    for build in ("fabric/build.gradle", "neoforge/build.gradle"):
        if "imageio-webp" not in read(os.path.join(ROOT, build)):
            fail(f"{build}: TwelveMonkeys webp is not bundled")
    print("java invariants checked")


def keys_used(src, consts):
    used = set()
    for m in re.finditer(r'\b([A-Z])\s*\+\s*"([a-z0-9_.]+)"', src):
        if m.group(1) in consts:
            used.add(consts[m.group(1)] + m.group(2))
    for m in re.finditer(r'"((?:masterball\.art\.official|tcgshop\.options\.art|tcgshop\.phone\.art)[a-z0-9_.]*)"', src):
        k = m.group(1)
        if not k.endswith("."):
            used.add(k)
    return used


def check_lang(tcgshop):
    img = os.path.join(JAVA, "client", "images")
    used = set()
    for f in ("OfficialArt.java", "OfficialArtScreen.java", "OfficialArtConsentScreen.java"):
        src = read(os.path.join(img, f))
        consts = {m.group(1): m.group(2) for m in re.finditer(r'static final String ([A-Z]) = "([^"]+)"', src)}
        used |= keys_used(src, consts)
    # dynamic ones: mode.<consent> and mode.<consent>.tip
    for c in ("ask", "all", "sets", "off"):
        used |= {f"masterball.art.official.mode.{c}", f"masterball.art.official.mode.{c}.tip"}
    used = {k for k in used if not k.endswith(".mode.") and not k.endswith(".")}
    lang = os.path.join(RES, "assets", "masterball", "lang")
    for loc in ("en_us", "es_es"):
        raw = open(os.path.join(lang, loc + ".json"), "rb").read()
        data = json.loads(raw.decode("utf-8"))
        missing = sorted(k for k in used if k not in data)
        if missing:
            fail(f"API {loc}: missing {missing}")
        print(f"API {loc}: {len(used)} art keys ok, line endings {'CRLF' if b'\r\n' in raw else 'LF'}")
    if tcgshop:
        java = os.path.join(tcgshop, "common", "src", "main", "java", "dev", "tcgshop", "client")
        used = set()
        for f in ("options/ModOptionsScreen.java", "phone/home/BuiltinApps.java"):
            used |= keys_used(read(os.path.join(java, f)), {})
        used.add("tcgshop.phone.art")
        lang = os.path.join(tcgshop, "common", "src", "main", "resources", "assets", "tcgshop", "lang")
        for loc in ("en_us", "es_es"):
            raw = open(os.path.join(lang, loc + ".json"), "rb").read()
            data = json.loads(raw.decode("utf-8"))
            missing = sorted(k for k in used if k not in data)
            if missing:
                fail(f"tcgshop {loc}: missing {missing}")
            print(f"tcgshop {loc}: {len(used)} art keys ok, line endings {'CRLF' if b'\r\n' in raw else 'LF'}")


def probe(urls, n):
    ua = {"User-Agent": "MasterBallTradersAPI/check", "Accept": "image/*"}
    for host, lst in sorted(urls.items()):
        for url in random.sample(lst, min(n, len(lst))):
            try:
                with urllib.request.urlopen(urllib.request.Request(url, headers=ua), timeout=30) as r:
                    b = r.read(16)
                    kind = "PNG" if b[:4] == b"\x89PNG" else "JPEG" if b[:3] == b"\xff\xd8\xff" else \
                        "WEBP" if b[:4] == b"RIFF" and b[8:12] == b"WEBP" else "UNKNOWN"
                    print(f"  {r.status} {kind:7s} {url}")
                    if kind == "UNKNOWN":
                        fail(f"probe: undecodable bytes from {url}")
            except Exception as e:  # a dead URL is the resolver's business; only report it
                print(f"  ERR {e} {url}")
            time.sleep(1.0)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--tcgshop", default=os.path.join(os.path.dirname(ROOT), "tcgshop"))
    ap.add_argument("--probe", type=int, default=0)
    a = ap.parse_args()
    hosts = allowed_hosts()
    if not hosts:
        fail("ArtSources.ALLOWED_HOSTS not found")
    urls = check_sources(hosts)
    check_java()
    check_lang(a.tcgshop if os.path.isdir(a.tcgshop) else None)
    if a.probe > 0:
        probe(urls, a.probe)
    print("OK" if not FAILS else f"{len(FAILS)} failure(s)")
    sys.exit(1 if FAILS else 0)


if __name__ == "__main__":
    main()

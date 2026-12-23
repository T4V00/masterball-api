#!/usr/bin/env python3
"""
Packages the official card art so MasterBall Traders API can download it (ImageDownloader), split into bundles of at
most ~250 MB so an interrupted download only repeats one bundle.

Input: folder with cards/<set>/<leaf>.png, packs/<set>/<sealed|riped>_<name>.png and optionally
"back of cards/card_back.png" (e.g. "PNGS POKEMOMN").
Output (output folder):
  masterball-images-1.zip, masterball-images-2.zip ...   uncompressed zips (the PNGs already are), <= --max-mb each
      entries: cards/<set>/<leaf>.png, packs/<set>/<file>.png, misc/card_back.png (from "back of cards/card_back.png")
  manifest.json   {"version", "folder": "PKMNTCGART", "totalSize", "cards", "packs",
                   "files": [{"name", "url", "sha256", "size"}]}

The API installs the bundles into <game>/resourcepacks/PKMNTCGART/assets/masterball/textures/... (a valid resource
pack, read directly by the API) only after the player agrees to download them.

Checks against the catalog (data/masterball/cards/catalog.json) that no image is missing and warns about extra ones.

To publish (GitHub Releases of T4V00/pkmn-tcg-art):
  1. Upload the zips and manifest.json as files of a release (mark it as the latest release).
  2. Each zip's "url" is relative to the manifest, so they just need to be together. The API reads
     https://github.com/T4V00/pkmn-tcg-art/releases/latest/download/manifest.json (ApiConfig.DEFAULT_MANIFEST_URL).
  Change --version when the images change: players with the art installed are offered the update and only download
  the bundles whose sha256 changed (keep the file order stable so unchanged bundles stay identical).

Usage: python tools/build_image_bundles.py <images folder> <output folder> [--version 2026-11-24] [--max-mb 250]
"""
import argparse
import datetime
import hashlib
import json
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CATALOG = ROOT / "common/src/main/resources/data/masterball/cards/catalog.json"
# API 1.0: only the purged 0.8 Pocket ids (CardCatalog.REMOVED_SETS) are never packaged; the new tcgp_* sets are
POCKET_SETS = {"gapex", "misland", "mrising", "cblaze"}
FOLDER = "PKMNTCGART"
# fixed timestamp: the same images always give the same zip (and sha256), so updates skip unchanged bundles
ZIP_DATE = (2026, 1, 1, 0, 0, 0)


def add(z, path, arcname):
    info = zipfile.ZipInfo(arcname, date_time=ZIP_DATE)
    info.compress_type = zipfile.ZIP_STORED
    info.external_attr = 0o644 << 16
    z.writestr(info, path.read_bytes())


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("images")
    ap.add_argument("out")
    ap.add_argument("--version", default=datetime.date.today().isoformat())
    ap.add_argument("--max-mb", type=float, default=250)
    args = ap.parse_args()
    src, out = Path(args.images), Path(args.out)
    out.mkdir(parents=True, exist_ok=True)

    cat = json.loads(CATALOG.read_text(encoding="utf-8"))["sets"]
    cat = {k: s for k, s in cat.items() if k not in POCKET_SETS}  # API 1.0: tcgp_* Pocket sets included
    images = sorted(p for p in list((src / "cards").glob("*/*.png")) + list((src / "packs").glob("*/*.png"))
                    if p.parent.name not in POCKET_SETS)
    have_cards = {(p.parent.name, p.stem) for p in images if p.parts[-3] == "cards"}
    want = {(s, leaf) for s, info in cat.items() for leaf in info["cards"]}
    # API 1.0: cards marked "tex": false use the generated art; a missing image is only a warning for the others
    no_tex = {(s, leaf) for s, info in cat.items() for leaf, c in info["cards"].items() if c.get("tex") is False}
    missing, extra = sorted(want - have_cards - no_tex), sorted(have_cards - want)
    if missing:
        print(f"WARNING: {len(missing)} catalog cards without an image, e.g. {missing[:5]}")
    if no_tex - have_cards:
        print(f"Note: {len(no_tex - have_cards)} cards marked \"tex\": false have no image (generated art)")
    if extra:
        print(f"Warning: {len(extra)} images not in the catalog (included anyway), e.g. {extra[:5]}")
    for s, info in cat.items():
        if not (src / "packs" / s / f"sealed_{info['pack']}.png").exists():
            print(f"WARNING: missing packs/{s}/sealed_{info['pack']}.png")

    # (file, name inside the zip)
    files = [(p, p.relative_to(src).as_posix()) for p in images]
    back = src / "back of cards" / "card_back.png"
    if back.is_file():
        files.insert(0, (back, "misc/card_back.png"))
    else:
        print('Note: no "back of cards/card_back.png": the bundles have no official card back')

    limit = int(args.max_mb * 1024 ** 2)
    parts, current, size = [], [], 0
    for p, name in files:
        n = p.stat().st_size
        if n > limit:
            print(f"WARNING: {name} alone is bigger than --max-mb")
        if current and size + n > limit:
            parts.append(current)
            current, size = [], 0
        current.append((p, name))
        size += n
    if current:
        parts.append(current)

    for old in out.glob("masterball-images-*.zip"):
        old.unlink()
    manifest = {"version": args.version, "folder": FOLDER, "totalSize": 0, "cards": len(have_cards),
                "packs": sum(1 for p in images if p.parts[-3] == "packs"), "files": []}
    for i, group in enumerate(parts, 1):
        name = f"masterball-images-{i}.zip"
        zp = out / name
        with zipfile.ZipFile(zp, "w", compression=zipfile.ZIP_STORED, allowZip64=True) as z:
            for p, arc in group:
                add(z, p, arc)
        h = hashlib.sha256()
        with open(zp, "rb") as f:
            for chunk in iter(lambda: f.read(1 << 20), b""):
                h.update(chunk)
        zsize = zp.stat().st_size
        manifest["files"].append({"name": name, "url": name, "sha256": h.hexdigest(), "size": zsize})
        manifest["totalSize"] += zsize
        print(f"{name}: {len(group)} images, {zsize / 1024 ** 2:.0f} MB")
    (out / "manifest.json").write_text(json.dumps(manifest, indent=1), encoding="utf-8")
    print(f"manifest.json: version {args.version}, {manifest['cards']} cards, {manifest['packs']} packs, "
          f"{len(parts)} bundles, {manifest['totalSize'] / 1024 ** 3:.2f} GB -> {out}")


if __name__ == "__main__":
    main()

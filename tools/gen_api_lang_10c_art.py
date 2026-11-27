#!/usr/bin/env python3
"""1.0 beta 3 (art): the few words printed INTO the generated "Original art" card faces
(dev.masterball.api.client.art.OriginalArt). They are drawn with a tiny uppercase pixel font: keep them short,
plain letters (accents are stripped when drawing).

Usage: python tools/gen_api_lang_10c_art.py  (updates/inserts the keys in es_es.json and en_us.json)
NOTE: tools/gen_api_lang.py rewrites the API lang files in full; run this script again after it.
"""
import json
from pathlib import Path

LANG = Path(__file__).resolve().parent.parent / "common/src/main/resources/assets/masterball/lang"

T = {
    "masterball.art.hp": ("PS", "HP"),
    "masterball.art.trainer": ("ENTRENADOR", "TRAINER"),
    "masterball.art.supporter": ("PARTIDARIO", "SUPPORTER"),
    "masterball.art.item": ("OBJETO", "ITEM"),
    "masterball.art.tool": ("HERRAMIENTA", "POKEMON TOOL"),
    "masterball.art.stadium": ("ESTADIO", "STADIUM"),
    "masterball.art.energy": ("ENERGÍA", "ENERGY"),
}


def main():
    for f, i in (("es_es.json", 0), ("en_us.json", 1)):
        p = LANG / f
        d = json.loads(p.read_text(encoding="utf-8"))
        for k, v in T.items():
            d[k] = v[i]
        p.write_text(json.dumps(dict(sorted(d.items())), ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    print(len(T), "texts")


if __name__ == "__main__":
    main()

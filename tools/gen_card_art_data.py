#!/usr/bin/env python3
"""Per-card data for the procedural "Original art" card faces (dev.masterball.api.client.art.OriginalArt).

Writes common/src/main/resources/data/masterball/cards/art.json:
    {"source": "...", "cards": {"<set>/<leaf>": "<code>", ...}}
code = one letter for the kind of card, then extra data:
    P<type><hp>  Pokemon (type letter + HP, HP may be missing)       e.g. "PR120", "PW"
    E<type>      Energy (type it provides, C for special energies)  e.g. "ER"
    S            Supporter          I  Item          T  Pokemon Tool
    A            Stadium            X  Trainer of unknown subtype
type letters: G grass, R fire, W water, L lightning, P psychic, F fighting, D darkness, M metal,
              N dragon, Y fairy, C colorless.

Sources, in order (no images, only card facts):
  0. API 1.0: tools/card_facts.json, written by tools/gen_catalog_v2.py for the cards it added (TCGdex category /
     types / HP, Pocket db element / health); the 0.x cards are not in it, so their codes do not change;
  1. the PTCG engine card definitions (vendor/twinleafgg/ptcg-server/src/sets/**/*.ts), joined through
     tcgshop's data/tcgshop/tcgshop_ptcg/cards.json (item id -> engine full name);
  2. tcgshop's data/tcgshop/tcgshop_species/cards.json (item id -> species) + the Cobblemon jar's species
     primary type (optional: pass the jar path, default = the instance's mods/Cobblemon-*.jar);
  3. the card name (Energy / trainer keywords).

Usage: python tools/gen_card_art_data.py [cobblemon.jar]
"""
import json
import re
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DEV = ROOT.parent
CATALOG = ROOT / "common/src/main/resources/data/masterball/cards/catalog.json"
OUT = ROOT / "common/src/main/resources/data/masterball/cards/art.json"
PTCG_MAP = DEV / "tcgshop/common/src/main/resources/data/tcgshop/tcgshop_ptcg/cards.json"
SPECIES_MAP = DEV / "tcgshop/common/src/main/resources/data/tcgshop/tcgshop_species/cards.json"
SETS = DEV / "vendor/twinleafgg/ptcg-server/src/sets"
FACTS = ROOT / "tools/card_facts.json"  # API 1.0: codes of the cards added by gen_catalog_v2.py

TYPE_LETTER = {"GRASS": "G", "FIRE": "R", "WATER": "W", "LIGHTNING": "L", "PSYCHIC": "P", "FIGHTING": "F",
               "DARK": "D", "DARKNESS": "D", "METAL": "M", "COLORLESS": "C", "FAIRY": "Y", "DRAGON": "N",
               "G": "G", "R": "R", "W": "W", "L": "L", "P": "P", "F": "F", "D": "D", "M": "M", "C": "C", "Y": "Y", "N": "N"}
TRAINER_LETTER = {"SUPPORTER": "S", "ITEM": "I", "TOOL": "T", "STADIUM": "A"}
# Cobblemon (video game) primary type -> TCG type
GAME_TYPE = {"fire": "R", "water": "W", "ice": "W", "grass": "G", "bug": "G", "electric": "L", "psychic": "P",
             "ghost": "P", "poison": "P", "fighting": "F", "rock": "F", "ground": "F", "dark": "D", "steel": "M",
             "dragon": "N", "fairy": "Y", "normal": "C", "flying": "C"}
ENERGY_WORD = [("Grass", "G"), ("Fire", "R"), ("Water", "W"), ("Lightning", "L"), ("Psychic", "P"),
               ("Fighting", "F"), ("Darkness", "D"), ("Dark", "D"), ("Metal", "M"), ("Fairy", "Y"), ("Dragon", "N")]
ITEM_WORDS = re.compile(r"\b(Ball|Potion|Switch|Rod|Candy|Stone|Scope|Gear|Catcher|Stretcher|Vessel|Capsule|Machine|"
                        r"Berry|Bag|Box|Device|Phone|Pass|Ticket|Glasses|Pad|Spray|Radar|Bell|Fossil|Scroll|Lure|"
                        r"Net|Whistle|Recycler|Retrieval|Search|Removal|Restore|Heal|Revive|Card|Dex|Pokedex|Bike|"
                        r"Cart|Hammer|Crystal|Lens|Map|Tablet|Shard|Orb|Coin|Ark|Loto|Sticker|Flute|Water|Up)\b", re.I)
TOOL_WORDS = re.compile(r"\b(Belt|Band|Cape|Helmet|Charm|Vest|Headband|Goggles|Amulet|Booster|Tool|Gloves|Boots|"
                        r"Mask|Guard|Cushion|Weight|Cord|Leftovers|Bandana)\b", re.I)
STADIUM_WORDS = re.compile(r"\b(Stadium|Tower|Town|City|Gym|Lab|Laboratory|Ruins|Island|Forest|Mountain|Lake|Cave|"
                           r"Field|Park|Garden|Temple|Castle|Academy|Factory|Mansion|Village|Path|Road|Plaza|Hall|"
                           r"Court|Arena|Space|Sky|Sea|Valley|Hill|Market|Pier|Ground|Grounds|Center|Centre)\b", re.I)
SUPPORTER_WORDS = re.compile(r"('s\b|\bProfessor\b|\bBoss\b|\bGrunt\b|\bResearch\b|\bOrders\b|\bTeam\b|\bTrainer\b|"
                             r"\bHelper\b|\bBreeder\b|\bScientist\b|\bNurse\b|\bLeader\b)", re.I)


def parse_engine():
    """class name -> dict (parent, fullName, kind fields) for every engine card class."""
    classes = {}
    by_full = {}
    head = re.compile(r"export\s+class\s+(\w+)\s+extends\s+(\w+)")
    for f in SETS.rglob("*.ts"):
        try:
            text = f.read_text(encoding="utf-8", errors="replace")
        except OSError:
            continue
        parts = head.split(text)
        # parts = [pre, name, parent, body, name, parent, body, ...]
        for i in range(1, len(parts) - 2, 3):
            name, parent, body = parts[i], parts[i + 1], parts[i + 2]
            d = {"parent": parent}
            m = re.search(r"\bfullName\s*(?::\s*string)?\s*=\s*['\"`](.+?)['\"`]", body)
            if m:
                d["full"] = m.group(1)
            m = re.search(r"\bcardType\s*(?::[^=;]+)?=\s*\[?\s*(?:CardType\.)?([A-Z]+)\b", body)
            if m and m.group(1) in TYPE_LETTER:
                d["type"] = TYPE_LETTER[m.group(1)]
            m = re.search(r"\bhp\s*(?::\s*number)?\s*=\s*(\d+)", body)
            if m:
                d["hp"] = m.group(1)
            m = re.search(r"\b_?trainerType\s*(?::[^=;]+)?=\s*TrainerType\.([A-Z]+)", body)
            if m:
                d["trainer"] = m.group(1)
            m = re.search(r"\bprovides\s*(?::[^=;]+)?=\s*\[\s*(?:CardType\.)?([A-Z]+)\b", body)
            if m and m.group(1) in TYPE_LETTER:
                d["provides"] = TYPE_LETTER[m.group(1)]
            classes.setdefault(name, d)
            if "full" in d:
                by_full.setdefault(d["full"], name)
    return classes, by_full


def resolve(classes, name, depth=0):
    """Engine card code for a class, following 'extends' to fill what the reprint class does not redeclare."""
    d = classes.get(name)
    if d is None or depth > 8:
        return None
    parent = d["parent"]
    base = None
    if parent not in ("PokemonCard", "TrainerCard", "EnergyCard"):
        base = resolve(classes, parent, depth + 1)
    kind = {"PokemonCard": "P", "TrainerCard": "T", "EnergyCard": "E"}.get(parent) or (base or {}).get("kind")
    if kind is None:
        return None
    out = dict(base or {})
    out["kind"] = kind
    for k in ("type", "hp", "trainer", "provides"):
        if k in d:
            out[k] = d[k]
    return out


def code_from_engine(e):
    if e["kind"] == "P":
        return "P" + e.get("type", "C") + e.get("hp", "")
    if e["kind"] == "E":
        return "E" + e.get("provides", "C")
    # the engine's TrainerCard defaults to ITEM; old-era trainers (no subtypes back then) keep that default
    return TRAINER_LETTER.get(e.get("trainer", "ITEM"), "X")


def game_types(jar):
    out = {}
    if not jar:
        return out
    try:
        z = zipfile.ZipFile(jar)
    except OSError:
        return out
    for n in z.namelist():
        if not re.match(r"^data/cobblemon/species/[^/]+/[^/]+\.json$", n):
            continue
        try:
            d = json.loads(z.read(n))
        except Exception:  # noqa: BLE001
            continue
        if d.get("name"):
            out[d["name"].lower().replace(" ", "_")] = d.get("primaryType", "normal")
    return out


def code_from_name(name):
    clean = re.sub(r"\s+(HR|SIR|IR|UR|SR|ETB|Promo)$", "", name.strip())
    if re.search(r"\bEnergy$", clean) or re.match(r"^Basic \w+ Energy", clean):
        for w, t in ENERGY_WORD:
            if re.search(rf"\b{w}\b", clean):
                return "E" + t
        return "EC"
    if TOOL_WORDS.search(clean):
        return "T"
    if STADIUM_WORDS.search(clean):
        return "A"
    if SUPPORTER_WORDS.search(clean):
        return "S"
    if ITEM_WORDS.search(clean):
        return "I"
    return "X"


def main():
    jar = sys.argv[1] if len(sys.argv) > 1 else None
    if jar is None:
        mods = DEV.parent / "mods"
        found = sorted(mods.glob("Cobblemon-fabric-*.jar")) if mods.is_dir() else []
        jar = str(found[-1]) if found else None
    catalog = json.loads(CATALOG.read_text(encoding="utf-8"))
    ptcg = json.loads(PTCG_MAP.read_text(encoding="utf-8")) if PTCG_MAP.exists() else {}
    species = json.loads(SPECIES_MAP.read_text(encoding="utf-8")) if SPECIES_MAP.exists() else {}
    classes, by_full = parse_engine() if SETS.is_dir() else ({}, {})
    gtypes = game_types(jar)
    facts = json.loads(FACTS.read_text(encoding="utf-8"))["cards"] if FACTS.exists() else {}
    print(f"engine classes {len(classes)}, full names {len(by_full)}, species types {len(gtypes)}, facts {len(facts)}")

    cards = {}
    stats = {"facts": 0, "engine": 0, "species": 0, "name": 0}
    for set_id, s in catalog["sets"].items():
        for leaf, c in s["cards"].items():
            item = f"masterball:{set_id}/cards/{leaf}"
            name = c.get("n") or leaf
            code = facts.get(f"{set_id}/{leaf}")  # API 1.0: TCGdex / Pocket db facts of new cards
            if code is not None:
                cards[f"{set_id}/{leaf}"] = code
                stats["facts"] += 1
                continue
            full = ptcg.get(item)
            if full and full in by_full:
                e = resolve(classes, by_full[full])
                if e:
                    code = code_from_engine(e)
                    if code == "I" and code_from_name(name) == "S":
                        code = "S"  # e.g. old "Professor Oak" printed before trainer subtypes existed
                    stats["engine"] += 1
            if code is None and item in species:
                t = GAME_TYPE.get(gtypes.get(species[item], ""), None)
                if t is not None or not gtypes:
                    code = "P" + (t or "C")
                    stats["species"] += 1
            if code is None:
                code = code_from_name(name)
                stats["name"] += 1
            cards[f"{set_id}/{leaf}"] = code
    OUT.write_text(json.dumps({"source": "Card kind/type/HP facts only (no images): PTCG engine definitions, "
                                         "Cobblemon species types and card names. tools/gen_card_art_data.py",
                               "cards": cards}, separators=(",", ":"), sort_keys=True) + "\n", encoding="utf-8")
    kinds = {}
    for v in cards.values():
        kinds[v[0]] = kinds.get(v[0], 0) + 1
    print("cards:", len(cards), stats, kinds)


if __name__ == "__main__":
    main()

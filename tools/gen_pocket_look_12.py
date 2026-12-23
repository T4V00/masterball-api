#!/usr/bin/env python3
"""
API 1.2.0 (tcgshop 2.2.0 "pocketlook"): the small original textures of the TCG Pocket look.

  * textures/misc/pocket_sheen.png  128 x 64  a diagonal holographic light band, periodic every 64 px in x, so the item
                                              renderer slides a 0.5-wide UV window across it (no texture wrap needed).
  * textures/misc/pocket_marks.png   80 x 16  five 16 x 16 cells: solid white (tinted quads), diamond, star, crown,
                                              shiny sparkle (the Pocket rarity row drawn on generated faces).
  * textures/misc/pocket_pill.png    32 x 12  the cyan -> violet "POCKET" tag drawn top-right on Pocket cards in GUI slots.

Everything is drawn here from simple shapes (no external image). Usage:
    python -I -X utf8 tools/gen_pocket_look_12.py      (standard library only; idempotent)
"""
import colorsys
import math
import struct
import zlib
from pathlib import Path

PROJECT = Path(__file__).resolve().parent.parent
MISC = PROJECT / "common" / "src" / "main" / "resources" / "assets" / "masterball" / "textures" / "misc"


def write_png(path, w, h, px):
    """px: list of (r, g, b, a) rows-major, len w*h."""
    raw = bytearray()
    for y in range(h):
        raw.append(0)
        for x in range(w):
            r, g, b, a = px[y * w + x]
            raw += bytes((max(0, min(255, int(round(r)))), max(0, min(255, int(round(g)))),
                          max(0, min(255, int(round(b)))), max(0, min(255, int(round(a))))))

    def chunk(tag, data):
        c = struct.pack(">I", len(data)) + tag + data
        return c + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    png = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0))
    png += chunk(b"IDAT", zlib.compress(bytes(raw), 9)) + chunk(b"IEND", b"")
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(png)


# ------------------------------------------------------------------------------------------------ sheen

def sheen():
    w, h, period = 128, 64, 64
    px = []
    for y in range(h):
        for x in range(w):
            d = (x + y * 0.6) % period
            core = math.exp(-((d - 30) / 5.5) ** 2)
            second = 0.38 * math.exp(-((d - 45) / 2.6) ** 2)
            haze = 0.10 * math.exp(-((d - 30) / 16.0) ** 2)
            a = min(1.0, core * 0.85 + second + haze)
            # holographic tint: hue drifts along the band (cyan -> violet -> pink), white in the core
            hue = (0.52 + 0.25 * ((d / period) + y / (h * 3.0))) % 1.0
            r, g, b = colorsys.hsv_to_rgb(hue, 0.45, 1.0)
            k = min(1.0, core * 1.2)
            r, g, b = (r + (1 - r) * k) * 255, (g + (1 - g) * k) * 255, (b + (1 - b) * k) * 255
            px.append((r, g, b, a * 255))
    write_png(MISC / "pocket_sheen.png", w, h, px)


# ------------------------------------------------------------------------------------------------ marks

def inside_poly(x, y, pts):
    c = False
    n = len(pts)
    for i in range(n):
        x1, y1 = pts[i]
        x2, y2 = pts[(i + 1) % n]
        if (y1 > y) != (y2 > y) and x < (x2 - x1) * (y - y1) / (y2 - y1) + x1:
            c = not c
    return c


def star_pts(cx, cy, n, ro, ri, rot=-math.pi / 2):
    pts = []
    for i in range(n * 2):
        r = ro if i % 2 == 0 else ri
        a = rot + i * math.pi / n
        pts.append((cx + math.cos(a) * r, cy + math.sin(a) * r))
    return pts


def cell(shape, fill, edge, ss=4):
    """16x16 cell: shape(x, y) -> bool in cell pixel space; anti-aliased with a 1 px dark edge."""
    out = []
    for y in range(16):
        for x in range(16):
            inner = outer = 0
            for sy in range(ss):
                for sx in range(ss):
                    fx, fy = x + (sx + 0.5) / ss, y + (sy + 0.5) / ss
                    if shape(fx, fy):
                        outer += 1
                        # inset test: all 4 neighbours at 0.9 px are inside too -> fill, else edge
                        if all(shape(fx + dx, fy + dy) for dx, dy in ((0.9, 0), (-0.9, 0), (0, 0.9), (0, -0.9))):
                            inner += 1
            n = ss * ss
            if outer == 0:
                out.append((0, 0, 0, 0))
                continue
            t = inner / max(1, outer)
            col = tuple(edge[i] + (fill[i] - edge[i]) * t for i in range(3))
            # vertical gloss: lighter top half
            gl = max(0.0, 0.25 - y / 16 * 0.35)
            col = tuple(c + (255 - c) * gl for c in col)
            out.append((col[0], col[1], col[2], 255 * outer / n))
    return out


def marks():
    w, h = 80, 16
    cells = []
    cells.append([(255, 255, 255, 255)] * 256)                                      # 0: solid white
    diamond = [(8, 1.5), (14, 8), (8, 14.5), (2, 8)]
    cells.append(cell(lambda x, y: inside_poly(x, y, diamond), (214, 240, 255), (32, 52, 86)))  # 1: diamond
    star = star_pts(8, 8.6, 5, 7.2, 3.0)
    cells.append(cell(lambda x, y: inside_poly(x, y, star), (255, 214, 74), (98, 62, 8)))       # 2: star
    crown = [(1.5, 13.5), (1.5, 5), (5, 9), (8, 2.5), (11, 9), (14.5, 5), (14.5, 13.5)]
    cells.append(cell(lambda x, y: inside_poly(x, y, crown), (255, 206, 60), (96, 56, 6)))      # 3: crown
    spark = star_pts(8, 8, 4, 7.6, 2.9)
    cells.append(cell(lambda x, y: inside_poly(x, y, spark), (255, 246, 214), (170, 90, 150)))  # 4: shiny sparkle
    px = []
    for y in range(h):
        for x in range(w):
            c = cells[x // 16]
            px.append(c[y * 16 + (x % 16)])
    write_png(MISC / "pocket_marks.png", w, h, px)


# ------------------------------------------------------------------------------------------------ pill

FONT3x5 = {
    "P": ["111", "101", "111", "100", "100"],
    "O": ["111", "101", "101", "101", "111"],
    "C": ["111", "100", "100", "100", "111"],
    "K": ["101", "101", "110", "101", "101"],
    "E": ["111", "100", "110", "100", "111"],
    "T": ["111", "010", "010", "010", "010"],
}


def pill():
    w, h = 32, 12
    px = [(0, 0, 0, 0)] * (w * h)
    c0, c1, edge = (127, 216, 255), (185, 140, 255), (42, 62, 102)
    for y in range(h):
        for x in range(w):
            # rounded ends: radius 6 (half the height)
            cx = min(max(x + 0.5, 6), w - 6)
            d = math.hypot(x + 0.5 - cx, y + 0.5 - 6)
            if d > 6:
                continue
            t = x / (w - 1)
            col = [c0[i] + (c1[i] - c0[i]) * t for i in range(3)]
            if y < 4:
                col = [c + (255 - c) * 0.30 for c in col]  # gloss
            if d > 5:
                col = list(edge)
            px[y * w + x] = (col[0], col[1], col[2], 255)
    text, x0, y0 = "POCKET", 4, 3
    ink = (11, 22, 48, 255)
    for ch in text:
        g = FONT3x5[ch]
        for gy in range(5):
            for gx in range(3):
                if g[gy][gx] == "1":
                    px[(y0 + gy) * w + x0 + gx] = ink
        x0 += 4
    write_png(MISC / "pocket_pill.png", w, h, px)


if __name__ == "__main__":
    sheen()
    marks()
    pill()
    print("pocket look textures written to", MISC)

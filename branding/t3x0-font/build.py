#!/usr/bin/env python3
"""Builds the t3x0 pixel fonts from glyphs.txt.

  t3x0.ttf       proportional, for the launcher's interface
  t3x0-Mono.ttf  every glyph in an 8-pixel cell, for the terminal and the keyboard

Usage: python3 build.py [outdir]     (needs fontTools: pip install fonttools)

Accented Latin letters are composed from a base letter and a mark; box drawing and block
elements are generated to fill the mono cell, so lines and blocks join across cells.
"""
import os
import sys
import unicodedata

from fontTools.fontBuilder import FontBuilder
from fontTools.pens.ttGlyphPen import TTGlyphPen

HERE = os.path.dirname(os.path.abspath(__file__))
U = 128            # font units per pixel
EM = 16 * U        # 16 pixels per em
ASC = 13           # pixels above the baseline: 10 for a capital, 3 for its accent
DESC = 4           # pixels below
CELL = 8           # mono advance, pixels
VERSION = "1.000"


# ---- glyph drawings ---------------------------------------------------------------------------

def parse(path):
    """{(char, mono): (top, rows)} from glyphs.txt."""
    out, key, top, rows = {}, None, 0, []

    def flush():
        if key is not None:
            out[key] = (top, rows)

    for raw in open(path, encoding="utf-8"):
        line = raw.rstrip("\n")
        if line.startswith("== "):
            flush()
            parts = line[3:].split()
            ch = parts[0]
            if ch.startswith("U+"):
                ch = chr(int(ch[2:], 16))
            top = 0
            mono = False
            for p in parts[1:]:
                if p.startswith("@"):
                    top = int(p[1:])
                elif p == "mono":
                    mono = True
            key, rows = (ch, mono), []
        elif key is None or not line.strip():
            continue
        else:
            rows.append(line.strip())
    flush()
    return out


def cells(top, rows):
    """Ink pixels as (x, y) with y up from the baseline, and the drawing's width."""
    width = max(len(r) for r in rows)
    ink = set()
    for i, r in enumerate(rows):
        y = 9 - (top + i)
        for x, c in enumerate(r):
            if c == "#":
                ink.add((x, y))
    return ink, width


# ---- accents ----------------------------------------------------------------------------------

def bitmap(*rows):
    return [r for r in rows]

MARKS_ABOVE = {
    0x0300: bitmap("##.", ".##"),
    0x0301: bitmap(".##", "##."),
    0x0302: bitmap(".####.", "##..##"),
    0x0303: bitmap(".##.##", "##.##."),
    0x0308: bitmap("##..##", "##..##"),
    0x030A: bitmap(".##.", "#..#", ".##."),
    0x030C: bitmap("##..##", ".####."),
    0x0304: bitmap("######",),
    0x0306: bitmap("#..#", ".##."),
    0x0307: bitmap("##", "##"),
    0x030B: bitmap(".##.##", "##.##."),
}
MARKS_BELOW = {
    0x0327: (bitmap(".##", "##."), "center"),
    0x0328: (bitmap("##.", ".##"), "right"),
}
DOTLESS = {"i": "ı", "j": "ȷ"}
ALIASES = {"Đ": "Ð", "ĸ": "κ"}


def compose(ch, base_ink, base_w):
    """The base letter's ink with the marks of ch's decomposition, or None."""
    d = unicodedata.normalize("NFD", ch)
    if len(d) < 2:
        return None
    ink = set(base_ink)
    xs = [x for x, _ in base_ink]
    lo, hi = (min(xs), max(xs)) if xs else (0, base_w - 1)
    top_y = max(y for _, y in base_ink) if base_ink else 7
    bottom = 0
    for m in d[1:]:
        cp = ord(m)
        if cp in MARKS_ABOVE:
            rows = MARKS_ABOVE[cp]
            w = len(rows[0])
            x0 = lo + (hi - lo + 1 - w) // 2
            gap = 0 if cp == 0x030A else 1
            for i, r in enumerate(rows):
                y = top_y + gap + len(rows) - i
                for x, c in enumerate(r):
                    if c == "#":
                        ink.add((x0 + x, y))
            top_y += gap + len(rows)
        elif cp in MARKS_BELOW:
            rows, where = MARKS_BELOW[cp]
            w = len(rows[0])
            x0 = hi - w + 1 if where == "right" else lo + (hi - lo + 1 - w) // 2
            for i, r in enumerate(rows):
                y = bottom - 1 - i
                for x, c in enumerate(r):
                    if c == "#":
                        ink.add((x0 + x, y))
        else:
            return None
    return ink


# ---- generated mono shapes: box drawing and blocks ---------------------------------------------

Y0, Y1 = -DESC, ASC          # the mono cell, rows y in [Y0, Y1)
CX, CY = 3, 4                # light lines: columns 3-4, rows 4-5


def box(name):
    """Ink for a BOX DRAWINGS character, from the arms its Unicode name lists."""
    spec = name[len("BOX DRAWINGS "):]
    if "DIAGONAL" in spec:
        return None
    for w in (" TRIPLE DASH", " QUADRUPLE DASH", " DOUBLE DASH"):
        spec = spec.replace(w, "")
    spec = spec.replace(" ARC", "")
    arms, weight = {}, "LIGHT"
    for seg in spec.split(" AND "):
        words = seg.split()
        seg_weight = next((w for w in words if w in ("LIGHT", "HEAVY", "DOUBLE", "SINGLE")), None)
        if seg_weight:
            weight = "LIGHT" if seg_weight == "SINGLE" else seg_weight
        for w in words:
            dirs = {"UP": ["UP"], "DOWN": ["DOWN"], "LEFT": ["LEFT"], "RIGHT": ["RIGHT"],
                    "VERTICAL": ["UP", "DOWN"], "HORIZONTAL": ["LEFT", "RIGHT"]}.get(w, [])
            for dd in dirs:
                arms[dd] = weight
    if not arms:
        return None
    ink = set()

    def fill(x0, x1, y0, y1):
        for x in range(x0, x1 + 1):
            for y in range(y0, y1 + 1):
                ink.add((x, y))

    cols = {"LIGHT": [(CX, CX + 1)], "HEAVY": [(CX - 1, CX + 2)], "DOUBLE": [(CX - 1, CX - 1), (CX + 2, CX + 2)]}
    rows = {"LIGHT": [(CY, CY + 1)], "HEAVY": [(CY - 1, CY + 2)], "DOUBLE": [(CY - 1, CY - 1), (CY + 2, CY + 2)]}
    for arm, wt in arms.items():
        if arm in ("UP", "DOWN"):
            for a, b in cols[wt]:
                if arm == "UP":
                    fill(a, b, CY - 1 if wt == "DOUBLE" else CY, Y1 - 1)
                else:
                    fill(a, b, Y0, CY + 2 if wt == "DOUBLE" else CY + 1)
        else:
            for a, b in rows[wt]:
                if arm == "RIGHT":
                    fill(CX - 1 if wt == "DOUBLE" else CX, CELL - 1, a, b)
                else:
                    fill(0, CX + 2 if wt == "DOUBLE" else CX + 1, a, b)
    return ink


def block(cp):
    """Ink for a block element U+2580..U+259F, filling the whole mono cell."""
    H = Y1 - Y0

    def rect(x0, x1, y0, y1):
        return {(x, y) for x in range(x0, x1) for y in range(y0, y1)}

    def frac_rows(n8, from_top):
        h = round(H * n8 / 8)
        return (Y1 - h, Y1) if from_top else (Y0, Y0 + h)

    if cp == 0x2580:
        return rect(0, CELL, *frac_rows(4, True))
    if 0x2581 <= cp <= 0x2588:
        return rect(0, CELL, *frac_rows(cp - 0x2580, False))
    if 0x2589 <= cp <= 0x258F:
        w = round(CELL * (0x2590 - cp) / 8)
        return rect(0, w, Y0, Y1)
    if cp == 0x2590:
        return rect(CELL // 2, CELL, Y0, Y1)
    if cp in (0x2591, 0x2592, 0x2593):
        keep = {0x2591: lambda x, y: x % 2 == 0 and y % 2 == 0,
                0x2592: lambda x, y: (x + y) % 2 == 0,
                0x2593: lambda x, y: not (x % 2 == 1 and y % 2 == 1)}[cp]
        return {(x, y) for x in range(CELL) for y in range(Y0, Y1) if keep(x, y)}
    if cp == 0x2594:
        return rect(0, CELL, *frac_rows(1, True))
    if cp == 0x2595:
        return rect(CELL - 1, CELL, Y0, Y1)
    midy = Y0 + H // 2
    q = {"UL": rect(0, 4, midy, Y1), "UR": rect(4, CELL, midy, Y1),
         "LL": rect(0, 4, Y0, midy), "LR": rect(4, CELL, Y0, midy)}
    quads = {0x2596: ["LL"], 0x2597: ["LR"], 0x2598: ["UL"], 0x2599: ["UL", "LL", "LR"],
             0x259A: ["UL", "LR"], 0x259B: ["UL", "UR", "LL"], 0x259C: ["UL", "UR", "LR"],
             0x259D: ["UR"], 0x259E: ["UR", "LL"], 0x259F: ["UR", "LL", "LR"]}.get(cp)
    if quads:
        ink = set()
        for k in quads:
            ink |= q[k]
        return ink
    return None


# ---- pixels to outlines -----------------------------------------------------------------------

def outline(ink):
    """Closed contours around the ink, clockwise outside and anticlockwise round holes."""
    edges = {}
    for (x, y) in ink:
        if (x, y + 1) not in ink:
            edges.setdefault((x, y + 1), []).append((x + 1, y + 1))
        if (x + 1, y) not in ink:
            edges.setdefault((x + 1, y + 1), []).append((x + 1, y))
        if (x, y - 1) not in ink:
            edges.setdefault((x + 1, y), []).append((x, y))
        if (x - 1, y) not in ink:
            edges.setdefault((x, y), []).append((x, y + 1))
    contours = []
    while edges:
        start = next(iter(edges))
        path, cur, prev_dir = [start], start, None
        while True:
            outs = edges[cur]
            if len(outs) > 1 and prev_dir is not None:
                # Two ways on where pixels touch corner to corner: turn right, keeping each
                # pixel run its own contour.
                def turn(p):
                    d = (p[0] - cur[0], p[1] - cur[1])
                    return prev_dir[0] * d[1] - prev_dir[1] * d[0]
                outs.sort(key=turn)
            nxt = outs.pop(0)
            if not outs:
                del edges[cur]
            prev_dir = (nxt[0] - cur[0], nxt[1] - cur[1])
            cur = nxt
            if cur == start:
                break
            path.append(cur)
        # Drop points in the middle of straight runs.
        simple = []
        n = len(path)
        for i, p in enumerate(path):
            a, c = path[i - 1], path[(i + 1) % n]
            if (p[0] - a[0]) * (c[1] - p[1]) != (p[1] - a[1]) * (c[0] - p[0]):
                simple.append(p)
        contours.append(simple)
    return contours


def ttglyph(ink, dx):
    pen = TTGlyphPen(None)
    for c in outline(ink):
        pen.moveTo(((c[0][0] + dx) * U, c[0][1] * U))
        for p in c[1:]:
            pen.lineTo(((p[0] + dx) * U, p[1] * U))
        pen.closePath()
    return pen.glyph()


def squeeze(ink, width, limit):
    """Narrows a drawing for the mono cell by dropping repeated columns, middle first."""
    while width > limit:
        cols = [frozenset(y for (x, y) in ink if x == c) for c in range(width)]
        dup = [c for c in range(1, width) if cols[c] == cols[c - 1]]
        c = min(dup, key=lambda k: abs(k - width / 2)) if dup else width - 1
        ink = {(x if x < c else x - 1, y) for (x, y) in ink if x != c}
        width -= 1
    return ink, width


# ---- fonts ------------------------------------------------------------------------------------

def collect(drawn, mono):
    """{char: (ink, width)} for one of the two fonts."""
    glyphs = {}
    for (ch, is_mono), (top, rows) in drawn.items():
        if is_mono:
            continue
        glyphs[ch] = cells(top, rows)
    if mono:
        for (ch, is_mono), (top, rows) in drawn.items():
            if is_mono:
                glyphs[ch] = cells(top, rows)
    # Accented Latin letters (Latin-1 Supplement and Latin Extended-A).
    for cp in list(range(0x00C0, 0x0180)) + [0x1E9E]:
        ch = chr(cp)
        if ch in glyphs:
            continue
        if ch in ALIASES and ALIASES[ch] in glyphs:
            glyphs[ch] = glyphs[ALIASES[ch]]
            continue
        d = unicodedata.normalize("NFD", ch)
        base = DOTLESS.get(d[0], d[0]) if len(d) > 1 else None
        if base and base in glyphs:
            ink = compose(ch, *glyphs[base])
            if ink is not None:
                glyphs[ch] = (ink, glyphs[base][1])
    # Box drawing and blocks, the whole cell wide in both fonts so they join.
    for cp in range(0x2500, 0x2580):
        try:
            name = unicodedata.name(chr(cp))
        except ValueError:
            continue
        ink = box(name)
        if ink:
            glyphs[chr(cp)] = (ink, CELL)
    for cp in range(0x2580, 0x25A0):
        ink = block(cp)
        if ink:
            glyphs[chr(cp)] = (ink, CELL)
    return glyphs


def build(family, glyphs, mono, path):
    order = [".notdef", "space"]
    cmap = {0x20: "space"}
    adv = {".notdef": CELL * U if mono else 6 * U, "space": (CELL if mono else 4) * U}
    shapes = {}
    nd = {(x, y) for x in range(5) for y in range(0, 10) if x in (0, 4) or y in (0, 9)}
    shapes[".notdef"] = (nd, 1 if mono else 0)
    shapes["space"] = (set(), 0)
    for ch in sorted(glyphs):
        if ch == " ":
            continue
        ink, width = glyphs[ch]
        name = "uni%04X" % ord(ch)
        boxy = 0x2500 <= ord(ch) < 0x25A0
        if mono and not boxy:
            if width > CELL - 1:
                ink, width = squeeze(ink, width, CELL - 1)
            dx = (CELL - width) // 2
            adv[name] = CELL * U
        elif boxy:
            dx = 0
            adv[name] = CELL * U
        else:
            dx = 0
            adv[name] = (width + 1) * U
        order.append(name)
        cmap[ord(ch)] = name
        shapes[name] = (ink, dx)

    fb = FontBuilder(EM, isTTF=True)
    fb.setupGlyphOrder(order)
    fb.setupCharacterMap(cmap)
    fb.setupGlyf({n: ttglyph(*shapes[n]) for n in order})
    metrics = {}
    glyf = fb.font["glyf"]
    for n in order:
        g = glyf[n]
        g.recalcBounds(glyf)
        metrics[n] = (adv[n], getattr(g, "xMin", 0))
    fb.setupHorizontalMetrics(metrics)
    fb.setupHorizontalHeader(ascent=ASC * U, descent=-DESC * U)
    style = "Regular"
    full = family + " " + style if family == "t3x0" else family
    fb.setupNameTable({
        "copyright": "Copyright 2026 b1ngMach1n3. t3x0, an original pixel font.",
        "familyName": family,
        "styleName": style,
        "uniqueFontIdentifier": f"{family.replace(' ', '')}-{VERSION}",
        "fullName": full,
        "psName": family.replace(" ", "") + "-" + style,
        "version": "Version " + VERSION,
        "licenseDescription": "This Font Software is licensed under the SIL Open Font License, Version 1.1.",
        "licenseInfoURL": "https://openfontlicense.org",
    })
    fb.setupOS2(sTypoAscender=ASC * U, sTypoDescender=-DESC * U, sTypoLineGap=0,
                usWinAscent=ASC * U, usWinDescent=DESC * U, sxHeight=8 * U, sCapHeight=10 * U,
                achVendID="T3X0", fsType=0)
    # Panose: a text face, monospaced (bProportion 9) for the mono cut.
    fb.font["OS/2"].panose.bFamilyType = 2
    fb.font["OS/2"].panose.bProportion = 9 if mono else 0
    fb.setupPost(isFixedPitch=1 if mono else 0, underlinePosition=-2 * U, underlineThickness=U)
    fb.font.save(path)
    return len(cmap)


def main():
    out = sys.argv[1] if len(sys.argv) > 1 else os.path.join(HERE, "out")
    os.makedirs(out, exist_ok=True)
    drawn = parse(os.path.join(HERE, "glyphs.txt"))
    n1 = build("t3x0", collect(drawn, False), False, os.path.join(out, "t3x0.ttf"))
    n2 = build("t3x0 Mono", collect(drawn, True), True, os.path.join(out, "t3x0-Mono.ttf"))
    print(f"t3x0.ttf: {n1} characters, t3x0-Mono.ttf: {n2} characters -> {out}")


if __name__ == "__main__":
    main()

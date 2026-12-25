"""Build the Magic Themer launcher artwork from the vector design in this file.

The mascot is drawn from simple flat shapes, so one set of geometry
produces the SVG artwork, the website mascot and the Android VectorDrawables.
Authoring needs Python fonttools and shapely; the app gets no new dependencies.
Run from the repository root: python qa/prepare_launcher_icon.py
Add --out DIR to write every output into DIR instead of the repository.
"""
from dataclasses import dataclass
from fnmatch import fnmatch
from pathlib import Path
import argparse
import json
import math

from fontTools.pens.basePen import BasePen
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
from fontTools.svgLib.path import parse_path
from shapely.geometry import Polygon
from shapely.ops import unary_union

ROOT = Path(__file__).resolve().parents[1]
ART = ROOT / "artwork" / "launcher"
DRAWABLE = ROOT / "app/src/main/res/drawable"
DOCS_IMAGES = ROOT / "docs" / "images"
BACKGROUND = ((0, "#2F7478"), (0.55, "#1C4F56"), (1, "#10343C"))  # Radial, light behind the head.
BACKGROUND_CENTER = (50, 44)
BACKGROUND_RADIUS = 58
RIM = "#1C474D"
CENTER = (54, 54)
SAFE_RADIUS = 33   # Android's adaptive icon safe circle has a 66dp diameter.
ART_RADIUS = 32    # Keep 1dp in reserve for launcher masks that crop tighter.
MASCOT_RIM = 1.2   # Width of the dark outline around the website mascot.
MONO_GAP = 1.5     # Transparent gap that separates overlapping parts in the themed icon.
ANDROID = "http://schemas.android.com/apk/res/android"


# ---------------------------------------------------------------- geometry --

IDENTITY = (1, 0, 0, 1, 0, 0)


def mul(*matrices):
    """Compose affine matrices; the rightmost one applies first."""
    result = IDENTITY
    for m in matrices:
        a, b, c, d, e, f = result
        A, B, C, D, E, F = m
        result = (a*A + c*B, b*A + d*B, a*C + c*D, b*C + d*D, a*E + c*F + e, b*E + d*F + f)
    return result


def move(x, y):
    return (1, 0, 0, 1, x, y)


def turn(degrees, cx=0, cy=0):
    r = math.radians(degrees)
    return mul(move(cx, cy), (math.cos(r), math.sin(r), -math.sin(r), math.cos(r), 0, 0), move(-cx, -cy))


def apply(m, x, y):
    return (m[0]*x + m[2]*y + m[4], m[1]*x + m[3]*y + m[5])


def number(value):
    text = f"{value:.2f}".rstrip("0").rstrip(".")
    return "0" if text in ("", "-0") else text


K = 0.5523  # Cubic Bezier constant for quarter ellipses.


def ellipse(cx, cy, rx, ry):
    return (f"M{cx + rx} {cy}C{cx + rx} {cy + K*ry} {cx + K*rx} {cy + ry} {cx} {cy + ry}"
            f"C{cx - K*rx} {cy + ry} {cx - rx} {cy + K*ry} {cx - rx} {cy}"
            f"C{cx - rx} {cy - K*ry} {cx - K*rx} {cy - ry} {cx} {cy - ry}"
            f"C{cx + K*rx} {cy - ry} {cx + rx} {cy - K*ry} {cx + rx} {cy}Z")


def rounded_rect(x, y, w, h, r):
    return (f"M{x + r} {y}H{x + w - r}A{r} {r} 0 0 1 {x + w} {y + r}V{y + h - r}"
            f"A{r} {r} 0 0 1 {x + w - r} {y + h}H{x + r}A{r} {r} 0 0 1 {x} {y + h - r}"
            f"V{y + r}A{r} {r} 0 0 1 {x + r} {y}Z")


def sparkle(cx, cy, r, waist=0.16):
    """Four-point star with soft concave sides."""
    w = r * waist
    return (f"M{cx} {cy - r}C{cx + w} {cy - w} {cx + w} {cy - w} {cx + r} {cy}"
            f"C{cx + w} {cy + w} {cx + w} {cy + w} {cx} {cy + r}"
            f"C{cx - w} {cy + w} {cx - w} {cy + w} {cx - r} {cy}"
            f"C{cx - w} {cy - w} {cx - w} {cy - w} {cx} {cy - r}Z")


# ------------------------------------------------------------------ paint --

@dataclass
class Shape:
    name: str
    d: str
    fill: str                    # "#RRGGBB"
    m: tuple = IDENTITY

    def path(self):
        pen = SVGPathPen(None, ntos=number)
        parse_path(self.d, TransformPen(pen, self.m))
        return pen.getCommands()


# ----------------------------------------------------------------- design --

SHIFT = move(0.0, 0.3)          # Nudges the mascot inside the 66dp safe circle.
HEAD = (53.0, 43.1)
HEAD_TILT = 7
HEAD_SCALE = 1.02
CARD = (54.5, 71.0)
CARD_TILT = -7
CARD_SIZE = (26.4, 23.0)
TILE_GAP = 1.8
TILE_MARGIN = 2.3

CREAM, CREAM_SHADE, BODY = "#F1FDE6", "#C6EFD8", "#A6DDC6"
CHIN_SHADE, PAW_SHADE = "#79BBAF", "#84C6B2"
LEAF, LEAF_SHADE = "#7CF0BE", "#3CC796"
TAIL, TAIL_SHADE = "#4FD3B6", "#27A596"
CARD_FACE, CARD_EDGE = "#FFFFFF", "#8CCBD0"
TILES = (("mint", "#3EDC9A", "#22BD80"), ("coral", "#FF8A6E", "#EE664C"),
         ("sky", "#55B7FF", "#2F95EC"), ("lilac", "#8D9BFF", "#6A78F2"))
INK, IRIS = "#0E3038", "#52DCC4"
BLUSH, TONGUE, STAR = "#FF9FAE", "#FF7F95", "#FFE29A"


def design():
    shapes = []

    def add(name, d, fill=None, m=IDENTITY, **kwargs):
        shapes.append(Shape(name, d, fill, m=mul(SHIFT, m), **kwargs))

    head_m = mul(move(*HEAD), turn(HEAD_TILT), (HEAD_SCALE, 0, 0, HEAD_SCALE, 0, 0))
    card_m = mul(move(*CARD), turn(CARD_TILT))

    # One pointed leaf behind the left shoulder, split along its vein into light and shade.
    add("leaf", "M43.6 61.4C40.8 53.0 35.0 46.0 25.2 42.9C24.4 42.7 23.8 43.3 24.0 44.1"
                "C25.2 53.9 31.0 62.4 43.6 61.4Z", LEAF)
    add("leaf-shade", "M43.6 61.4Q34.4 53.8 24.2 43.2C24.0 43.4 23.9 43.7 24.0 44.1"
                      "C25.2 53.9 31.0 62.4 43.6 61.4Z", LEAF_SHADE)

    # Ghost tail sweeping out from under the body.
    add("tail", "M46.0 76.0C52.0 83.6 63.4 84.2 71.0 79.8C78.0 75.8 82.4 68.6 82.6 62.4"
                "C82.7 60.2 80.6 59.6 79.4 61.4C75.6 67.2 68.0 70.6 58.0 70.6Z", TAIL)
    add("tail-shade", "M46.0 76.0C52.0 83.6 63.4 84.2 71.0 79.8C78.0 75.8 82.4 68.6 82.6 62.4"
                      "C82.6 61.6 82.3 61.0 81.9 60.7C79.8 69.6 70.0 78.0 46.0 76.0Z", TAIL_SHADE)

    # Plump body; the card covers most of it.
    add("body", "M40.0 54.0C35.4 59.6 34.6 67.0 37.2 72.8C39.8 78.4 46.0 80.6 53.4 80.6"
                "C61.0 80.6 67.8 78.0 70.0 71.8C71.8 66.4 70.4 59.6 66.4 54.0Z", BODY)

    # The app tile: a white card with a darker edge below it and four flat tiles.
    w, h = CARD_SIZE
    add("card-edge", rounded_rect(-w/2, -h/2 + 1.5, w, h, 6.2), CARD_EDGE, m=card_m)
    add("card", rounded_rect(-w/2, -h/2, w, h, 6.2), CARD_FACE, m=card_m)
    tw, th = (w - 2*TILE_MARGIN - TILE_GAP) / 2, (h - 2*TILE_MARGIN - TILE_GAP) / 2
    for i, (name, light, dark) in enumerate(TILES):
        x = -w/2 + TILE_MARGIN + (i % 2) * (tw + TILE_GAP)
        y = -h/2 + TILE_MARGIN + (i // 2) * (th + TILE_GAP)
        r = 2.9
        add(f"tile-{name}", rounded_rect(x, y, tw, th, r), light, m=card_m)
        # Diagonal lower-right half, cut from the same rounded square.
        k = r * (1 - math.sqrt(0.5))
        add(f"tile-shade-{name}",
            f"M{x + tw - k} {y + k}A{r} {r} 0 0 1 {x + tw} {y + r}V{y + th - r}"
            f"A{r} {r} 0 0 1 {x + tw - r} {y + th}H{x + r}A{r} {r} 0 0 1 {x + k} {y + th - k}Z",
            dark, m=card_m)

    # Mitten paws holding the card from both sides.
    for side, x, y in (("left", -w/2 - 1.0, 3.4), ("right", w/2 + 1.0, 0.2)):
        add(f"paw-shade-{side}", ellipse(x + 0.2, y + 0.8, 3.1, 2.8), PAW_SHADE, m=card_m)
        add(f"paw-{side}", ellipse(x, y, 3.1, 2.8), CREAM, m=card_m)

    # Head and tuft are one silhouette; the shade is a crescent along its right and lower edge.
    add("chin-shade", ellipse(0.3, 9.6, 12.6, 6.9), CHIN_SHADE, m=head_m)
    add("head",
        "M7.8 -13.2C14.8 -10.0 18.4 -4.8 18.4 1.3C18.4 9.9 10.9 14.9 0 14.9"
        "C-10.9 14.9 -18.4 9.9 -18.4 1.3C-18.4 -6.4 -13.5 -12.6 -6.2 -14.8"
        "C-2.2 -16.0 1.2 -17.8 4.6 -20.2C6.4 -21.5 8.5 -20.6 8.6 -18.5"
        "C8.7 -16.6 8.5 -14.9 7.8 -13.2Z", CREAM, m=head_m)
    add("head-shade",
        "M7.8 -13.2C14.8 -10.0 18.4 -4.8 18.4 1.3C18.4 9.9 10.9 14.9 0 14.9"
        "C-6.4 14.9 -11.7 13.2 -15.0 9.9C-10.6 11.9 -5.6 12.4 -0.6 12.0"
        "C9.6 11.2 15.0 6.6 15.0 -0.4C15.0 -5.4 12.4 -9.8 7.8 -13.2Z", CREAM_SHADE, m=head_m)
    add("tuft-shade", "M7.3 -20.5C8.1 -20.2 8.6 -19.5 8.6 -18.5C8.7 -16.6 8.5 -14.9 7.8 -13.2"
                      "C6.4 -14.0 5.0 -14.4 3.4 -14.6C5.8 -15.8 7.2 -17.7 7.3 -20.5Z", CREAM_SHADE, m=head_m)

    add("head-shine", ellipse(0, 0, 4.0, 1.9), "#FFFFFF", m=mul(head_m, move(-9.4, -8.4), turn(-36)))

    for side, cx in (("left", -13.0), ("right", 12.4)):
        add(f"blush-{side}", ellipse(cx, 8.0, 2.6, 1.7), BLUSH, m=head_m)

    # Big glossy eyes: dark oval, teal cup, one highlight and one sparkle.
    for side, cx in (("left", -7.3), ("right", 7.0)):
        cy, rx, ry = 1.6, 5.2, 5.9
        add(f"eye-{side}", ellipse(cx, cy, rx, ry), INK, m=head_m)
        add(f"iris-{side}", f"M{cx - 3.9} {cy + 1.9}Q{cx} {cy + 3.7} {cx + 3.9} {cy + 1.9}"
                            f"C{cx + 3.2} {cy + 5.8} {cx - 3.2} {cy + 5.8} {cx - 3.9} {cy + 1.9}Z",
            IRIS, m=head_m)
        add(f"eye-shine-{side}", ellipse(cx - 1.5, cy - 2.1, 2.0, 2.3), "#FFFFFF", m=head_m)
        add(f"eye-sparkle-{side}", ellipse(cx + 2.2, cy + 0.9, 0.85, 0.85), "#FFFFFF", m=head_m)

    top = 7.4
    add("mouth", f"M-2.7 {top}Q0 {top + 0.7} 2.7 {top}C2.7 {top + 5.1} -2.7 {top + 5.1} -2.7 {top}Z", INK, m=head_m)
    add("tongue", f"M-1.7 {top + 2.7}Q0 {top + 1.4} 1.7 {top + 2.7}Q0 {top + 4.6} -1.7 {top + 2.7}Z", TONGUE, m=head_m)

    # One star: the "magic".
    shapes.append(Shape("star", sparkle(75.6, 36.8, 4.9, waist=0.24), STAR))
    return shapes


# Painter's recipe for the single-colour themed icon: "fill" adds, "cut" removes,
# "over" adds a shape in front of what is already there with a transparent gap.
MONOCHROME = (
    ("fill", "leaf"), ("over", "tail"), ("over", "body"),
    ("over", "card"), ("cut", "tile-mint"), ("cut", "tile-coral"),
    ("cut", "tile-sky"), ("cut", "tile-lilac"), ("over", "paw-left"), ("over", "paw-right"),
    ("over", "head"), ("cut", "eye-left|eye-right"), ("fill", "eye-shine-*"),
    ("cut", "mouth"), ("fill", "star"),
)


# ---------------------------------------------------------------- outputs --

class OutlinePen(BasePen):
    """Sample curves into polylines for safe-zone checks and silhouette booleans."""

    def __init__(self):
        super().__init__(None)
        self.rings, self.points = [], []

    def _moveTo(self, point):
        self.points = [point]

    def _lineTo(self, point):
        self.points.append(point)

    def _curveToOne(self, p1, p2, p3):
        p0 = self.points[-1]
        for step in range(1, 25):
            t = step / 24
            u = 1 - t
            self.points.append(tuple(u**3*p0[j] + 3*u*u*t*p1[j] + 3*u*t*t*p2[j] + t**3*p3[j]
                                     for j in (0, 1)))

    def _closePath(self):
        self.rings.append(self.points)


def outline(shape):
    pen = OutlinePen()
    parse_path(shape.d, TransformPen(pen, shape.m))
    return pen


def geometry(shape):
    return unary_union([Polygon(ring).buffer(0) for ring in outline(shape).rings])


def monochrome_path(shapes):
    named = {s.name: s for s in shapes}
    result = Polygon()
    for op, patterns in MONOCHROME:
        picked = [geometry(s) for n, s in named.items()
                  if any(fnmatch(n, p) for p in patterns.split("|"))]
        assert picked, f"Monochrome recipe matched nothing: {patterns}"
        part = unary_union(picked)
        if op == "fill":
            result = result.union(part)
        elif op == "cut":
            result = result.difference(part)
        else:
            result = result.difference(part.buffer(MONO_GAP)).union(part)
    result = result.buffer(0).simplify(0.05, preserve_topology=True)
    return path_data(result), result


def path_data(result):
    polygons = list(result.geoms) if result.geom_type == "MultiPolygon" else [result]
    data = ""
    for polygon in polygons:
        for ring in (polygon.exterior, *polygon.interiors):
            coords = list(ring.coords)[:-1]
            data += "M" + "L".join(f"{number(x)} {number(y)}" for x, y in coords) + "Z"
    return data


def outlined(shapes):
    """Put a dark rim behind the mascot, so the pale head also reads on a light page."""
    rim = unary_union([geometry(s) for s in shapes]).buffer(MASCOT_RIM).simplify(0.02)
    return [Shape("rim", path_data(Polygon(rim.exterior)), RIM), *shapes]


def svg_document(shapes, viewbox, *, background=False, monochrome=None):
    body = []
    if background:
        stops = "".join(f'<stop offset="{o}" stop-color="{c}"/>' for o, c in BACKGROUND)
        cx, cy = BACKGROUND_CENTER
        body.append(f'<defs><radialGradient id="background" gradientUnits="userSpaceOnUse" '
                    f'cx="{cx}" cy="{cy}" r="{BACKGROUND_RADIUS}">{stops}</radialGradient></defs>')
        body.append('<rect width="108" height="108" fill="url(#background)"/>')
    body += [f'<path d="{shape.path()}" fill="{shape.fill}"/>' for shape in shapes]
    if monochrome:
        body.append(f'<path fill="#FFFFFF" fill-rule="evenodd" d="{monochrome}"/>')
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{viewbox}" width="512" height="512" '
            'role="img" aria-label="Magic Themer mascot"><title>Magic Themer mascot</title>\n'
            + "\n".join(body) + "\n</svg>\n")


def vector_document(shapes=(), *, monochrome=None):
    lines = [f'    <path android:pathData="{shape.path()}"\n'
             f'        android:fillColor="{shape.fill}" />' for shape in shapes]
    if monochrome:
        lines.append(f'    <path android:fillColor="#FFFFFF" android:fillType="evenOdd"\n'
                     f'        android:pathData="{monochrome}" />')
    return ('<?xml version="1.0" encoding="utf-8"?>\n'
            '<!-- Generated by qa/prepare_launcher_icon.py. Edit the design there. -->\n'
            f'<vector xmlns:android="{ANDROID}"\n'
            '    android:width="108dp" android:height="108dp"\n'
            '    android:viewportWidth="108" android:viewportHeight="108">\n'
            + "\n".join(lines) + "\n</vector>\n")


def background_document():
    items = "\n".join(f'                <item android:offset="{o}" android:color="{c}" />' for o, c in BACKGROUND)
    cx, cy = BACKGROUND_CENTER
    return ('<?xml version="1.0" encoding="utf-8"?>\n'
            '<!-- Generated by qa/prepare_launcher_icon.py. Edit the design there. -->\n'
            f'<vector xmlns:android="{ANDROID}"\n'
            '    xmlns:aapt="http://schemas.android.com/aapt"\n'
            '    android:width="108dp" android:height="108dp"\n'
            '    android:viewportWidth="108" android:viewportHeight="108">\n'
            '    <path android:pathData="M0 0H108V108H0Z">\n'
            '        <aapt:attr name="android:fillColor">\n'
            f'            <gradient android:type="radial" android:centerX="{cx}" android:centerY="{cy}"\n'
            f'                android:gradientRadius="{BACKGROUND_RADIUS}">\n{items}\n'
            '            </gradient>\n        </aapt:attr>\n    </path>\n</vector>\n')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, help="write all outputs here instead of the repository")
    args = parser.parse_args()
    shapes = design()
    radius = max(math.hypot(x - CENTER[0], y - CENTER[1])
                 for shape in shapes for ring in outline(shape).rings for x, y in ring)
    assert radius < ART_RADIUS, f"Artwork reaches {radius:.2f}dp from the center"

    mono_data, mono_shape = monochrome_path(shapes)
    mascot = outlined([s for s in shapes if s.name != "star"])

    outputs = {
        ART / "magic-themer-icon.svg": svg_document(shapes, "18 18 72 72", background=True),
        ART / "magic-themer-foreground.svg": svg_document(shapes, "0 0 108 108"),
        ART / "magic-themer-monochrome.svg": svg_document([], "0 0 108 108", monochrome=mono_data),
        DOCS_IMAGES / "mascot.svg": svg_document(mascot, "18 20 69 69"),
        DRAWABLE / "ic_launcher_background.xml": background_document(),
        DRAWABLE / "ic_launcher_foreground.xml": vector_document(shapes),
        DRAWABLE / "ic_launcher_monochrome.xml": vector_document(monochrome=mono_data),
    }
    if args.out:
        args.out.mkdir(parents=True, exist_ok=True)
        outputs = {args.out / path.name: text for path, text in outputs.items()}
    for path, text in outputs.items():
        path.write_text(text, encoding="utf-8", newline="\n")
    print(json.dumps({
        "color_shapes": len(shapes),
        "maximum_foreground_radius_dp": round(radius, 3),
        "art_radius_budget_dp": ART_RADIUS, "safe_radius_dp": SAFE_RADIUS,
        "monochrome_valid": mono_shape.is_valid,
        "bytes": {p.name: p.stat().st_size for p in outputs},
    }, indent=2))


if __name__ == "__main__":
    main()

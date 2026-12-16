#!/usr/bin/env python3
"""Render Zero Launcher X brand icons (PNG mipmaps) from vector geometry.

The master artwork lives in res/drawable/ic_zero_launcher_symbol.xml.
Android API < 26 still uses the mipmap PNGs, so this script mirrors the
vector geometry with Pillow and writes every density.

Usage: python3 scripts/render_brand_icons.py
"""
import os
from PIL import Image, ImageDraw

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "app_pojavlauncher", "src", "main", "res")

BG = (14, 15, 18, 255)          # ic_launcher_background #0E0F12
RING = (230, 233, 238, 255)     # #E6E9EE
ACCENT = (167, 139, 250, 255)   # #A78BFA Electric Violet

RING_PATH = [
    (46.86, 28.80), (46.86, 37.20), (41.40, 42.66), (41.40, 65.34),
    (46.86, 70.80), (61.14, 70.80), (66.60, 65.34), (66.60, 42.66),
    (61.14, 37.20), (61.14, 28.80), (64.50, 28.80), (75.00, 39.30),
    (75.00, 68.70), (64.50, 79.20), (43.50, 79.20), (33.00, 68.70),
    (33.00, 39.30), (43.50, 28.80),
]
X_STROKES = [((44.5, 41.5), (63.5, 66.5)), ((63.5, 41.5), (44.5, 66.5))]
X_WIDTH = 6.5
SPARK = [(54.0, 49.6), (58.4, 54.0), (54.0, 58.4), (49.6, 54.0)]

SS = 4  # supersampling factor


def draw_mark(draw, size, origin, scale):
    """Draw the mark into a supersampled canvas."""
    def pt(p):
        return (origin[0] + p[0] * scale, origin[1] + p[1] * scale)

    draw.polygon([pt(p) for p in RING_PATH], fill=RING)
    w = X_WIDTH * scale
    for a, b in X_STROKES:
        draw.line([pt(a), pt(b)], fill=ACCENT, width=int(round(w)), joint="curve")
        # round caps
        for p in (a, b):
            x, y = pt(p)
            draw.ellipse([x - w / 2, y - w / 2, x + w / 2, y + w / 2], fill=ACCENT)
    draw.polygon([pt(p) for p in SPARK], fill=RING)


def render(size, crop=None, background=None, shape=None):
    """Render at `size` px. crop = (x0,y0,x1,y1) in 108-unit space."""
    big = size * SS
    img = Image.new("RGBA", (big, big), (0, 0, 0, 0))
    draw = ImageDraw.Draw(img)
    if background is not None:
        if shape == "circle":
            draw.ellipse([0, 0, big - 1, big - 1], fill=background)
        elif shape == "rounded":
            draw.rounded_rectangle([0, 0, big - 1, big - 1],
                                   radius=int(big * 0.22), fill=background)
        else:
            draw.rectangle([0, 0, big - 1, big - 1], fill=background)
    if crop is None:
        crop = (0, 0, 108, 108)
    span = crop[2] - crop[0]
    scale = big / span
    origin = (-crop[0] * scale, -crop[1] * scale)
    draw_mark(draw, big, origin, scale)
    return img.resize((size, size), Image.LANCZOS)


DENSITIES = {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}
# Legacy icon tile: the 48dp icon, mark cropped to breathe inside the tile.
LEGACY_CROP = (25, 23, 83, 85)
# Adaptive foreground: full 108dp canvas, mark inside the 66dp safe zone.
FOREGROUND_CROP = None


def main():
    for d, m in DENSITIES.items():
        folder = os.path.join(RES, "mipmap-" + d)
        os.makedirs(folder, exist_ok=True)
        legacy = int(48 * m)
        fg = int(108 * m)
        render(legacy, LEGACY_CROP, BG, "rounded").save(
            os.path.join(folder, "ic_launcher.png"))
        render(legacy, LEGACY_CROP, BG, "circle").save(
            os.path.join(folder, "ic_launcher_round.png"))
        render(fg, FOREGROUND_CROP).save(
            os.path.join(folder, "ic_launcher_foreground.png"))
        print("rendered", folder)


if __name__ == "__main__":
    main()

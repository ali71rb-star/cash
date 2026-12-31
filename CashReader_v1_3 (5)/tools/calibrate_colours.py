"""Prints the colour mix (same classes and thresholds as ColorClassifier.kt) of every picture in reference/notes.
Run:  python3 tools/calibrate_colours.py      (needs: pip install pillow)
Use it after changing hue boundaries in ColorClassifier.classify() to see which note ends up in which class."""
import colorsys, os
from PIL import Image

def classify(h):  # keep in sync with ColorClassifier.classify
    if h < 15 or h >= 325: return "RED"
    if h < 42: return "ORANGE"
    if h < 80: return "OLIVE"
    if h < 190: return "GREEN"
    if h < 255: return "BLUE"
    return "PURPLE"

def mix(im, steps=24):
    w, h = im.size
    x0, x1, y0, y1 = int(w*.2), int(w*.8), int(h*.2), int(h*.8)
    cnt, col = {}, 0
    for i in range(steps):
        for j in range(steps):
            x = min(x0+(x1-x0)*i//steps, w-1); y = min(y0+(y1-y0)*j//steps, h-1)
            hh, s, v = colorsys.rgb_to_hsv(*(c/255 for c in im.getpixel((x, y))))
            if s >= .22 and v >= .15:
                col += 1; k = classify(hh*360); cnt[k] = cnt.get(k, 0)+1
    return {k: round(v/max(col, 1), 2) for k, v in sorted(cnt.items(), key=lambda kv: -kv[1])}

d = os.path.join(os.path.dirname(__file__), "..", "reference", "notes")
for f in sorted(os.listdir(d), key=lambda n: (int(n.split("_")[0]), n)):
    print(f.ljust(40), mix(Image.open(os.path.join(d, f)).convert("RGB")))

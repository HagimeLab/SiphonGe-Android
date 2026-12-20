# -*- coding: utf-8 -*-
"""渲染 VectorDrawable pathData 为多尺寸预览联系表：python docs/icon_preview.py out.png icon1.xml [icon2.xml ...]"""
import re
import sys
from PIL import Image, ImageDraw
import numpy as np

out = sys.argv[1]
xmls = sys.argv[2:]
SIZES = [240, 120, 72, 48]
CELL = 260
sheet = Image.new("RGBA", (CELL * len(SIZES), CELL * len(xmls) * 2), (247, 242, 232, 255))

for r, xp in enumerate(xmls):
    txt = open(xp, encoding="utf-8").read()
    vw = float(re.search(r'viewportWidth="([\d.]+)"', txt).group(1))
    vh = float(re.search(r'viewportHeight="([\d.]+)"', txt).group(1))
    paths = []
    for d in re.findall(r'pathData="([^"]+)"', txt):
        pts = [(float(a), float(b)) for a, b in re.findall(r'([\d.]+),([\d.]+)', d)]
        paths.append(pts)

    def render(size):
        s = 4
        acc = np.zeros((size * s, size * s), dtype=bool)
        for pts in paths:
            layer = Image.new("L", (size * s, size * s), 0)
            ImageDraw.Draw(layer).polygon([(x / vw * size * s, y / vh * size * s) for x, y in pts], fill=255)
            acc ^= np.array(layer) > 127
        m = Image.fromarray((acc * 255).astype(np.uint8)).resize((size, size), Image.LANCZOS)
        return m

    for c, sz in enumerate(SIZES):
        m = render(sz)
        for row_bg, bgcol, fg in ((0, (30, 30, 32, 255), (255, 255, 255)), (1, (70, 176, 120, 255), (255, 255, 255))):
            tile = Image.new("RGBA", (sz, sz), bgcol)
            fgim = Image.new("RGBA", (sz, sz), fg + (255,))
            tile.paste(fgim, (0, 0), m)
            ox = c * CELL + (CELL - sz) // 2
            oy = (r * 2 + row_bg) * CELL + (CELL - sz) // 2
            sheet.paste(tile, (ox, oy))

sheet.convert("RGB").save(out)
print("saved", out)